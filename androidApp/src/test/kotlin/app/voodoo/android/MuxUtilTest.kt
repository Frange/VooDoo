package app.voodoo.android

import org.junit.Assert.*
import org.junit.Test

class MuxUtilTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun reconoceCodigosDeInicio() {
        assertTrue(MuxUtil.isAnnexB(b(0, 0, 0, 1, 0x65, 1), 6))
        assertTrue(MuxUtil.isAnnexB(b(0, 0, 1, 0x65, 1, 2), 6))
        assertFalse(MuxUtil.isAnnexB(b(0, 0, 0, 5, 0x65, 1), 6)) // longitud, no código de inicio
        assertFalse(MuxUtil.isAnnexB(b(0, 0, 1), 3))
    }

    @Test fun normalizaCodigosYDescartaVacias() {
        // [00 00 00 01] 09 F0 | [00 00 01] 27 4D 40 | [00 00 01] (vacía) | [00 00 01] 65 88 84
        val src = b(0, 0, 0, 1, 0x09, 0xF0, 0, 0, 1, 0x27, 0x4D, 0x40, 0, 0, 1, 0, 0, 1, 0x65, 0x88, 0x84)
        val out = ByteArray(64)
        val n = MuxUtil.normalizeAnnexB(src, src.size, out)
        val got = out.copyOf(n).toList()
        val want = b(0, 0, 0, 1, 0x09, 0xF0, 0, 0, 0, 1, 0x27, 0x4D, 0x40, 0, 0, 0, 1, 0x65, 0x88, 0x84).toList()
        assertEquals(want, got)
    }

    @Test fun quitaCerosDeRellenoAntesDelSiguienteCodigo() {
        val src = b(0, 0, 0, 1, 0x41, 0x9A, 0, 0, 0, 0, 0, 1, 0x41, 0x9B)
        val out = ByteArray(32)
        val n = MuxUtil.normalizeAnnexB(src, src.size, out)
        assertEquals(b(0, 0, 0, 1, 0x41, 0x9A, 0, 0, 0, 1, 0x41, 0x9B).toList(), out.copyOf(n).toList())
    }

    private fun adts(payload: Int, rateIdx: Int): ByteArray {
        val len = 7 + payload
        val h = b(
            0xFF, 0xF1, (1 shl 6) or (rateIdx shl 2), (2 shl 6) or ((len shr 11) and 3),
            (len shr 3) and 0xFF, ((len and 7) shl 5) or 0x1F, 0xFC,
        )
        return h + ByteArray(payload) { 0x11 }
    }

    @Test fun separaVariasTramasAdtsDeUnPaquete() {
        val pkt = adts(100, 7) + adts(90, 7) + adts(80, 7) // 7 = 22050 Hz
        val frames = MuxUtil.splitAdts(pkt, pkt.size)
        assertEquals(3, frames.size)
        assertEquals(listOf(100, 90, 80), frames.map { it.length })
        assertEquals(listOf(7, 107 + 7, 107 + 97 + 7), frames.map { it.offset })
        assertTrue(frames.all { it.sampleRate == 22050 })
    }

    @Test fun adtsIncompletoNoSeInventa() {
        val pkt = adts(100, 4)
        assertTrue(MuxUtil.isAdts(pkt, pkt.size))
        assertEquals(0, MuxUtil.splitAdts(pkt, pkt.size - 5).size) // recortado: la trama no cabe entera
        assertFalse(MuxUtil.isAdts(b(0x00, 0x01, 2, 3, 4, 5, 6, 7), 8))
    }
}
