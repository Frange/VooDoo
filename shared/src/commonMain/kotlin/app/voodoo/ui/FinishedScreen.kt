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
import androidx.compose.foundation.verticalScroll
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
import app.voodoo.model.VideoGroup
import app.voodoo.model.VideoInfo

private enum class Sort(val label: String) {
    RECENT("Recientes"), BIGGEST("Mayor tamaño"), SMALLEST("Menor tamaño"), NAME("Nombre")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FinishedScreen(platform: VooDooPlatform) {
    val all by platform.downloads.collectAsState()
    val groups by platform.groups.collectAsState()
    var sort by rememberSaveable { mutableStateOf(Sort.RECENT) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var openGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveDialog by remember { mutableStateOf(false) }
    var newGroupFor by remember { mutableStateOf<Set<String>?>(null) } // null = no se muestra; vacío = solo crear
    var groupMenu by remember { mutableStateOf<VideoGroup?>(null) }
    var renaming by remember { mutableStateOf<VideoGroup?>(null) }
    var deletingGroup by remember { mutableStateOf<VideoGroup?>(null) }
    if (picker) { GalleryPicker(platform) { picker = false }; return }

    val completed = all.filter { it.status == DownloadStatus.COMPLETED }
    val groupIds = groups.map { it.id }.toSet()
    // Un vídeo cuyo grupo ya no existe cuenta como "sin grupo".
    val openGroup = groups.firstOrNull { it.id == openGroupId }
    if (openGroupId != null && openGroup == null) openGroupId = null
    val inView = completed.filter { if (openGroup != null) it.groupId == openGroup.id else (it.groupId == null || it.groupId !in groupIds) }
    val done = inView.let { l ->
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
    val shownGroups = if (openGroup == null) groups.sortedBy { it.name.lowercase() } else emptyList()

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, "Salir de la selección") }
                Text(
                    "${validSelected.size} seleccionados · ${formatBytes(done.filter { it.id in validSelected }.sumOf { it.bytesDownloaded })}",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { selected = done.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, "Seleccionar todo") }
                IconButton(onClick = { moveDialog = true }) { Icon(Icons.Default.DriveFileMove, "Mover a un grupo") }
                IconButton(onClick = {
                    platform.exportToFolder(done.filter { it.id in validSelected })
                    selected = emptySet()
                }) { Icon(Icons.Default.Save, "Mover a mi carpeta permanente") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Eliminar seleccionados") }
            }
        } else if (openGroup != null) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { openGroupId = null; selected = emptySet() }) { Icon(Icons.Default.ArrowBack, "Volver") }
                Text(openGroup.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${done.size} · ${formatBytes(done.sumOf { it.bytesDownloaded })}",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { groupMenu = openGroup }) { Icon(Icons.Default.MoreVert, "Opciones del grupo") }
            }
        } else {
            ScreenTitle("Reproductor", if (completed.isEmpty()) null else "${completed.size} · ${formatBytes(completed.sumOf { it.bytesDownloaded })}")
        }

        if (!selecting && openGroup == null) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { picker = true }) { Text("Ocultar de la galería") }
                OutlinedButton(onClick = { newGroupFor = emptySet() }) {
                    Icon(Icons.Default.CreateNewFolder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nuevo grupo")
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if (done.isEmpty() && shownGroups.isEmpty()) {
            EmptyState(
                Icons.Default.VideoLibrary,
                if (openGroup != null) "Grupo vacío" else "Aún no hay vídeos",
                if (openGroup != null) "Mantén pulsado un vídeo en la lista general, márcalo y pulsa «Mover a un grupo»."
                else "Aquí aparecen los vídeos descargados y los que ocultes de la galería. Solo se ven desde VooDoo.",
            )
        } else {
            if (done.isNotEmpty()) {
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
            }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shownGroups, key = { "g-" + it.id }) { g ->
                    val inside = completed.filter { it.groupId == g.id }
                    Card(
                        Modifier.combinedClickable(onClick = { if (!selecting) openGroupId = g.id }, onLongClick = { groupMenu = g }),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            GroupIcon(platform, inside.sortedByDescending { it.createdAt }.take(4))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    if (inside.isEmpty()) "Vacío" else "${inside.size} vídeo${if (inside.size == 1) "" else "s"} · ${formatBytes(inside.sumOf { it.bytesDownloaded })}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { groupMenu = g }) { Icon(Icons.Default.MoreVert, "Opciones del grupo") }
                        }
                    }
                }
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

    // ---- eliminar vídeos ----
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

    // ---- mover a un grupo ----
    if (moveDialog && selecting) {
        val ids = validSelected
        AlertDialog(
            onDismissRequest = { moveDialog = false },
            title = { Text("Mover ${ids.size} vídeo${if (ids.size == 1) "" else "s"} a…") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (openGroup != null) {
                        TextButton(onClick = { platform.moveToGroup(ids, null); selected = emptySet(); moveDialog = false }) { Text("Lista general (sin grupo)") }
                    }
                    groups.filter { it.id != openGroup?.id }.sortedBy { it.name.lowercase() }.forEach { g ->
                        TextButton(onClick = { platform.moveToGroup(ids, g.id); selected = emptySet(); moveDialog = false }) {
                            Icon(Icons.Default.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(onClick = { newGroupFor = ids; moveDialog = false }) {
                        Icon(Icons.Default.CreateNewFolder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Grupo nuevo…")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moveDialog = false }) { Text("Cancelar") } },
        )
    }

    // ---- crear grupo (y, si venía de "mover", meter ahí los vídeos) ----
    newGroupFor?.let { ids ->
        NameDialog(
            title = "Nuevo grupo", initial = "", confirm = "Crear",
            onDismiss = { newGroupFor = null },
            onOk = { name ->
                val id = platform.createGroup(name)
                if (ids.isNotEmpty()) { platform.moveToGroup(ids, id); selected = emptySet() }
                newGroupFor = null
            },
        )
    }

    // ---- opciones de un grupo ----
    groupMenu?.let { g ->
        AlertDialog(
            onDismissRequest = { groupMenu = null },
            title = { Text(g.name) },
            text = {
                Column {
                    TextButton(onClick = { renaming = g; groupMenu = null }) { Icon(Icons.Default.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Cambiar nombre") }
                    TextButton(onClick = { deletingGroup = g; groupMenu = null }) { Icon(Icons.Default.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Eliminar grupo…") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { groupMenu = null }) { Text("Cerrar") } },
        )
    }
    renaming?.let { g ->
        NameDialog("Cambiar nombre", g.name, "Guardar", { renaming = null }) { name -> platform.renameGroup(g.id, name); renaming = null }
    }
    deletingGroup?.let { g ->
        val inside = completed.filter { it.groupId == g.id }
        AlertDialog(
            onDismissRequest = { deletingGroup = null },
            title = { Text("Eliminar «${g.name}»") },
            text = {
                Text(
                    if (inside.isEmpty()) "El grupo está vacío."
                    else "Contiene ${inside.size} vídeo${if (inside.size == 1) "" else "s"} (${formatBytes(inside.sumOf { it.bytesDownloaded })}). " +
                        "Puedes borrar también los vídeos del dispositivo, o solo el grupo y dejarlos en la lista general.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    platform.deleteGroup(g.id, deleteVideos = true); if (openGroupId == g.id) openGroupId = null; deletingGroup = null
                }) { Text(if (inside.isEmpty()) "Eliminar" else "Borrar grupo y vídeos") }
            },
            dismissButton = {
                Row {
                    if (inside.isNotEmpty()) TextButton(onClick = {
                        platform.deleteGroup(g.id, deleteVideos = false); if (openGroupId == g.id) openGroupId = null; deletingGroup = null
                    }) { Text("Solo el grupo") }
                    TextButton(onClick = { deletingGroup = null }) { Text("Cancelar") }
                }
            },
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it.take(40) }, singleLine = true, label = { Text("Nombre") }) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Icono de un grupo: mosaico de hasta 4 miniaturas de los vídeos de dentro. */
@Composable
private fun GroupIcon(platform: VooDooPlatform, firstFour: List<DownloadItem>) {
    Box(
        Modifier.size(width = 132.dp, height = 74.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (firstFour.isEmpty()) {
            Icon(Icons.Default.Folder, null, Modifier.align(Alignment.Center).size(36.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
        } else {
            Column(Modifier.fillMaxSize().padding(1.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (row in 0 until 2) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (col in 0 until 2) {
                            val item = firstFour.getOrNull(row * 2 + col)
                            Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                                if (item != null) {
                                    val info by produceState<VideoInfo?>(null, item.id, item.filePath) { value = platform.videoInfo(item) }
                                    info?.thumbnail?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                }
                            }
                        }
                    }
                }
            }
        }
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
