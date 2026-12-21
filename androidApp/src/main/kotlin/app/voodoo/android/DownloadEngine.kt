package app.voodoo.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.voodoo.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlin.coroutines.resume
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DownloadEngine(
    private val ctx: Context,
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val store = File(ctx.filesDir, "downloads.json")
    private val jobs = ConcurrentHashMap<String, Job>()

    /** …/Android/data/app.voodoo/files/Voodoo — con .nomedia para que la galería no lo indexe. */
    val dir: File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Voodoo").apply {
        mkdirs()
        runCatching { File(this, ".nomedia").createNewFile() }
    }

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private var lastPersist = 0L

    init {
        ensureChannels()
    }

    // ---------- API ----------

    fun enqueue(c: VideoCandidate) {
        if (_items.value.any { it.url == c.url && it.status != DownloadStatus.FAILED }) return
        val item = DownloadItem(
            id = c.id + "-" + System.currentTimeMillis().toString(36),
            title = c.title, url = c.url, pageUrl = c.pageUrl, kind = c.kind, label = c.label,
            userAgent = c.userAgent, totalBytes = c.sizeBytes, createdAt = System.currentTimeMillis(),
        )
        _items.update { it + item }
        persist()
        pump()
    }

    private class MuxSession(val ready: kotlinx.coroutines.flow.MutableStateFlow<Int>, val job: Deferred<Boolean>)
    private val muxSessions = java.util.concurrent.ConcurrentHashMap<String, MuxSession>()
    private val muxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun pause(id: String) {
        mutate(id) { if (it.status == DownloadStatus.COMPLETED) it else it.copy(status = DownloadStatus.PAUSED, speedBps = 0) }
        jobs[id]?.cancel()
        persist()
    }

    fun resume(id: String) {
        mutate(id) { it.copy(status = DownloadStatus.QUEUED, error = null) }
        persist()
        pump()
    }

    fun retry(id: String) = resume(id)

    fun cancel(id: String) {
        val item = get(id)
        jobs[id]?.cancel()
        muxSessions.remove(id)?.job?.cancel()
        runCatching { File(ctx.cacheDir, "thumbs/$id.jpg").delete(); ctx.getSharedPreferences("voodoo_durations", Context.MODE_PRIVATE).edit().remove(id).apply() }
        _items.update { l -> l.filterNot { it.id == id } }
        File(dir, "$id.part").delete()
        File(dir, "$id.hls").deleteRecursively()
        File(dir, "$id.mp4.part").delete()
        if (item?.status == DownloadStatus.COMPLETED) item.filePath?.let { p ->
            if (Exporter.isDocUri(p)) { Exporter.delete(ctx, p); return@let }
            val f = File(p)
            // Las descargas HLS son una carpeta (trozos + index.m3u8): se borra entera.
            if (f.name == "index.m3u8" && f.parentFile != dir) f.parentFile?.deleteRecursively() else f.delete()
        }
        persist()
    }

    fun delete(id: String) = cancel(id)

    fun setRating(ids: Set<String>, stars: Int) {
        _items.update { l -> l.map { if (it.id in ids) it.copy(rating = stars) else it } }
        persist()
    }

    /** Mueve vídeos a un grupo del Reproductor (null = sin grupo). */
    fun setGroup(ids: Set<String>, groupId: String?) {
        _items.update { l -> l.map { if (it.id in ids) it.copy(groupId = groupId) else it } }
        persist()
    }

    /** Registra un vídeo que ya está en la carpeta de VooDoo (importado de la galería). */
    fun addLocal(file: File, title: String) {
        val item = DownloadItem(
            id = "loc-" + System.nanoTime().toString(36), title = title, url = "", pageUrl = "", kind = MediaKind.MP4,
            label = "Galería", status = DownloadStatus.COMPLETED, bytesDownloaded = file.length(), totalBytes = file.length(),
            filePath = file.absolutePath, createdAt = System.currentTimeMillis(),
        )
        _items.update { it + item }
        persist()
        // Con carpeta permanente elegida, lo importado de la galería también se guarda allí.
        if (settings.flow.value.exportTreeUri.isNotBlank()) moveToFolder(listOf(item))
    }

    // ---------- Planificador ----------

    @Synchronized
    private fun pump() {
        val max = settings.flow.value.maxParallel.coerceIn(1, 4)
        for (q in _items.value.filter { it.status == DownloadStatus.QUEUED }.sortedBy { it.createdAt }) {
            if (jobs.size >= max) break
            if (jobs.containsKey(q.id)) continue
            start(q.id)
        }
    }

    private fun start(id: String) {
        DownloadService.start(ctx)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                execute(id)
            } finally {
                jobs.remove(id)
                pump()
            }
        }
        jobs[id] = job
        job.start()
    }

    private suspend fun execute(id: String) {
        mutate(id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
        persist()
        try {
            val item = get(id) ?: return
            if (settings.flow.value.wifiOnly && !onUnmetered()) throw IOException("Esperando Wi-Fi (opción «Solo con Wi-Fi» activa)")
            val result = when (item.kind) {
                MediaKind.MP4 -> downloadDirect(item)
                MediaKind.HLS -> downloadHls(item)
            }
            finish(id, result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            mutate(id) { it.copy(status = DownloadStatus.FAILED, error = e.message ?: e.javaClass.simpleName, speedBps = 0) }
            persist()
        }
    }

    // ---------- MP4 directo (con reanudación por Range) ----------

    /** folder != null: descarga HLS guardada como carpeta de trozos + index.m3u8 (se reproduce con el soporte HLS nativo). */
    private class Result(val file: File, val ext: String, val folder: File? = null)

    private suspend fun downloadDirect(item: DownloadItem, allowRestart: Boolean = true): Result {
        val part = File(dir, "${item.id}.part")
        var offset = if (part.exists()) part.length() else 0L
        val req = request(item.url, item).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 416 && allowRestart) {
                part.delete()
                return downloadDirect(item, false)
            }
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Respuesta vacía")
            val type = resp.header("Content-Type")?.lowercase().orEmpty()
            if (type.startsWith("text/")) throw IOException("El servidor devolvió una página, no un vídeo")
            val append = resp.code == 206 && offset > 0
            if (!append) offset = 0
            val len = body.contentLength()
            mutate(item.id) { it.copy(totalBytes = if (len > 0) offset + len else -1) }
            FileOutputStream(part, append).use { out -> copy(body.byteStream(), out, item.id, offset) }
        }
        val ext = item.url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in setOf("mp4", "webm", "mov", "m4v", "mkv") } ?: "mp4"
        return Result(part, ext)
    }

    private suspend fun copy(input: InputStream, out: OutputStream, id: String, base: Long) {
        val buf = ByteArray(64 * 1024)
        var done = base
        var lastT = SystemClock.elapsedRealtime()
        var lastB = done
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            val now = SystemClock.elapsedRealtime()
            if (now - lastT >= 500) {
                val speed = (done - lastB) * 1000 / (now - lastT)
                mutate(id) { it.copy(bytesDownloaded = done, speedBps = speed) }
                lastT = now; lastB = done
            }
        }
        mutate(id) { it.copy(bytesDownloaded = done, speedBps = 0) }
    }

    // ---------- HLS (segmentos concatenados, AES-128 soportado) ----------

    private suspend fun downloadHls(item: DownloadItem): Result {
        val text = http.newCall(request(item.url, item).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body!!.string()
        }
        val playlist = HlsParser.parse(item.url, text)
        val media = (playlist as? HlsPlaylist.Media)?.media ?: throw IOException("Lista maestra: elige una calidad")
        if (media.drm) throw IOException("Vídeo protegido con DRM: no se puede descargar")
        val segs = media.segments
        if (segs.isEmpty()) throw IOException("Lista de reproducción vacía")

        // Se conserva la estructura original (trozos + lista): así el reproductor respeta las duraciones y
        // discontinuidades reales y se puede saltar a cualquier punto. Pegar los trozos en un solo .ts rompía
        // la duración y el avance cuando cada trozo trae sus propias marcas de tiempo.
        val folder = File(dir, "${item.id}.hls").apply { mkdirs() }
        val ext = if (media.fmp4) "m4s" else "ts"
        fun segFile(i: Int) = File(folder, "seg%05d.%s".format(i, ext))
        val initFile = File(folder, "init.mp4")
        val keys = HashMap<String, ByteArray>()

        if (media.initUrl != null && (!initFile.exists() || initFile.length() == 0L)) {
            atomicWrite(initFile, fetch(media.initUrl, item, media.initRange))
        }
        var done = 0
        while (done < segs.size && segFile(done).let { it.exists() && it.length() > 0 }) done++
        var bytes = (0 until done).sumOf { segFile(it).length() } + (if (initFile.exists()) initFile.length() else 0L)
        mutate(item.id) { it.copy(segmentsTotal = segs.size, segmentsDone = done, bytesDownloaded = bytes) }

        // El MP4 final se va montando MIENTRAS se descarga: un proceso paralelo añade cada trozo en cuanto está en
        // disco. Al bajar el último trozo el fichero está casi terminado (sin espera larga de "Procesando").
        // Ese proceso NO muere al pausar: sigue añadiendo lo ya descargado y espera. Al reanudar se reutiliza donde
        // se quedó. (Solo si se cierra la app del todo hay que rehacer la unión desde los trozos guardados.)
        val single = File(dir, "${item.id}.mp4.part")
        val session = muxSessions[item.id]?.takeIf { it.job.isActive } ?: run {
            val ready = kotlinx.coroutines.flow.MutableStateFlow(done)
            val job = muxScope.async {
                try {
                    remuxFast(
                        segs.size, { segFile(it) }, initFile.takeIf { media.initUrl != null }, segs.map { it.duration }, single, item.id,
                        awaitSegment = { i -> ready.first { it > i } },
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("VooDoo", "unión en paralelo falló", e)
                    false
                }
            }
            MuxSession(ready, job).also { muxSessions[item.id] = it }
        }
        session.ready.value = maxOf(session.ready.value, done)

        val index = File(folder, "index.m3u8")
        try {
        var lastT = SystemClock.elapsedRealtime()
        var lastB = bytes
        while (done < segs.size) {
            currentCoroutineContext().ensureActive()
            val chunk = (done until minOf(done + PARALLEL_SEGMENTS, segs.size)).toList()
            val sizes = coroutineScope {
                chunk.map { i ->
                    async {
                        val data = fetchSegment(segs[i], item, keys)
                        atomicWrite(segFile(i), data)
                        data.size.toLong()
                    }
                }.awaitAll()
            }
            done += chunk.size
            session.ready.value = done
            bytes += sizes.sum()
            val now = SystemClock.elapsedRealtime()
            val speed = if (now > lastT) (bytes - lastB) * 1000 / (now - lastT) else 0
            lastT = now; lastB = bytes
            mutate(item.id) {
                it.copy(segmentsDone = done, bytesDownloaded = bytes, speedBps = speed, totalBytes = bytes * segs.size / done)
            }
            if (now - lastPersist > 5000) persist()
        }

        val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n")
        sb.append("#EXT-X-TARGETDURATION:${kotlin.math.ceil(segs.maxOf { it.duration }).toInt().coerceAtLeast(1)}\n")
        sb.append("#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n")
        val mapLine = if (media.initUrl != null) "#EXT-X-MAP:URI=\"init.mp4\"\n" else ""
        sb.append(mapLine)
        segs.forEachIndexed { i, s ->
            if (s.discontinuity) { sb.append("#EXT-X-DISCONTINUITY\n"); sb.append(mapLine) }
            sb.append("#EXTINF:").append(String.format(java.util.Locale.US, "%.3f", s.duration)).append(",\n")
            sb.append(segFile(i).name).append('\n')
        }
        sb.append("#EXT-X-ENDLIST\n")
        index.writeText(sb.toString())
        } catch (t: Throwable) {
            // Pausa o error de red: la sesión de unión se conserva (ver arriba); se limpia al cancelar o borrar.
            throw t
        }

        // Solo queda esperar a que la unión (que iba en paralelo) termine de añadir los últimos trozos.
        mutate(item.id) { it.copy(status = DownloadStatus.PROCESSING, speedBps = 0) }
        val fast = try { session.job.await() } finally { muxSessions.remove(item.id) }
        // Respaldo: si la copia directa no fue posible, se conserva la carpeta de trozos + lista, que se reproduce igual.
        // (Antes se probaba después con Transformer, pero su escritor nativo puede abortar la app con algunos vídeos.)
        if (fast) {
            folder.deleteRecursively()
            return Result(single, "mp4")
        }
        single.delete()
        return Result(index, "m3u8", folder)
    }

    /**
     * Une los trozos en un MP4 copiando las muestras tal cual (MediaExtractor → MediaMuxer). Es una copia de datos:
     * cuesta lo que tarda en leerse y escribirse el fichero, no recodifica nada.
     */
    private suspend fun remuxFast(
        count: Int, segFile: (Int) -> File, init: File?, durations: List<Double>, out: File, id: String,
        awaitSegment: suspend (Int) -> Unit = {},
    ): Boolean {
        out.delete()
        var muxer: android.media.MediaMuxer? = null
        var started = false
        try {
            muxer = android.media.MediaMuxer(out.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTracks = HashMap<String, Int>() // "video"/"audio" -> pista del muxer
            val buf = java.nio.ByteBuffer.allocate(4 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            val nal = ByteArray(buf.capacity() + 64 * 1024)
            val nalBuf = java.nio.ByteBuffer.wrap(nal)
            var offsetUs = 0L
            var lastAudioUs = -1L
            val tmp = File(out.parentFile, "${id}.seg.tmp")
            for (i in 0 until count) {
                awaitSegment(i) // mientras se descarga: espera a que el trozo i esté en disco
                currentCoroutineContext().ensureActive()
                var src = segFile(i)
                if (init != null) { // fMP4: cada trozo necesita la cabecera (init) delante
                    tmp.outputStream().use { o -> init.inputStream().use { it.copyTo(o) }; src.inputStream().use { it.copyTo(o) } }
                    src = tmp
                }
                val ex = android.media.MediaExtractor()
                try {
                    ex.setDataSource(src.absolutePath)
                    val map = HashMap<Int, String>() // pista del extractor -> "video"/"audio"
                    for (t in 0 until ex.trackCount) {
                        val f = ex.getTrackFormat(t)
                        val kind = when {
                            f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true -> "video"
                            f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true -> "audio"
                            else -> continue
                        }
                        if (kind in map.values) continue
                        map[t] = kind
                        if (!started && kind !in outTracks) {
                            if (kind == "video" && f.containsKey(android.media.MediaFormat.KEY_ROTATION)) {
                                runCatching { muxer.setOrientationHint(f.getInteger(android.media.MediaFormat.KEY_ROTATION)) }
                            }
                            if (kind == "audio") runCatching { f.setInteger(android.media.MediaFormat.KEY_IS_ADTS, 0) } // se guardan tramas sin cabecera
                            outTracks[kind] = muxer.addTrack(f)
                        }
                        ex.selectTrack(t)
                    }
                    if (map.isEmpty()) throw IOException("Trozo $i sin pistas")
                    if (!started) { muxer.start(); started = true }
                    val segStart = ex.sampleTime.takeIf { it >= 0 } ?: 0L
                    var maxEnd = 0L
                    while (true) {
                        val t = ex.sampleTrackIndex
                        if (t < 0) break
                        val kind = map[t]
                        val dst = kind?.let { outTracks[it] }
                        buf.clear()
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) break
                        // Muestras vacías o diminutas: el escritor MP4 nativo se cae (aborta la app) con ellas. Se saltan.
                        if (dst != null && n > (if (kind == "video") 4 else 0)) {
                            val rel = (ex.sampleTime - segStart).coerceAtLeast(0L)
                            val adts = kind == "audio" && MuxUtil.isAdts(buf.array(), n)
                            if (adts) {
                                // En los .ts el audio AAC llega en paquetes con VARIAS tramas ADTS seguidas, cada una con su
                                // cabecera. Un MP4 necesita cada trama por separado y sin cabecera; si no, el audio (que marca
                                // el ritmo del reproductor) avanza 16 veces más lento y el vídeo se queda parado.
                                val bytes = buf.array()
                                for ((k, fr) in MuxUtil.splitAdts(bytes, n).withIndex()) {
                                    val frameUs = 1024L * 1_000_000L / fr.sampleRate
                                    val t = rel + k * frameUs
                                    // El audio nunca puede retroceder (el escritor lo rechaza): en las uniones entre trozos
                                    // se empuja lo justo para ir siempre después de la trama anterior.
                                    var ts = offsetUs + t
                                    if (ts < lastAudioUs + frameUs / 2) ts = lastAudioUs + frameUs // margen: el escritor redondea al reloj de la pista
                                    lastAudioUs = ts
                                    info.set(fr.offset, fr.length, ts, android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME)
                                    muxer.writeSampleData(dst, buf, info)
                                    if (t + frameUs > maxEnd) maxEnd = t + frameUs
                                }
                            } else if (kind == "video" && MuxUtil.isAnnexB(buf.array(), n)) {
                                // Vídeo H.264/H.265 con códigos de inicio: se reescribe con códigos uniformes de 4 bytes y sin
                                // unidades vacías. El escritor MP4 nativo da por hecho ese formato; con códigos de 3 bytes
                                // recorta datos y, en algunos vídeos, aborta la app entera.
                                val m = MuxUtil.normalizeAnnexB(buf.array(), n, nal)
                                if (m > 4) {
                                    info.set(0, m, offsetUs + rel, if (ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                                    muxer.writeSampleData(dst, nalBuf, info)
                                    if (rel > maxEnd) maxEnd = rel
                                }
                            } else {
                                var ts = offsetUs + rel
                                if (kind == "audio") { if (ts < lastAudioUs + 1000) ts = lastAudioUs + 1000; lastAudioUs = ts }
                                info.set(0, n, ts, if (ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                                muxer.writeSampleData(dst, buf, info)
                                if (rel > maxEnd) maxEnd = rel
                            }
                        }
                        ex.advance()
                    }
                    // El siguiente trozo empieza donde acaba este (duración de la lista, o la real si es mayor).
                    offsetUs += maxOf((durations.getOrElse(i) { 0.0 } * 1_000_000).toLong(), maxEnd)
                } finally {
                    runCatching { ex.release() }
                }
                mutate(id) { if (it.status == DownloadStatus.PROCESSING) it.copy(segmentsDone = i + 1) else it }
            }
            tmp.delete()
            muxer.stop()
            muxer.release(); muxer = null
            return out.exists() && out.length() > 0
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.e("VooDoo", "remuxFast falló", e)
            return false
        } finally {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            File(out.parentFile, "${id}.seg.tmp").delete()
        }
    }

    private suspend fun remuxToMp4(playlist: File, out: File, id: String, totalSegs: Int): Boolean {
        out.delete()
        val ok = withTimeoutOrNull(30 * 60_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    val main = Handler(Looper.getMainLooper())
                    val holder = ProgressHolder()
                    var transformer: Transformer? = null
                    val ticker = object : Runnable {
                        override fun run() {
                            val t = transformer ?: return
                            if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                                mutate(id) { it.copy(segmentsDone = holder.progress * totalSegs / 100) }
                            }
                            main.postDelayed(this, 500)
                        }
                    }
                    val listener = object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            main.removeCallbacks(ticker); if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            main.removeCallbacks(ticker); if (cont.isActive) cont.resume(false)
                        }
                    }
                    try {
                        val t = Transformer.Builder(ctx).addListener(listener).build()
                        transformer = t
                        val mi = MediaItem.Builder().setUri(Uri.fromFile(playlist)).setMimeType(MimeTypes.APPLICATION_M3U8).build()
                        t.start(EditedMediaItem.Builder(mi).build(), out.absolutePath)
                        main.post(ticker)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resume(false)
                    }
                    cont.invokeOnCancellation { main.post { main.removeCallbacks(ticker); runCatching { transformer?.cancel() } } }
                }
            }
        }
        return ok == true && out.exists() && out.length() > 0
    }

    private fun atomicWrite(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }

    private suspend fun fetchSegment(s: HlsSegment, item: DownloadItem, keys: MutableMap<String, ByteArray>): ByteArray {
        val raw = fetch(s.url, item, s.range)
        val k = s.key ?: return raw
        val keyBytes = synchronized(keys) { keys[k.uri] } ?: fetch(k.uri, item).also { synchronized(keys) { keys[k.uri] = it } }
        val iv = k.iv ?: ByteArray(16).also { b ->
            var v = s.seq
            for (i in 15 downTo 8) { b[i] = (v and 0xff).toByte(); v = v shr 8 }
        }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        return c.doFinal(raw)
    }

    private suspend fun fetch(url: String, item: DownloadItem, range: LongArray? = null, attempts: Int = 3): ByteArray {
        var last: Exception? = null
        repeat(attempts) { n ->
            currentCoroutineContext().ensureActive()
            try {
                val req = request(url, item).apply {
                    range?.let { header("Range", "bytes=${it[0]}-${it[0] + it[1] - 1}") }
                }.build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val bytes = r.body!!.bytes()
                    // Si el servidor ignora Range y manda el fichero entero, se recorta aquí.
                    return if (range != null && r.code == 200) bytes.copyOfRange(range[0].toInt(), minOf(bytes.size.toLong(), range[0] + range[1]).toInt()) else bytes
                }
            } catch (e: IOException) {
                last = e
                delay(500L * (n + 1))
            }
        }
        throw last ?: IOException("Error de red")
    }

    // ---------- util ----------

    private fun request(url: String, item: DownloadItem): Request.Builder {
        val b = Request.Builder().url(url)
        if (item.userAgent.isNotBlank()) b.header("User-Agent", item.userAgent)
        if (item.pageUrl.isNotBlank()) b.header("Referer", item.pageUrl)
        CookieManager.getInstance().getCookie(url)?.let { b.header("Cookie", it) }
        return b
    }

    private fun finish(id: String, r: Result) {
        val item = get(id) ?: return
        val base = sanitize(item.title).take(80).trim() + " [" + sanitize(item.label).take(12) + "]" // la calidad nunca se recorta
        if (r.folder != null) {
            var target = File(dir, base)
            var n = 2
            while (target.exists()) target = File(dir, "$base ($n)").also { n++ }
            if (!r.folder.renameTo(target)) throw IOException("No se pudo guardar el vídeo")
            val size = target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            mutate(id) {
                it.copy(
                    status = DownloadStatus.COMPLETED, filePath = File(target, "index.m3u8").absolutePath, bytesDownloaded = size,
                    totalBytes = size, speedBps = 0, error = null,
                )
            }
            persist()
            notifyDone()
            return
        }
        var target = File(dir, "$base.${r.ext}")
        var n = 2
        while (target.exists()) target = File(dir, "$base ($n).${r.ext}").also { n++ }
        if (!r.file.renameTo(target)) {
            r.file.copyTo(target, overwrite = true); r.file.delete()
        }
        // Con carpeta permanente elegida, el vídeo se guarda ALLÍ (y se borra el temporal): no se pierde al desinstalar.
        var path = target.absolutePath
        var size = target.length()
        val tree = settings.flow.value.exportTreeUri
        if (tree.isNotBlank()) {
            mutate(id) { it.copy(status = DownloadStatus.PROCESSING, speedBps = 0) }
            runCatching { Exporter.copy(ctx, tree, target, target.name) }
                .onSuccess { uri -> path = uri; target.delete() }
                .onFailure { android.util.Log.e("VooDoo", "no se pudo guardar en la carpeta permanente; queda en la privada", it) }
        }
        mutate(id) {
            it.copy(
                status = DownloadStatus.COMPLETED, filePath = path, bytesDownloaded = size,
                totalBytes = size, speedBps = 0, error = null,
            )
        }
        persist()
        notifyDone()
    }

    /** Mueve a la carpeta permanente los vídeos que aún están en la privada. Devuelve (movidos, fallidos, omitidos). */
    fun moveToFolder(items: List<DownloadItem>): Triple<Int, Int, Int> {
        val tree = settings.flow.value.exportTreeUri
        var ok = 0; var failed = 0; var skipped = 0
        for (it in items) {
            val p = it.filePath
            val f = p?.let { x -> File(x) }
            if (p == null || Exporter.isDocUri(p) || f == null || !f.isFile || f.name.endsWith(".m3u8")) { skipped++; continue }
            runCatching { Exporter.copy(ctx, tree, f, f.name) }
                .onSuccess { uri ->
                    mutate(it.id) { x -> x.copy(filePath = uri) }
                    f.delete(); ok++
                }.onFailure { failed++ }
        }
        persist()
        return Triple(ok, failed, skipped)
    }

    /** Pasa a .vdo los vídeos de la carpeta permanente que se guardaron como .mp4 (versiones anteriores). */
    fun migrateFolderToVdo() {
        if (settings.flow.value.exportTreeUri.isBlank()) return
        var changed = false
        _items.value.filter { Exporter.isDocUri(it.filePath) && it.filePath!!.let { p -> Exporter.isLegacyName(ctx, p) } }.forEach { it ->
            Exporter.renameToVdo(ctx, it.filePath!!)?.let { newUri -> if (newUri != it.filePath) { mutate(it.id) { x -> x.copy(filePath = newUri) }; changed = true } }
        }
        if (changed) persist()
    }

    /** Añade a la lista los vídeos que ya hay en la carpeta permanente (p. ej. tras reinstalar la app). Devuelve cuántos. */
    fun adoptFromFolder(): Int {
        val tree = settings.flow.value.exportTreeUri
        if (tree.isBlank()) return 0
        val known = _items.value.mapNotNull { it.filePath }.toSet()
        var added = 0
        for ((uri, name, size) in Exporter.list(ctx, tree)) {
            if (uri in known) continue
            _items.update { l ->
                l + DownloadItem(
                    id = "loc-" + System.nanoTime().toString(36), title = name.substringBeforeLast('.'), url = "", pageUrl = "",
                    kind = MediaKind.MP4, label = "Carpeta", status = DownloadStatus.COMPLETED, bytesDownloaded = size,
                    totalBytes = size, filePath = uri, createdAt = System.currentTimeMillis(),
                )
            }
            added++
        }
        if (added > 0) persist()
        return added
    }

    private fun sanitize(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(90).ifBlank { "video" }

    private fun get(id: String) = _items.value.firstOrNull { it.id == id }

    private fun mutate(id: String, f: (DownloadItem) -> DownloadItem) {
        _items.update { l -> l.map { if (it.id == id) f(it) else it } }
    }

    @Synchronized
    private fun persist() {
        lastPersist = SystemClock.elapsedRealtime()
        runCatching { store.writeText(json.encodeToString(_items.value)) }
    }

    private fun load(): List<DownloadItem> = runCatching {
        json.decodeFromString<List<DownloadItem>>(store.readText())
    }.getOrDefault(emptyList()).mapNotNull {
        when {
            it.status == DownloadStatus.COMPLETED && it.filePath?.let { p -> if (Exporter.isDocUri(p)) Exporter.exists(ctx, p) else File(p).exists() } != true -> null
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PROCESSING -> it.copy(status = DownloadStatus.PAUSED, speedBps = 0)
            else -> it
        }
    }

    private fun onUnmetered(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun ensureChannels() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // Canales antiguos (con sonido/icono visible y el de "completadas"): se eliminan.
        runCatching { nm.deleteNotificationChannel("progress"); nm.deleteNotificationChannel(CH_DONE) }
        // IMPORTANCE_MIN: sin icono en la barra de estado, sin sonido ni vibración, y colapsada al final de la lista.
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, "Servicio en segundo plano", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                description = "Necesaria para que Android deje terminar las descargas con la app cerrada."
            }
        )
    }

    /** Ya no hay aviso de "vídeo descargado": a propósito, la app no avisa de nada. */
    fun clearCompletedNotice() {
        NotificationManagerCompat.from(ctx).cancel(NOTIF_DONE)
    }

    private fun notifyDone() { /* sin notificación */ }

    companion object {
        const val CH_PROGRESS = "progress_min"
        const val CH_DONE = "done"
        private const val NOTIF_DONE = 2
        private const val PARALLEL_SEGMENTS = 6
    }
}
