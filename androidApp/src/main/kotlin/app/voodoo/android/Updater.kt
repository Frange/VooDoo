package app.voodoo.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.app.PendingIntent
import app.voodoo.model.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Actualizador contra las Releases de un repo PRIVADO de GitHub.
 * Si el repo es privado necesita un token de solo lectura (fine-grained, permiso "Contents: read") guardado cifrado en el Keystore; si es público no hace falta.
 * Las releases deben llevar un .apk firmado SIEMPRE con la misma clave, o Android rechazará la actualización.
 */
class Updater(
    private val ctx: Context,
    private val http: okhttp3.OkHttpClient,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    companion object { const val DEFAULT_REPO = "Frange/VooDoo" }

    /** Al volver a la app (p. ej. tras dar el permiso de instalar), continúa la instalación si ya se puede. */
    fun resumeIfPermitted() {
        if (pendingVersion == null || !apk.exists()) return
        val st = _state.value
        if ((st is UpdateState.Error || st is UpdateState.ReadyToInstall) && ctx.packageManager.canRequestPackageInstalls()) install()
    }

    private var assetId: Long = 0
    private var lastCheck = 0L

    /** Versión que hay que instalar obligatoriamente (null si no hay actualización pendiente). */
    @Volatile var pendingVersion: String? = null
        private set
    private val apk = File(ctx.cacheDir, "updates/voodoo-update.apk")

    private fun api(path: String, accept: String = "application/vnd.github+json"): Request.Builder {
        val repo = settings.flow.value.updateRepo.ifBlank { DEFAULT_REPO } // en blanco = el repositorio oficial
        val token = secrets.get("github_token")?.takeIf { it.isNotBlank() }
        if (!Regex("[\\w.-]+/[\\w.-]+").matches(repo)) throw IOException("Repositorio no válido (usuario/repo)")
        // Token opcional: con repo público no hace falta; con repo privado sí (solo lectura).
        return Request.Builder().url("https://api.github.com/repos/$repo/$path")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
    }

    /** Comprueba y, si hay una release nueva, la descarga e instala sola (actualización obligatoria). */
    suspend fun checkAndApply(force: Boolean = false) {
        val s = _state.value
        if (s is UpdateState.Checking || s is UpdateState.Downloading) return
        if (!force && pendingVersion == null && System.currentTimeMillis() - lastCheck < 5 * 60_000) return
        check()
        if (_state.value is UpdateState.Available) {
            download()
            if (_state.value is UpdateState.ReadyToInstall) install()
        }
    }

    /** Reintento desde la pantalla obligatoria: descarga si falta el APK e instala. */
    suspend fun retry() {
        if (pendingVersion == null) { checkAndApply(force = true); return }
        if (!apk.exists() || _state.value !is UpdateState.ReadyToInstall) {
            if (assetId == 0L) check()
            if (_state.value is UpdateState.Available || assetId != 0L) download()
        }
        if (_state.value is UpdateState.ReadyToInstall) install()
    }

    fun fail(message: String) { _state.value = UpdateState.Error(message) }

    suspend fun check() = withContext(Dispatchers.IO) {
        lastCheck = System.currentTimeMillis()
        _state.value = UpdateState.Checking
        _state.value = try {
            val body = http.newCall(api("releases/latest").build()).execute().use {
                if (it.code == 404) throw IOException("No hay releases (si el repo es privado, falta el token)")
                if (it.code == 401) throw IOException("Token no válido o caducado")
                if (!it.isSuccessful) throw IOException("GitHub respondió ${it.code}")
                Json.parseToJsonElement(it.body!!.string()).jsonObject
            }
            val tag = body["tag_name"]?.jsonPrimitive?.content ?: throw IOException("Release sin tag")
            val asset = body["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
                ?: throw IOException("La release $tag no incluye un .apk")
            assetId = asset["id"]!!.jsonPrimitive.long
            if (newer(tag, BuildConfig.VERSION_NAME)) {
                pendingVersion = tag.removePrefix("v")
                UpdateState.Available(tag.removePrefix("v"), body["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
            } else { pendingVersion = null; UpdateState.UpToDate }
        } catch (e: Exception) {
            UpdateState.Error(e.message ?: "Error al comprobar")
        }
    }

    suspend fun download() = withContext(Dispatchers.IO) {
        try {
            _state.value = UpdateState.Downloading(0f)
            apk.parentFile!!.mkdirs()
            val req = api("releases/assets/$assetId", accept = "application/octet-stream").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Descarga fallida (${r.code})")
                val body = r.body!!
                val total = body.contentLength()
                var done = 0L
                apk.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) _state.value = UpdateState.Downloading(done.toFloat() / total)
                    }
                }
            }
            _state.value = UpdateState.ReadyToInstall
        } catch (e: Exception) {
            _state.value = UpdateState.Error(e.message ?: "Error al descargar")
        }
    }

    /** true si la app instalada y el APK de GitHub van firmados con claves distintas (Android no deja actualizar). */
    @Volatile var signatureMismatch = false
        private set

    private fun signers(info: android.content.pm.PackageInfo?): Set<String> =
        info?.signingInfo?.apkContentsSigners?.map {
            java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) }
        }?.toSet().orEmpty()

    fun install() {
        // 1) Permiso para instalar apps desde VooDoo: si falta, el instalador "cierra" la app y no instala nada.
        // Las pantallas del sistema (permiso, confirmación) sacan a VooDoo de primer plano: sin esto, al volver pediría la
        // huella/PIN otra vez y la instalación parecería "saltarse".
        AppLock.grace(180_000)
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.Error("Falta el permiso para instalar. Activa «Permitir de esta fuente» para VooDoo, vuelve a la app y la instalación continuará sola.")
            runCatching {
                ctx.startActivity(
                    Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        // 2) Firma: una app firmada con otra clave (p. ej. el APK de pruebas) no se puede actualizar encima.
        runCatching {
            val pm = ctx.packageManager
            val mine = signers(pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES))
            val theirs = signers(pm.getPackageArchiveInfo(apk.path, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES))
            if (mine.isNotEmpty() && theirs.isNotEmpty() && mine != theirs) {
                signatureMismatch = true
                _state.value = UpdateState.Error(
                    "Esta instalación está firmada con otra clave (versión de pruebas) y Android no permite actualizarla encima. " +
                        "Desinstala VooDoo e instala el APK de la última release de GitHub."
                )
                return
            }
        }
        signatureMismatch = false
        try {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            // Android 12+: si VooDoo ya es el instalador de esta app, actualiza sin pedir confirmación.
            if (android.os.Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                FileInputStream(apk).use { input ->
                    s.openWrite("voodoo.apk", 0, apk.length()).use { out ->
                        input.copyTo(out)
                        s.fsync(out)
                    }
                }
                val pi = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                s.commit(pi.intentSender)
            }
        } catch (e: Exception) {
            _state.value = UpdateState.Error(e.message ?: "No se pudo instalar")
        }
    }

    private fun newer(tag: String, current: String): Boolean {
        fun parts(s: String) = s.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(tag); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
