package app.voodoo.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.voodoo.VooDooPlatform
import app.voodoo.model.GalleryVideo
import app.voodoo.model.ImportState

/** Elegir vídeos de la galería para moverlos a la carpeta oculta de VooDoo. */
@Composable
fun GalleryPicker(platform: VooDooPlatform, onClose: () -> Unit) {
    var access by remember { mutableStateOf(platform.hasGalleryAccess()) }
    var videos by remember { mutableStateOf<List<GalleryVideo>?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val import by platform.importState.collectAsState()

    LaunchedEffect(access, reload) { if (access) videos = platform.galleryVideos() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cerrar") }
            Text(
                if (selected.isEmpty()) "Vídeos de la galería"
                else "${selected.size} · ${formatBytes(videos.orEmpty().filter { it.id in selected }.sumOf { it.sizeBytes })}",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
            )
            if (!videos.isNullOrEmpty()) {
                IconButton(onClick = { selected = if (selected.size == videos!!.size) emptySet() else videos!!.map { it.id }.toSet() }) {
                    Icon(Icons.Default.SelectAll, "Seleccionar todo")
                }
            }
            Button(onClick = { confirm = true }, enabled = selected.isNotEmpty()) { Text("Ocultar") }
        }

        val list = videos
        when {
            !access -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("VooDoo necesita permiso para ver los vídeos de tu galería.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { platform.requestGalleryAccess { access = it } }) { Text("Dar permiso") }
            }
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> EmptyState(Icons.Default.VideoLibrary, "No hay vídeos en la galería", "Si elegiste acceso parcial, concede acceso a todos los vídeos en los ajustes del sistema.")
            else -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { v ->
                    val isSel = v.id in selected
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { selected = if (isSel) selected - v.id else selected + v.id }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = isSel, onCheckedChange = { selected = if (isSel) selected - v.id else selected + v.id })
                        val bmp by produceState<ImageBitmap?>(null, v.id) { value = platform.galleryThumbnail(v) }
                        Box(Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(v.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(v.bucket, formatBytes(v.sizeBytes), if (v.durationMs > 0) formatDurationMs(v.durationMs) else "").filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirm) {
        val chosen = videos.orEmpty().filter { it.id in selected }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Ocultar ${chosen.size} vídeo${if (chosen.size == 1) "" else "s"}") },
            text = { Text("Se copiarán a la carpeta oculta de VooDoo (${formatBytes(chosen.sumOf { it.sizeBytes })}) y después Android te pedirá confirmar que se borren de la galería. Si desinstalas VooDoo, se pierden.") },
            confirmButton = { TextButton(onClick = { confirm = false; platform.importFromGallery(chosen) }) { Text("Ocultar") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        )
    }

    when (val st = import) {
        is ImportState.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Moviendo vídeos…") },
            text = {
                Column {
                    Text("${st.done + 1} de ${st.total}: ${st.current}", maxLines = 2, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { st.done.toFloat() / st.total }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
        )
        is ImportState.Finished -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Hecho") },
            text = {
                Text(
                    "${st.copied} vídeo${if (st.copied == 1) "" else "s"} en VooDoo." +
                        (if (st.failed > 0) " ${st.failed} no se pudieron copiar y siguen en la galería." else "") +
                        (if (st.copied > 0 && !st.removed) " No se borraron de la galería (no lo autorizaste): siguen ahí además de la copia en VooDoo." else "")
                )
            },
            confirmButton = { TextButton(onClick = { platform.resetImport(); selected = emptySet(); reload++; if (st.removed) onClose() }) { Text("Aceptar") } },
        )
        ImportState.Idle -> {}
    }
}
