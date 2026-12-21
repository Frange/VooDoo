package app.voodoo.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.voodoo.VooDooPlatform
import app.voodoo.model.DownloadItem
import app.voodoo.model.DownloadStatus
import app.voodoo.model.VideoInfo

private enum class Sort(val label: String) {
    RECENT("Recientes"), BIGGEST("Mayor tamaño"), SMALLEST("Menor tamaño"), NAME("Nombre")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FinishedScreen(platform: VooDooPlatform) {
    val all by platform.downloads.collectAsState()
    var sort by rememberSaveable { mutableStateOf(Sort.RECENT) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    if (picker) { GalleryPicker(platform) { picker = false }; return }

    val done = all.filter { it.status == DownloadStatus.COMPLETED }.let { l ->
        when (sort) {
            Sort.RECENT -> l.sortedByDescending { it.createdAt }
            Sort.BIGGEST -> l.sortedByDescending { it.bytesDownloaded }
            Sort.SMALLEST -> l.sortedBy { it.bytesDownloaded }
            Sort.NAME -> l.sortedBy { it.title.lowercase() }
        }
    }
    // Si se borra algo desde fuera, limpiar la selección.
    val validSelected = selected.filter { id -> done.any { it.id == id } }.toSet()
    val selecting = validSelected.isNotEmpty()

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, "Salir de la selección") }
                Text(
                    "${validSelected.size} seleccionados · ${formatBytes(done.filter { it.id in validSelected }.sumOf { it.bytesDownloaded })}",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { selected = done.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, "Seleccionar todo") }
                IconButton(onClick = {
                    platform.exportToFolder(done.filter { it.id in validSelected })
                    selected = emptySet()
                }) { Icon(Icons.Default.Save, "Mover a mi carpeta permanente") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Eliminar seleccionados") }
            }
        } else {
            ScreenTitle("Reproductor", if (done.isEmpty()) null else "${done.size} · ${formatBytes(done.sumOf { it.bytesDownloaded })}")
        }

        if (!selecting) {
            OutlinedButton(onClick = { picker = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Ocultar vídeos de la galería") }
            Spacer(Modifier.height(6.dp))
        }
        if (done.isEmpty()) {
            EmptyState(Icons.Default.VideoLibrary, "Aún no hay vídeos", "Aquí aparecen los vídeos descargados y los que ocultes de la galería. Solo se ven desde VooDoo.")
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Sort.entries.forEach { s ->
                    FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
                }
            }
            Text(
                if (selecting) "Toca para marcar o desmarcar" else "Mantén pulsado un vídeo para seleccionar varios",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(done, key = { it.id }) { item ->
                    val isSel = item.id in validSelected
                    Card(
                        Modifier.combinedClickable(
                            onClick = {
                                if (selecting) selected = if (isSel) validSelected - item.id else validSelected + item.id
                                else platform.play(item)
                            },
                            onLongClick = { selected = validSelected + item.id },
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selecting) {
                                Checkbox(checked = isSel, onCheckedChange = { selected = if (isSel) validSelected - item.id else validSelected + item.id })
                            }
                            val info by produceState<VideoInfo?>(null, item.id, item.filePath) { value = platform.videoInfo(item) }
                            Thumb(info, loading = info == null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(2.dp))
                                Text("${item.label} · ${formatBytes(item.bytesDownloaded)}${info?.durationMs?.takeIf { it > 0 }?.let { " · " + formatDurationMs(it) } ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!selecting) {
                                IconButton(onClick = { selected = setOf(item.id); confirmDelete = true }) { Icon(Icons.Default.Delete, "Eliminar") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete && selecting) {
        val items = done.filter { it.id in validSelected }
        AlertDialog(
            onDismissRequest = { confirmDelete = false; if (items.size == 1) selected = emptySet() },
            title = { Text(if (items.size == 1) "Eliminar vídeo" else "Eliminar ${items.size} vídeos") },
            text = { Text(if (items.size == 1) "Se borrará «${items[0].title}» del dispositivo." else "Se borrarán ${items.size} vídeos (${formatBytes(items.sumOf { it.bytesDownloaded })}) del dispositivo.") },
            confirmButton = { TextButton(onClick = { items.forEach { platform.delete(it.id) }; selected = emptySet(); confirmDelete = false }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false; if (items.size == 1) selected = emptySet() }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Thumb(info: VideoInfo?, loading: Boolean) {
    Box(
        Modifier.size(width = 132.dp, height = 74.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        info?.thumbnail?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (info?.thumbnail == null) {
            Icon(
                if (loading) Icons.Default.HourglassEmpty else Icons.Default.PlayCircle, null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
            )
        }
        val dur = info?.durationMs ?: 0L
        if (dur > 0) {
            Text(
                formatDurationMs(dur),
                style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(androidx.compose.ui.graphics.Color(0xB3000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}
