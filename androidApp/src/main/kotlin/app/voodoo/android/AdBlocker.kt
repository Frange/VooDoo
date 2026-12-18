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

    init { reload() }

    fun reload() {
        val set = HashSet<String>(8192)
        runCatching { context.assets.open("blocklist.txt").bufferedReader().useLines { parse(it, set) } }
        if (remoteFile.exists()) runCatching { remoteFile.bufferedReader().useLines { parse(it, set) } }
        domains = set
        _size.value = set.size
    }

    /** Acepta líneas "dominio" o formato hosts "0.0.0.0 dominio". */
    private fun parse(lines: Sequence<String>, out: MutableSet<String>) {
        for (raw in lines) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            val d = (if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) parts[1] else parts[0]).lowercase()
            if (d.contains('.') && d != "localhost" && !d.contains('/')) out.add(d)
        }
    }

    fun isBlocked(host: String?): Boolean {
        var h = host?.lowercase() ?: return false
        // Gestor de etiquetas: muchas webs dependen de él para su propio código. Lo que cargue (analítica,
        // anuncios) se sigue bloqueando por dominio.
        if (h == "googletagmanager.com" || h.endsWith(".googletagmanager.com")) return false
        val set = domains
        while (true) {
            if (h in set) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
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
