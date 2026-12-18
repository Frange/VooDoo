package app.voodoo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.voodoo.VooDooPlatform
import app.voodoo.model.DownloadItem
import app.voodoo.model.DownloadStatus
import app.voodoo.model.MediaKind

@Composable
fun DownloadsScreen(platform: VooDooPlatform) {
    val all by platform.downloads.collectAsState()
    val active = all.filter { it.status != DownloadStatus.COMPLETED }.sortedBy { it.createdAt }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Descargando", if (active.isEmpty()) null else "${active.size}")
        if (active.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active.any { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PROCESSING })
                    OutlinedButton(onClick = { active.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PROCESSING }.forEach { platform.pause(it.id) } }) { Text("Pausar todo") }
                if (active.any { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED })
                    OutlinedButton(onClick = { active.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }.forEach { platform.resume(it.id) } }) { Text("Reanudar todo") }
            }
        }
        if (active.isEmpty()) {
            EmptyState(
                Icons.Default.CloudDownload,
                "Sin descargas activas",
                "Navega en Home: cuando VooDoo detecte un vídeo aparecerá un botón para descargarlo.",
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(active, key = { it.id }) { DownloadCard(it, platform) }
            }
        }
    }
}

@Composable
private fun DownloadCard(item: DownloadItem, platform: VooDooPlatform) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Eliminar descarga") },
        text = { Text("Se cancelará «${item.title}» y se borrará lo descargado hasta ahora.") },
        confirmButton = { TextButton(onClick = { platform.cancel(item.id); confirm = false }) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Volver") } },
    )
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                "${item.label} · ${if (item.kind == MediaKind.HLS) "HLS" else "MP4"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(10.dp))
            val p = item.progress
            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.PROCESSING) {
                if (p >= 0f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    statusText(item),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                when (item.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.PROCESSING ->
                        IconButton(onClick = { platform.pause(item.id) }) { Icon(Icons.Default.Pause, "Pausar") }
                    DownloadStatus.PAUSED ->
                        IconButton(onClick = { platform.resume(item.id) }) { Icon(Icons.Default.PlayArrow, "Reanudar") }
                    DownloadStatus.FAILED ->
                        IconButton(onClick = { platform.retry(item.id) }) { Icon(Icons.Default.Refresh, "Reintentar") }
                    else -> {}
                }
                IconButton(onClick = { confirm = true }) { Icon(Icons.Default.Delete, "Eliminar") }
            }
        }
    }
}

private fun statusText(i: DownloadItem): String = when (i.status) {
    DownloadStatus.QUEUED -> "En cola"
    DownloadStatus.PROCESSING -> "Guardando en un solo archivo… ${if (i.progress >= 0) "${(i.progress * 100).toInt()}%" else ""}"
    DownloadStatus.PAUSED -> "Pausado · ${formatBytes(i.bytesDownloaded)}"
    DownloadStatus.FAILED -> i.error ?: "Error"
    else -> {
        val pct = if (i.progress >= 0) "${(i.progress * 100).toInt()}% · " else ""
        val size = if (i.kind == MediaKind.HLS && i.totalBytes > 0) "${formatBytes(i.bytesDownloaded)} / ~${formatBytes(i.totalBytes)}"
        else if (i.totalBytes > 0) "${formatBytes(i.bytesDownloaded)} / ${formatBytes(i.totalBytes)}"
        else formatBytes(i.bytesDownloaded)
        listOf("$pct$size", formatSpeed(i.speedBps)).filter { it.isNotBlank() }.joinToString(" · ")
    }
}
