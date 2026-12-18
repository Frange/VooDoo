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
    override val detected get() = Graph.sniffer.found
    override val settings: StateFlow<AppSettings> get() = Graph.settings.flow
    override val updateState get() = Graph.updater.state
    override val blocklistSize get() = Graph.blocker.size

    override val appVersion: String get() = BuildConfig.VERSION_NAME
    override val storagePath: String get() = Graph.engine.dir.absolutePath
    override val hasUpdateToken: Boolean get() = Graph.secrets.has("github_token")

    override fun updateSettings(transform: (AppSettings) -> AppSettings) = Graph.settings.update(transform)

    override fun download(candidate: VideoCandidate) = Graph.engine.enqueue(candidate, Graph.sniffer.userAgent)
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

    override suspend fun thumbnail(item: DownloadItem): ImageBitmap? {
        val path = item.filePath ?: return null
        thumbs.get(path)?.let { return it.asImageBitmap() }
        return withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(path)
                    val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    r.getScaledFrameAtTime(dur * 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 202)
                } finally {
                    r.release()
                }
            }.getOrNull()?.also { thumbs.put(path, it) }?.asImageBitmap()
        }
    }

    override fun setUpdateToken(token: String) = Graph.secrets.put("github_token", token)
    override fun checkForUpdates() { scope.launch { Graph.updater.check() } }
    override fun downloadUpdate() { scope.launch { Graph.updater.download() } }
    override fun installUpdate() = Graph.updater.install()

    override fun refreshBlocklist() { scope.launch { Graph.blocker.refreshRemote() } }

    override fun clearBrowsingData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        BrowserHolder.current?.clearData()
    }
}
