package app.voodoo.android

import android.webkit.CookieManager
import app.voodoo.model.MediaKind
import app.voodoo.model.VideoCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Recibe URLs sospechosas (red + JS), las verifica y publica los vídeos descargables con sus calidades.
 */
class VideoSniffer(private val http: OkHttpClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _found = MutableStateFlow<List<VideoCandidate>>(emptyList())
    val found: StateFlow<List<VideoCandidate>> = _found.asStateFlow()

    private val seen: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile var pageUrl: String = ""
    @Volatile var pageTitle: String = ""
    @Volatile var userAgent: String = ""

    fun reset(newPage: String) {
        seen.clear()
        _found.value = emptyList()
        pageUrl = newPage
        pageTitle = ""
    }

    fun onTitle(t: String) {
        if (t.isBlank()) return
        pageTitle = t
        _found.update { l -> l.map { it.copy(title = t.trim().take(100)) } }
    }

    private val directExt = setOf("mp4", "webm", "mov", "m4v", "mkv")

    /** Llamada barata desde shouldInterceptRequest: solo mira la extensión. */
    fun maybeOfferByUrl(url: String) {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val ext = path.substringAfterLast('.', "")
        if (ext == "m3u8" || ext in directExt) offer(url, "net", null)
    }

    fun offer(url: String, source: String, title: String?) {
        if (!url.startsWith("http")) return
        val key = url.substringBefore('#')
        if (_found.value.size >= 40 || !seen.add(key)) return
        if (!title.isNullOrBlank() && pageTitle.isBlank()) pageTitle = title
        val page = pageUrl
        scope.launch {
            runCatching {
                val path = key.substringBefore('?').lowercase()
                if (path.endsWith(".m3u8")) probeHls(key, page) else probeDirect(key, page)
            }
        }
    }

    private fun requestFor(url: String, page: String): Request.Builder {
        val b = Request.Builder().url(url)
        if (userAgent.isNotBlank()) b.header("User-Agent", userAgent)
        if (page.isNotBlank()) b.header("Referer", page)
        CookieManager.getInstance().getCookie(url)?.let { b.header("Cookie", it) }
        return b
    }

    private fun probeDirect(url: String, page: String) {
        var size = -1L
        var type: String? = null
        // Range 0-0 es más compatible que HEAD (muchos CDN rechazan HEAD).
        http.newCall(requestFor(url, page).header("Range", "bytes=0-0").build()).execute().use { r ->
            if (!r.isSuccessful) return
            type = r.header("Content-Type")?.lowercase()
            size = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: r.body?.contentLength() ?: -1
        }
        val t = type ?: ""
        val isVideo = t.startsWith("video/") || t.contains("octet-stream") || t.contains("mp4") || t.contains("mpegurl")
        if (!isVideo || t.contains("mpegurl")) return
        if (size in 0..150_000) return // trailers diminutos / píxeles de seguimiento
        add(
            VideoCandidate(
                id = hash(url), url = url, pageUrl = page, title = niceTitle(url), kind = MediaKind.MP4,
                label = "Original", sizeBytes = size,
            )
        )
    }

    private fun probeHls(url: String, page: String) {
        val text = http.newCall(requestFor(url, page).build()).execute().use { r ->
            if (!r.isSuccessful) return
            val body = r.body ?: return
            if (body.contentLength() > 3_000_000) return
            body.string()
        }
        if (!text.trimStart().startsWith("#EXTM3U")) return
        when (val p = HlsParser.parse(url, text)) {
            is HlsPlaylist.Master -> {
                // Las variantes se pedirán luego; no deben aparecer como vídeos sueltos.
                p.variants.forEach { seen.add(it.url) }
                val group = hash(url)
                p.variants.sortedByDescending { it.height * 10_000_000L + it.bandwidth }.forEach { v ->
                    add(
                        VideoCandidate(
                            id = hash(v.url), url = v.url, pageUrl = page, title = niceTitle(url), kind = MediaKind.HLS,
                            label = if (v.height > 0) "${v.height}p" else "${v.bandwidth / 1000} kbps",
                            height = v.height, bandwidth = v.bandwidth, group = group,
                        )
                    )
                }
            }
            is HlsPlaylist.Media -> {
                val m = p.media
                if (m.drm || !m.endList || m.segments.isEmpty()) return // DRM o directo infinito
                if (m.duration in 0.1..8.0) return // clips de anuncio
                add(
                    VideoCandidate(
                        id = hash(url), url = url, pageUrl = page, title = niceTitle(url), kind = MediaKind.HLS,
                        label = "Original", durationSec = m.duration,
                    )
                )
            }
        }
    }

    private fun add(c: VideoCandidate) {
        _found.update { list -> if (list.any { it.url == c.url }) list else list + c }
    }

    private fun niceTitle(url: String): String {
        val t = pageTitle.trim()
        if (t.isNotEmpty()) return t.take(100)
        val name = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        return name.ifBlank { android.net.Uri.parse(url).host ?: "vídeo" }.take(100)
    }

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(14)
}
