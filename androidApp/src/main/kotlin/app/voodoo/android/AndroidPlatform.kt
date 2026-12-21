package app.voodoo.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.voodoo.VooDooPlatform
import app.voodoo.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AndroidPlatform(private val ctx: Context) : VooDooPlatform {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val thumbs = LruCache<String, Bitmap>(48)

    override val downloads get() = Graph.engine.items
    override val settings: StateFlow<AppSettings> get() = Graph.settings.flow
    override val updateState get() = Graph.updater.state
    override val blocklistSize get() = Graph.blocker.size
    override val historySize get() = Graph.history.size

    override val appVersion: String get() = BuildConfig.VERSION_NAME
    override val storagePath: String get() = Graph.engine.dir.absolutePath
    override val hasUpdateToken: Boolean get() = Graph.secrets.has("github_token")

    override fun updateSettings(transform: (AppSettings) -> AppSettings) = Graph.settings.update(transform)

    override fun download(candidate: VideoCandidate) = Graph.engine.enqueue(candidate)
    override fun pause(id: String) = Graph.engine.pause(id)
    override fun resume(id: String) = Graph.engine.resume(id)
    override fun cancel(id: String) = Graph.engine.cancel(id)
    override fun retry(id: String) = Graph.engine.retry(id)
    override fun delete(id: String) = Graph.engine.delete(id)

    override fun play(item: DownloadItem) {
        val path = item.filePath ?: return
        ctx.startActivity(
            Intent(ctx, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_PATH, path)
                .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    override suspend fun thumbnail(item: DownloadItem): ImageBitmap? = videoInfo(item).thumbnail

    private val infoCache = HashMap<String, VideoInfo>()
    private val thumbDir get() = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    private val durPrefs get() = ctx.getSharedPreferences("voodoo_durations", Context.MODE_PRIVATE)

    override suspend fun videoInfo(item: DownloadItem): VideoInfo {
        val path = item.filePath ?: return VideoInfo(null, 0)
        synchronized(infoCache) { infoCache[item.id]?.let { return it } }
        val info = withContext(Dispatchers.IO) {
            val jpg = File(thumbDir, item.id + ".jpg")
            val savedDur = durPrefs.getLong(item.id, -1L)
            // 1) Lo ya calculado en una ocasión anterior.
            if (jpg.exists() && savedDur >= 0) {
                val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(jpg.absolutePath) }.getOrNull()
                if (bmp != null) return@withContext VideoInfo(bmp.asImageBitmap(), savedDur)
            }
            // 2) Se calcula ahora.
            val r = MediaMetadataRetriever()
            try {
                if (Exporter.isDocUri(path)) r.setDataSource(ctx, android.net.Uri.parse(path))
                else {
                    // En descargas HLS (carpeta de trozos) el "fichero" es la lista; se saca el fotograma del primer trozo.
                    val src = if (path.endsWith(".m3u8")) File(path).parentFile?.listFiles { f -> f.name.startsWith("seg") }?.minByOrNull { it.name }?.absolutePath ?: path else path
                    r.setDataSource(src)
                }
                val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val bmp = representativeFrame(r, dur)
                if (bmp != null) {
                    runCatching { jpg.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
                    durPrefs.edit().putLong(item.id, dur).apply()
                }
                VideoInfo(bmp?.asImageBitmap(), dur)
            } catch (e: Exception) {
                VideoInfo(null, 0)
            } finally {
                runCatching { r.release() }
            }
        }
        if (info.thumbnail != null) synchronized(infoCache) { infoCache[item.id] = info }
        return info
    }

    /** Un fotograma que muestre algo: prueba varios puntos del vídeo y se queda con el primero que no sea (casi) negro. */
    private fun representativeFrame(r: MediaMetadataRetriever, durMs: Long): Bitmap? {
        var best: Bitmap? = null
        var bestLuma = -1
        for (pct in intArrayOf(10, 25, 40, 55, 70)) {
            val bmp = runCatching {
                r.getScaledFrameAtTime(durMs * 10L * pct, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270)
            }.getOrNull() ?: continue
            val luma = averageLuma(bmp)
            if (luma > bestLuma) { best?.recycle(); best = bmp; bestLuma = luma } else bmp.recycle()
            if (bestLuma >= 28) break // suficientemente claro
        }
        return best
    }

    private fun averageLuma(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 16, 9, true)
        var sum = 0L
        for (y in 0 until 9) for (x in 0 until 16) {
            val c = s.getPixel(x, y)
            sum += (android.graphics.Color.red(c) * 299 + android.graphics.Color.green(c) * 587 + android.graphics.Color.blue(c) * 114) / 1000
        }
        if (s !== b) s.recycle()
        return (sum / (16 * 9)).toInt()
    }

    override fun setUpdateToken(token: String) = Graph.secrets.put("github_token", token)
    override fun checkForUpdates() { scope.launch { Graph.updater.check() } }
    override fun downloadUpdate() { scope.launch { Graph.updater.download() } }
    override fun installUpdate() = Graph.updater.install()

    // ---------- grupos del Reproductor ----------
    override val groups get() = Graph.groups.groups
    override fun createGroup(name: String) = Graph.groups.create(name)
    override fun renameGroup(id: String, name: String) = Graph.groups.rename(id, name)
    override fun deleteGroup(id: String, deleteVideos: Boolean) {
        val inside = Graph.engine.items.value.filter { it.groupId == id }.map { it.id }
        if (deleteVideos) inside.forEach { Graph.engine.delete(it) } else Graph.engine.setGroup(inside.toSet(), null)
        Graph.groups.remove(id)
    }
    override fun moveToGroup(itemIds: Set<String>, groupId: String?) = Graph.engine.setGroup(itemIds, groupId)

    override fun rate(itemIds: Set<String>, stars: Int) = Graph.engine.setRating(itemIds, stars.coerceIn(0, 5))

    override fun refreshBlocklist() { scope.launch { Graph.blocker.refreshRemote() } }

    // ---------- copia de vídeos a una carpeta elegida ----------
    override fun pickExportFolder() {
        ExportBridge.pickFolder?.invoke { uri ->
            if (uri != null) {
                Graph.settings.update { it.copy(exportTreeUri = uri) }
                // Si en esa carpeta ya hay vídeos de VooDoo (p. ej. tras reinstalar), reaparecen en el Reproductor.
                scope.launch {
                    val n = withContext(Dispatchers.IO) { Graph.engine.adoptFromFolder().also { Graph.engine.migrateFolderToVdo() } }
                    toast(if (n > 0) "Recuperados $n vídeos de la carpeta" else "Carpeta lista: los vídeos nuevos se guardarán allí")
                }
            }
        }
    }

    override fun exportFolderLabel(uri: String): String = Exporter.label(ctx, uri)

    private fun toast(msg: String) = android.os.Handler(android.os.Looper.getMainLooper()).post {
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    override fun exportToFolder(items: List<DownloadItem>) {
        if (Graph.settings.flow.value.exportTreeUri.isBlank()) { toast("Primero elige la carpeta en Ajustes → Vídeo"); return }
        scope.launch {
            val (ok, failed, skipped) = withContext(Dispatchers.IO) { Graph.engine.moveToFolder(items) }
            toast(buildString {
                append("Movidos a tu carpeta: $ok")
                if (skipped > 0) append(" · sin mover (ya estaban allí o no son un solo fichero): $skipped")
                if (failed > 0) append(" · con error: $failed")
            })
        }
    }

    // ---------- galería ----------
    private val _import = kotlinx.coroutines.flow.MutableStateFlow<ImportState>(ImportState.Idle)
    override val importState: StateFlow<ImportState> get() = _import

    private val galleryPerm get() =
        if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_VIDEO else android.Manifest.permission.READ_EXTERNAL_STORAGE

    override fun hasGalleryAccess(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, galleryPerm) == android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun requestGalleryAccess(onResult: (Boolean) -> Unit) {
        GalleryBridge.requestPermission?.invoke(onResult) ?: onResult(false)
    }

    override suspend fun galleryVideos(): List<GalleryVideo> = withContext(Dispatchers.IO) {
        val out = ArrayList<GalleryVideo>()
        val base = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf(
            android.provider.MediaStore.Video.Media._ID, android.provider.MediaStore.Video.Media.DISPLAY_NAME,
            android.provider.MediaStore.Video.Media.BUCKET_DISPLAY_NAME, android.provider.MediaStore.Video.Media.SIZE,
            android.provider.MediaStore.Video.Media.DURATION, android.provider.MediaStore.Video.Media.DATE_ADDED,
        )
        runCatching {
            ctx.contentResolver.query(base, cols, null, null, android.provider.MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    out += GalleryVideo(
                        id = id, uri = android.content.ContentUris.withAppendedId(base, id).toString(),
                        name = c.getString(1) ?: "video", bucket = c.getString(2) ?: "", sizeBytes = c.getLong(3),
                        durationMs = c.getLong(4), dateAdded = c.getLong(5),
                    )
                }
            }
        }
        out
    }

    override suspend fun galleryThumbnail(video: GalleryVideo): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            ctx.contentResolver.loadThumbnail(android.net.Uri.parse(video.uri), android.util.Size(320, 180), null).asImageBitmap()
        }.getOrNull()
    }

    /** Copia cada vídeo a la carpeta oculta, verifica la copia y luego pide al sistema borrar los originales. */
    override fun importFromGallery(videos: List<GalleryVideo>) {
        if (_import.value is ImportState.Running || videos.isEmpty()) return
        _import.value = ImportState.Running(0, videos.size, videos.first().name)
        scope.launch {
            val copied = ArrayList<android.net.Uri>()
            var failed = 0
            withContext(Dispatchers.IO) {
                val dir = Graph.engine.dir
                videos.forEachIndexed { i, v ->
                    _import.value = ImportState.Running(i, videos.size, v.name)
                    val uri = android.net.Uri.parse(v.uri)
                    val base = v.name.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(90).ifBlank { "video" }
                    val ext = v.name.substringAfterLast('.', "mp4")
                    var target = File(dir, "$base.$ext")
                    var n = 2
                    while (target.exists()) target = File(dir, "$base ($n).$ext").also { n++ }
                    val ok = runCatching {
                        ctx.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it, 1 shl 20) } }
                        target.length() > 0 && (v.sizeBytes <= 0 || target.length() == v.sizeBytes)
                    }.getOrDefault(false)
                    if (ok) {
                        Graph.engine.addLocal(target, base)
                        copied += uri
                    } else {
                        target.delete(); failed++
                    }
                }
            }
            val finish = { removed: Boolean -> _import.value = ImportState.Finished(copied.size, failed, removed) }
            val del = GalleryBridge.requestDelete
            if (copied.isEmpty() || del == null) finish(false) else del(copied, finish)
        }
    }

    override fun resetImport() { _import.value = ImportState.Idle }

    override fun clearBrowsingData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        BrowserHolder.current?.clearData()
        Graph.history.clear()
    }

    override fun clearHistory() = Graph.history.clear()
}
