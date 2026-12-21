package app.voodoo.android

import org.junit.Assert.*
import org.junit.Test

class HlsParserTest {
    private val base = "https://cdn.example.com/video/master.m3u8"

    @Test fun listaMaestraConCalidades() {
        val m = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,AVERAGE-BANDWIDTH=2000000,RESOLUTION=1280x720
            https://other.example.com/720.m3u8
        """.trimIndent()
        val p = HlsParser.parse(base, m) as HlsPlaylist.Master
        assertEquals(2, p.variants.size)
        assertEquals("https://cdn.example.com/video/360p/index.m3u8", p.variants[0].url)
        assertEquals(360, p.variants[0].height)
        assertEquals(2_000_000L, p.variants[1].bandwidth) // prefiere AVERAGE-BANDWIDTH
        assertEquals("https://other.example.com/720.m3u8", p.variants[1].url)
    }

    @Test fun listaDeMediosVodConDuracion() {
        val m = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            a.ts
            #EXTINF:4.5,
            b.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val media = (HlsParser.parse(base, m) as HlsPlaylist.Media).media
        assertEquals(2, media.segments.size)
        assertEquals(10.5, media.duration, 0.001)
        assertTrue(media.endList)
        assertFalse(media.fmp4)
        assertFalse(media.drm)
    }

    @Test fun directoSinFinNoEsDescargable() {
        val m = "#EXTM3U\n#EXTINF:6.0,\na.ts\n"
        assertFalse((HlsParser.parse(base, m) as HlsPlaylist.Media).media.endList)
    }

    @Test fun fmp4ConInicioYRangos() {
        val m = """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4",BYTERANGE="720@0"
            #EXT-X-BYTERANGE:1000@720
            #EXTINF:5.0,
            all.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val media = (HlsParser.parse(base, m) as HlsPlaylist.Media).media
        assertTrue(media.fmp4)
        assertEquals("https://cdn.example.com/video/init.mp4", media.initUrl)
        assertArrayEquals(longArrayOf(0, 720), media.initRange)
        assertArrayEquals(longArrayOf(720, 1000), media.segments[0].range)
    }

    @Test fun cifradoAes128SeLeeYDrmSeDetecta() {
        val aes = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:5.0,\na.ts\n#EXT-X-ENDLIST\n"
        val a = (HlsParser.parse(base, aes) as HlsPlaylist.Media).media
        assertFalse(a.drm)
        assertEquals("https://cdn.example.com/video/k.key", a.segments[0].key?.uri)
        val drm = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXTINF:5.0,\na.ts\n#EXT-X-ENDLIST\n"
        assertTrue((HlsParser.parse(base, drm) as HlsPlaylist.Media).media.drm)
    }

    @Test fun discontinuidad() {
        val m = "#EXTM3U\n#EXTINF:5.0,\na.ts\n#EXT-X-DISCONTINUITY\n#EXTINF:5.0,\nb.ts\n#EXT-X-ENDLIST\n"
        val media = (HlsParser.parse(base, m) as HlsPlaylist.Media).media
        assertFalse(media.segments[0].discontinuity)
        assertTrue(media.segments[1].discontinuity)
    }
}
