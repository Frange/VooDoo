package app.voodoo.android

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class HlsVariant(val url: String, val bandwidth: Long, val width: Int, val height: Int)

class HlsKey(val uri: String, val iv: ByteArray?)

/** range = [offset, longitud] si el segmento es un trozo de un fichero mayor (#EXT-X-BYTERANGE). */
class HlsSegment(
    val url: String, val seq: Long, val duration: Double, val key: HlsKey?,
    val discontinuity: Boolean = false, val range: LongArray? = null,
)

class HlsMedia(
    val segments: List<HlsSegment>,
    val initUrl: String?,
    val initRange: LongArray?,
    val endList: Boolean,
    /** SAMPLE-AES / DRM: no se puede descargar. */
    val drm: Boolean,
) {
    val duration: Double get() = segments.sumOf { it.duration }
    /** Con #EXT-X-MAP los segmentos son fMP4 → el resultado es un .mp4 fragmentado. */
    val fmp4: Boolean get() = initUrl != null
}

sealed interface HlsPlaylist {
    data class Master(val variants: List<HlsVariant>) : HlsPlaylist
    data class Media(val media: HlsMedia) : HlsPlaylist
}

object HlsParser {
    private val ATTR = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    private fun attrs(s: String): Map<String, String> =
        ATTR.findAll(s).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    private fun resolve(base: String, ref: String): String =
        base.toHttpUrlOrNull()?.resolve(ref)?.toString() ?: ref

    fun parse(baseUrl: String, text: String): HlsPlaylist {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) master(baseUrl, lines) else media(baseUrl, lines)
    }

    private fun master(base: String, lines: List<String>): HlsPlaylist.Master {
        val out = mutableListOf<HlsVariant>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            if (l.startsWith("#EXT-X-STREAM-INF:")) {
                val a = attrs(l.substringAfter(':'))
                val uri = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
                if (uri != null) {
                    val res = a["RESOLUTION"]?.split("x")
                    out += HlsVariant(
                        url = resolve(base, uri),
                        bandwidth = a["AVERAGE-BANDWIDTH"]?.toLongOrNull() ?: a["BANDWIDTH"]?.toLongOrNull() ?: 0,
                        width = res?.getOrNull(0)?.toIntOrNull() ?: 0,
                        height = res?.getOrNull(1)?.toIntOrNull() ?: 0,
                    )
                }
            }
            i++
        }
        return HlsPlaylist.Master(out.distinctBy { it.url })
    }

    private fun media(base: String, lines: List<String>): HlsPlaylist.Media {
        val segs = mutableListOf<HlsSegment>()
        var seq = 0L
        var key: HlsKey? = null
        var drm = false
        var init: String? = null
        var initRange: LongArray? = null
        var disc = false
        var pendingRange: LongArray? = null
        var lastEnd = 0L
        var end = false
        var dur = 0.0
        for (l in lines) {
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').toLongOrNull() ?: 0
                l.startsWith("#EXT-X-ENDLIST") -> end = true
                l == "#EXT-X-DISCONTINUITY" -> disc = true
                l.startsWith("#EXT-X-BYTERANGE:") -> {
                    val v = l.substringAfter(':')
                    val len = v.substringBefore('@').toLongOrNull() ?: 0
                    val off = if (v.contains('@')) v.substringAfter('@').toLongOrNull() ?: 0 else lastEnd
                    pendingRange = longArrayOf(off, len); lastEnd = off + len
                }
                l.startsWith("#EXT-X-MAP:") -> {
                    val a = attrs(l.substringAfter(':'))
                    if (init == null) {
                        init = a["URI"]?.let { resolve(base, it) }
                        initRange = a["BYTERANGE"]?.let { br ->
                            val len = br.substringBefore('@').toLongOrNull(); val off = br.substringAfter('@', "0").toLongOrNull()
                            if (len != null && off != null) longArrayOf(off, len) else null
                        }
                    }
                }
                l.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(l.substringAfter(':'))
                    when (a["METHOD"]) {
                        "NONE", null -> key = null
                        "AES-128" -> key = HlsKey(
                            uri = resolve(base, a["URI"] ?: ""),
                            iv = a["IV"]?.let { hex(it) },
                        )
                        else -> drm = true
                    }
                }
                l.startsWith("#EXTINF:") -> dur = l.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                !l.startsWith("#") -> {
                    segs += HlsSegment(resolve(base, l), seq, dur, key, disc, pendingRange)
                    disc = false; pendingRange = null
                    seq++
                }
            }
        }
        return HlsPlaylist.Media(HlsMedia(segs, init, initRange, end, drm))
    }

    private fun hex(s: String): ByteArray =
        s.removePrefix("0x").removePrefix("0X").padStart(32, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
