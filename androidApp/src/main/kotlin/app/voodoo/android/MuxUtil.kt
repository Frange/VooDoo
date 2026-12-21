package app.voodoo.android

/** Una trama AAC sin su cabecera ADTS: dónde empieza dentro del paquete, cuánto mide y a qué frecuencia suena. */
class AdtsFrame(val offset: Int, val length: Int, val sampleRate: Int)

/** Utilidades puras para convertir las muestras de un .ts (HLS) al formato que necesita un MP4. */
object MuxUtil {
    private val ADTS_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** ¿Empieza la muestra por un código de inicio H.264/H.265 (00 00 01 o 00 00 00 01)? */
    fun isAnnexB(a: ByteArray, n: Int): Boolean =
        n > 4 && a[0].toInt() == 0 && a[1].toInt() == 0 && (a[2].toInt() == 1 || (a[2].toInt() == 0 && a[3].toInt() == 1))

    /**
     * Copia las unidades NAL a [out] con un código de inicio de 4 bytes cada una y descarta las vacías.
     * El escritor MP4 nativo de Android da por hecho ese formato; con códigos de 3 bytes recorta datos y, con algunos
     * vídeos, aborta la app entera. Devuelve el tamaño escrito.
     */
    fun normalizeAnnexB(a: ByteArray, n: Int, out: ByteArray): Int {
        var o = 0
        var i = 0
        var start = -1 // inicio de la unidad en curso (tras su código de inicio)
        fun flush(endExclusive: Int) {
            var e = endExclusive
            while (e > start && a[e - 1].toInt() == 0) e-- // ceros de relleno antes del siguiente código
            val len = e - start
            if (start >= 0 && len > 0 && o + 4 + len <= out.size) {
                out[o] = 0; out[o + 1] = 0; out[o + 2] = 0; out[o + 3] = 1
                System.arraycopy(a, start, out, o + 4, len)
                o += 4 + len
            }
        }
        while (i + 2 < n) {
            if (a[i + 2].toInt() > 1) { i += 3; continue } // salto rápido: no puede haber código aquí
            if (a[i].toInt() == 0 && a[i + 1].toInt() == 0 && a[i + 2].toInt() == 1) {
                if (start >= 0) flush(i)
                start = i + 3
                i += 3
            } else i++
        }
        if (start >= 0) flush(n)
        return o
    }

    /** ¿Empieza la muestra por una cabecera ADTS de AAC (sincronía 0xFFF)? */
    fun isAdts(a: ByteArray, n: Int): Boolean =
        n >= 7 && (a[0].toInt() and 0xFF) == 0xFF && (a[1].toInt() and 0xF6) == 0xF0

    /**
     * En los .ts el audio AAC llega en paquetes con VARIAS tramas ADTS seguidas. Un MP4 necesita cada trama por
     * separado y sin cabecera; si no, el audio (que marca el ritmo del reproductor) avanza muchas veces más lento.
     */
    fun splitAdts(a: ByteArray, n: Int): List<AdtsFrame> {
        val out = ArrayList<AdtsFrame>()
        var pos = 0
        while (pos + 7 <= n) {
            val b1 = a[pos + 1].toInt() and 0xFF
            if ((a[pos].toInt() and 0xFF) != 0xFF || (b1 and 0xF6) != 0xF0) break
            val b2 = a[pos + 2].toInt() and 0xFF
            val hdr = if (b1 and 1 == 1) 7 else 9 // bit "protection absent": sin CRC = 7 bytes
            val len = ((a[pos + 3].toInt() and 0x03) shl 11) or ((a[pos + 4].toInt() and 0xFF) shl 3) or ((a[pos + 5].toInt() and 0xE0) shr 5)
            if (len <= hdr || pos + len > n) break
            out += AdtsFrame(pos + hdr, len - hdr, ADTS_RATES.getOrElse((b2 shr 2) and 0x0F) { 44100 })
            pos += len
        }
        return out
    }
}
