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
        // También listas HLS con la extensión en la query (p. ej. /play?file=a.m3u8 o ?format=m3u8).
        val hlsInQuery = url.substringAfter('?', "").lowercase().contains("m3u8")
        if (ext == "m3u8" || ext in directExt || hlsInQuery) offer(url, "net", null)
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
                if (path.endsWith(".m3u8") || key.substringAfter('?', "").lowercase().contains("m3u8")) probeHls(key, page) else probeDirect(key, page)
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

    private fun minSize() = Graph.settings.flow.value.minSizeMb * 1_048_576L
    private fun minDur() = Graph.settings.flow.value.minDurationSec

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
        if (size in 0 until minSize()) return
        val c = VideoCandidate(
            id = hash(url), url = url, pageUrl = page, title = niceTitle(url), kind = MediaKind.MP4,
            label = "Original", sizeBytes = size,
        )
        add(c)
        // La duración se averigua después (lee solo la cabecera del MP4).
        val dur = mediaDuration(url, page)
        if (dur > 0) {
            if (minDur() > 0 && dur < minDur()) _found.update { l -> l.filterNot { it.id == c.id } }
            else _found.update { l -> l.map { if (it.id == c.id) it.copy(durationSec = dur) else it } }
        }
    }

    private fun mediaDuration(url: String, page: String): Double {
        val r = android.media.MediaMetadataRetriever()
        return try {
            val h = HashMap<String, String>()
            if (userAgent.isNotBlank()) h["User-Agent"] = userAgent
            if (page.isNotBlank()) h["Referer"] = page
            CookieManager.getInstance().getCookie(url)?.let { h["Cookie"] = it }
            r.setDataSource(url, h)
            (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } catch (e: Exception) {
            0.0
        } finally {
            runCatching { r.release() }
        }
    }

    private fun fetchText(url: String, page: String): String? =
        http.newCall(requestFor(url, page).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > 3_000_000) return null
            body.string()
        }

    private fun probeHls(url: String, page: String) {
        val text = fetchText(url, page) ?: return
        if (!text.trimStart().startsWith("#EXTM3U")) return
        when (val p = HlsParser.parse(url, text)) {
            is HlsPlaylist.Master -> {
                // Las variantes se pedirán luego; no deben aparecer como vídeos sueltos.
                p.variants.forEach { seen.add(it.url) }
                if (p.variants.isEmpty()) return
                // Una variante cualquiera basta para saber la duración (todas duran lo mismo).
                val probe = fetchText(p.variants.first().url, page) ?: return
                val m = (HlsParser.parse(p.variants.first().url, probe) as? HlsPlaylist.Media)?.media ?: return
                if (m.drm || !m.endList || m.segments.isEmpty()) return // DRM o directo infinito
                val dur = m.duration
                if (minDur() > 0 && dur < minDur()) return
                val group = hash(url)
                p.variants.sortedByDescending { it.height * 10_000_000L + it.bandwidth }.forEach { v ->
                    val est = if (v.bandwidth > 0) (v.bandwidth / 8.0 * dur).toLong() else -1L
                    if (est in 0 until minSize()) return@forEach
                    add(
                        VideoCandidate(
                            id = hash(v.url), url = v.url, pageUrl = page, title = niceTitle(url), kind = MediaKind.HLS,
                            label = if (v.height > 0) "${v.height}p" else "${v.bandwidth / 1000} kbps",
                            height = v.height, bandwidth = v.bandwidth, sizeBytes = est, sizeIsEstimate = true,
                            durationSec = dur, group = group,
                        )
                    )
                }
            }
            is HlsPlaylist.Media -> {
                val m = p.media
                if (m.drm || !m.endList || m.segments.isEmpty()) return // DRM o directo infinito
                if (minDur() > 0 && m.duration < minDur()) return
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
        _found.update { list -> if (list.any { it.url == c.url }) list else list + c.copy(userAgent = userAgent) }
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
