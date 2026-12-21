package app.voodoo.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Bloqueo por dominio (el dominio y todos sus subdominios). */
class AdBlocker(private val context: Context, private val http: OkHttpClient) {
    @Volatile private var domains: Set<String> = emptySet()
    private val remoteFile = File(context.filesDir, "blocklist_remote.txt")
    private val _size = MutableStateFlow(0)
    val size: StateFlow<Int> = _size.asStateFlow()

    // La lista remota tiene ~90.000 dominios: se carga en segundo plano para no bloquear el arranque de la app.
    // Mientras tanto se usa la lista incluida en la app (pequeña, se lee al instante).
    init {
        val set = HashSet<String>(1024)
        runCatching { context.assets.open("blocklist.txt").bufferedReader().useLines { parse(it, set) } }
        domains = set
        _size.value = set.size
        Thread({ reload() }, "voodoo-blocklist").apply { isDaemon = true; start() }
    }

    fun reload() {
        val set = HashSet<String>(131072)
        runCatching { context.assets.open("blocklist.txt").bufferedReader().useLines { parse(it, set) } }
        if (remoteFile.exists()) runCatching { remoteFile.bufferedReader().useLines { parse(it, set) } }
        domains = set
        _size.value = set.size
    }

    private companion object { val WS = Regex("\\s+") }

    /** Acepta líneas "dominio" o formato hosts "0.0.0.0 dominio". */
    private fun parse(lines: Sequence<String>, out: MutableSet<String>) {
        for (raw in lines) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(WS)
            val d = (if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) parts[1] else parts[0]).lowercase()
            if (d.contains('.') && d != "localhost" && !d.contains('/')) out.add(d)
        }
    }

    fun isBlocked(host: String?): Boolean = BlockRules.domainBlocked(domains, host)

    /** Vuelve a descargar la lista remota si no existe o tiene más de [maxAgeDays] días (se llama al abrir la app). */
    suspend fun refreshIfStale(maxAgeDays: Int = 7) {
        val age = System.currentTimeMillis() - remoteFile.lastModified()
        if (!remoteFile.exists() || age > maxAgeDays * 86_400_000L) refreshRemote()
    }

    /** Descarga una lista pública en formato hosts (StevenBlack) y la suma a la base. */
    suspend fun refreshRemote(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val tmp = File(context.filesDir, "blocklist_remote.tmp")
                tmp.outputStream().use { o -> r.body!!.byteStream().copyTo(o) }
                tmp.renameTo(remoteFile)
            }
            reload()
            domains.size
        }
    }
}
