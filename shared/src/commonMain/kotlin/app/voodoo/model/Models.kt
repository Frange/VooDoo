package app.voodoo.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaKind { MP4, HLS }

@Serializable
enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, FAILED, COMPLETED }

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
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val version: String, val notes: String) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data object ReadyToInstall : UpdateState
    data class Error(val message: String) : UpdateState
}
