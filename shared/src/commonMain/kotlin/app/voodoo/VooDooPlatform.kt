package app.voodoo

import androidx.compose.ui.graphics.ImageBitmap
import app.voodoo.model.*
import kotlinx.coroutines.flow.StateFlow

/** Todo lo que la UI común necesita de la plataforma (implementado en androidApp). */
interface VooDooPlatform {
    val downloads: StateFlow<List<DownloadItem>>
    val settings: StateFlow<AppSettings>
    val updateState: StateFlow<UpdateState>
    val blocklistSize: StateFlow<Int>
    val historySize: StateFlow<Int>

    val appVersion: String
    val storagePath: String
    val hasUpdateToken: Boolean

    fun updateSettings(transform: (AppSettings) -> AppSettings)

    fun download(candidate: VideoCandidate)
    fun pause(id: String)
    fun resume(id: String)
    fun cancel(id: String)
    fun retry(id: String)
    fun delete(id: String)
    fun play(item: DownloadItem)
    suspend fun thumbnail(item: DownloadItem): ImageBitmap?
    /** Miniatura (un fotograma representativo) y duración. Se guardan en disco: solo se calculan una vez por vídeo. */
    suspend fun videoInfo(item: DownloadItem): VideoInfo

    fun setUpdateToken(token: String)
    fun checkForUpdates()
    fun downloadUpdate()
    fun installUpdate()

    // ---- grupos del Reproductor ----
    val groups: StateFlow<List<VideoGroup>>
    fun createGroup(name: String): String
    fun renameGroup(id: String, name: String)
    /** Borra el grupo. Con [deleteVideos] también borra los vídeos de dentro; si no, vuelven a la lista general. */
    fun deleteGroup(id: String, deleteVideos: Boolean)
    /** Mueve vídeos a un grupo (null = sacarlos de cualquier grupo). */
    fun moveToGroup(itemIds: Set<String>, groupId: String?)

    /** Puntúa vídeos como favoritos: 1..5 estrellas, 0 = quitar de favoritos. */
    fun rate(itemIds: Set<String>, stars: Int)

    fun refreshBlocklist()
    // ---- importar vídeos de la galería (mover a la carpeta oculta de VooDoo) ----
    val importState: StateFlow<ImportState>
    fun hasGalleryAccess(): Boolean
    fun requestGalleryAccess(onResult: (Boolean) -> Unit)
    suspend fun galleryVideos(): List<GalleryVideo>
    suspend fun galleryThumbnail(video: GalleryVideo): ImageBitmap?
    fun importFromGallery(videos: List<GalleryVideo>)
    fun resetImport()

    // ---- copia de seguridad de vídeos en una carpeta elegida por el usuario ----
    fun pickExportFolder()
    fun exportFolderLabel(uri: String): String
    fun exportToFolder(items: List<DownloadItem>)

    fun clearBrowsingData()
    fun clearHistory()
}
