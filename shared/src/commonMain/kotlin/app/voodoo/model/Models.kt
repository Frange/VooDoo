package app.voodoo.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaKind { MP4, HLS }

@Serializable
enum class DownloadStatus { QUEUED, DOWNLOADING, PROCESSING, PAUSED, FAILED, COMPLETED }

@Serializable
enum class SearchEngine(val label: String, val template: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BRAVE("Brave", "https://search.brave.com/search?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/do/search?q=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
}

/** Un vídeo detectado en la página (una calidad concreta). */
data class VideoCandidate(
    val id: String,
    val url: String,
    val pageUrl: String,
    val title: String,
    val kind: MediaKind,
    /** "1080p", "720p", "Original"… */
    val label: String,
    val height: Int = 0,
    val bandwidth: Long = 0,
    val sizeBytes: Long = -1,
    val sizeIsEstimate: Boolean = false,
    val userAgent: String = "",
    val durationSec: Double = 0.0,
    /** Candidatos con el mismo grupo son calidades del mismo vídeo. */
    val group: String = id,
)

@Serializable
data class DownloadItem(
    val id: String,
    val title: String,
    val url: String,
    val pageUrl: String,
    val kind: MediaKind,
    val label: String,
    val userAgent: String = "",
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = -1,
    val segmentsDone: Int = 0,
    val segmentsTotal: Int = 0,
    val speedBps: Long = 0,
    val filePath: String? = null,
    val error: String? = null,
    val createdAt: Long = 0,
    /** Grupo del Reproductor al que pertenece (null = sin grupo). */
    val groupId: String? = null,
    /** Favorito: 0 = no, 1..5 = estrellas. */
    val rating: Int = 0,
) {
    /** 0..1, o -1 si no se puede calcular. */
    val progress: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            kind == MediaKind.HLS && segmentsTotal > 0 -> segmentsDone.toFloat() / segmentsTotal
            totalBytes > 0 -> (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
            else -> -1f
        }
}

@Serializable
data class AppSettings(
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val blockAds: Boolean = true,
    val blockPopups: Boolean = true,
    val blockRedirects: Boolean = true,
    val allowThirdPartyCookies: Boolean = false,
    val desktopMode: Boolean = false,
    /** Segundos en segundo plano antes de volver a pedir autenticación. */
    val lockTimeoutSec: Int = 0,
    /** Oculta la app en recientes y bloquea capturas de pantalla. */
    val secureScreen: Boolean = true,
    val maxParallel: Int = 2,
    val wifiOnly: Boolean = false,
    /** "propietario/repositorio" del repo privado de GitHub con las releases. */
    val updateRepo: String = "",
    /** Sitios bloqueados a mano (el dominio y sus subdominios, en cualquier página). */
    val blockedDomains: List<String> = emptyList(),
    /** Elementos ocultados por sitio: dominio -> selectores CSS. */
    val hiddenElements: Map<String, List<String>> = emptyMap(),
    /** Se ignoran los vídeos más cortos que esto (0 = sin límite). */
    val minDurationSec: Int = 300,
    /** Se ignoran los vídeos más pequeños que esto, en MB (0 = sin límite). */
    val minSizeMb: Int = 20,
    /** Segundos que saltan los dobles toques del reproductor. */
    val seekSeconds: Int = 10,
    /** Carpeta (elegida por el usuario) donde se guardan copias de los vídeos; sobrevive a desinstalar la app. */
    val exportTreeUri: String = "",
    /** Reproductor: vídeos por fila (1 = listado, 2, 3 o 4 = cuadrícula). */
    val gridColumns: Int = 1,
    /** Reproductor: los favoritos (más estrellas) salen antes. */
    val favoritesFirst: Boolean = false,
    /** Al abrir la app se recuperan las pestañas que había abiertas. */
    val restoreTabs: Boolean = true,
    /** Guarda las páginas visitadas para sugerirlas al escribir en la barra. */
    val saveHistory: Boolean = true,
    /** Sitios donde se permiten siempre las ventanas emergentes (logins, paneles, filtros…). */
    val popupAllowedSites: List<String> = emptyList(),
    /** Sitios donde se pausa TODA la protección (anuncios, pop-ups, redirecciones, ocultar elementos). */
    val unprotectedSites: List<String> = emptyList(),
)

/** Carpeta del Reproductor para agrupar vídeos. */
@Serializable
data class VideoGroup(val id: String, val name: String, val createdAt: Long = 0)

/** Miniatura y duración de un vídeo ya descargado. */
class VideoInfo(val thumbnail: androidx.compose.ui.graphics.ImageBitmap?, val durationMs: Long)

/** Un vídeo de la galería del móvil (MediaStore). */
data class GalleryVideo(
    val id: Long,
    val uri: String,
    val name: String,
    val bucket: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val dateAdded: Long,
)

sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val done: Int, val total: Int, val current: String) : ImportState
    /** removed = el usuario autorizó borrar los originales de la galería. */
    data class Finished(val copied: Int, val failed: Int, val removed: Boolean) : ImportState
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val version: String, val notes: String) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data object ReadyToInstall : UpdateState
    data class Error(val message: String) : UpdateState
}
