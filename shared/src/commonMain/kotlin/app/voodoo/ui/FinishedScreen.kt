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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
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

/** Qué vídeos se ven según su puntuación. */
private enum class RateFilter(val label: String) {
    ALL("Todos"), FAV("Favoritos"), S5("5"), S4("4"), S3("3"), S2("2"), S1("1");

    fun matches(rating: Int) = when (this) {
        ALL -> true
        FAV -> rating > 0
        S5 -> rating == 5
        S4 -> rating == 4
        S3 -> rating == 3
        S2 -> rating == 2
        S1 -> rating == 1
    }
}

private sealed interface Entry {
    data class G(val group: VideoGroup, val inside: List<DownloadItem>) : Entry
    data class V(val item: DownloadItem) : Entry
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FinishedScreen(platform: VooDooPlatform) {
    val all by platform.downloads.collectAsState()
    val groups by platform.groups.collectAsState()
    val settings by platform.settings.collectAsState()
    val columns = settings.gridColumns.coerceIn(1, 4)
    var sort by rememberSaveable { mutableStateOf(Sort.RECENT) }
    var filter by rememberSaveable { mutableStateOf(RateFilter.ALL) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var openGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveDialog by remember { mutableStateOf(false) }
    var newGroupFor by remember { mutableStateOf<Set<String>?>(null) } // null = no se muestra; vacío = solo crear
    var groupMenu by remember { mutableStateOf<VideoGroup?>(null) }
    var renaming by remember { mutableStateOf<VideoGroup?>(null) }
    var deletingGroup by remember { mutableStateOf<VideoGroup?>(null) }
    var rateFor by remember { mutableStateOf<Set<String>?>(null) } // vídeos a puntuar (popup de estrellas)
    var viewMenu by remember { mutableStateOf(false) }
    if (picker) { GalleryPicker(platform) { picker = false }; return }

    val completed = all.filter { it.status == DownloadStatus.COMPLETED }
    val groupIds = groups.map { it.id }.toSet()
    // Un vídeo cuyo grupo ya no existe cuenta como "sin grupo".
    val openGroup = groups.firstOrNull { it.id == openGroupId }
    if (openGroupId != null && openGroup == null) openGroupId = null
    val filtering = filter != RateFilter.ALL
    // Con un filtro de estrellas activo en la lista general se ven los de TODOS los grupos juntos.
    val inView = completed.filter {
        val place = when {
            openGroup != null -> it.groupId == openGroup.id
            filtering -> true
            else -> it.groupId == null || it.groupId !in groupIds
        }
        place && filter.matches(it.rating)
    }
    val base = inView.let { l ->
        when (sort) {
            Sort.RECENT -> l.sortedByDescending { it.createdAt }
            Sort.BIGGEST -> l.sortedByDescending { it.bytesDownloaded }
            Sort.SMALLEST -> l.sortedBy { it.bytesDownloaded }
            Sort.NAME -> l.sortedBy { it.title.lowercase() }
        }
    }
    // "Favoritos primero": más estrellas antes (el orden elegido se mantiene dentro de cada puntuación).
    val done = if (settings.favoritesFirst) base.sortedByDescending { it.rating } else base
    // Si se borra algo desde fuera, limpiar la selección.
    val validSelected = selected.filter { id -> done.any { it.id == id } }.toSet()
    val selecting = validSelected.isNotEmpty()
    val shownGroups = if (openGroup == null && !filtering) groups.sortedBy { it.name.lowercase() } else emptyList()
    val entries: List<Entry> = shownGroups.map { g -> Entry.G(g, completed.filter { it.groupId == g.id }) } + done.map { Entry.V(it) }

    fun toggleSel(item: DownloadItem) {
        selected = if (item.id in validSelected) validSelected - item.id else validSelected + item.id
    }
    val onVideoClick: (DownloadItem) -> Unit = { item -> if (selecting) toggleSel(item) else platform.play(item) }
    val onVideoLong: (DownloadItem) -> Unit = { item -> selected = validSelected + item.id }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, "Salir de la selección") }
                Text(
                    "${validSelected.size} · ${formatBytes(done.filter { it.id in validSelected }.sumOf { it.bytesDownloaded })}",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1,
                )
                IconButton(onClick = { selected = done.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, "Seleccionar todo") }
                IconButton(onClick = { rateFor = validSelected }) { Icon(Icons.Default.StarBorder, "Puntuar (favoritos)") }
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

        if (completed.isNotEmpty()) {
            // Orden + vista (lista o cuadrícula)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = settings.favoritesFirst,
                        onClick = { platform.updateSettings { it.copy(favoritesFirst = !it.favoritesFirst) } },
                        label = { Text("Favoritos primero") },
                        leadingIcon = { Icon(Icons.Default.Star, null, Modifier.size(16.dp)) },
                    )
                    Sort.entries.forEach { s ->
                        FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
                    }
                }
                Box {
                    IconButton(onClick = { viewMenu = true }) {
                        Icon(if (columns == 1) Icons.Default.ViewList else Icons.Default.GridView, "Cambiar la vista")
                    }
                    DropdownMenu(expanded = viewMenu, onDismissRequest = { viewMenu = false }) {
                        listOf(1 to "Listado", 2 to "Cuadrícula · 2 por fila", 3 to "Cuadrícula · 3 por fila", 4 to "Cuadrícula · 4 por fila").forEach { (n, label) ->
                            DropdownMenuItem(
                                text = { Text((if (n == columns) "● " else "") + label) },
                                onClick = { viewMenu = false; platform.updateSettings { it.copy(gridColumns = n) } },
                            )
                        }
                    }
                }
            }
            // Filtro por puntuación
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RateFilter.entries.forEach { f ->
                    val n = completed.count { f.matches(it.rating) }
                    if (f == RateFilter.ALL || f == RateFilter.FAV || n > 0 || filter == f) {
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f; selected = emptySet() },
                            label = {
                                when (f) {
                                    RateFilter.ALL, RateFilter.FAV -> Text("${f.label} · $n")
                                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(f.label); Icon(Icons.Default.Star, null, Modifier.size(14.dp)); Text(" · $n")
                                    }
                                }
                            },
                        )
                    }
                }
            }
            Text(
                if (selecting) "Toca para marcar o desmarcar" else "Mantén pulsado un vídeo para seleccionar varios",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        if (entries.isEmpty()) {
            EmptyState(
                if (filtering) Icons.Default.StarBorder else Icons.Default.VideoLibrary,
                when {
                    filtering -> "Ningún vídeo con esa puntuación"
                    openGroup != null -> "Grupo vacío"
                    else -> "Aún no hay vídeos"
                },
                when {
                    filtering -> "Puntúa un vídeo con la estrella (o márcalo y pulsa la estrella de arriba) para verlo aquí."
                    openGroup != null -> "Mantén pulsado un vídeo en la lista general, márcalo y pulsa «Mover a un grupo»."
                    else -> "Aquí aparecen los vídeos descargados y los que ocultes de la galería. Solo se ven desde VooDoo."
                },
            )
        } else if (columns == 1) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries, key = { if (it is Entry.G) "g-" + it.group.id else "v-" + (it as Entry.V).item.id }) { e ->
                    when (e) {
                        is Entry.G -> GroupRow(platform, e, onOpen = { if (!selecting) openGroupId = e.group.id }, onMenu = { groupMenu = e.group })
                        is Entry.V -> VideoRow(
                            platform, e.item, selecting, e.item.id in validSelected,
                            onClick = { onVideoClick(e.item) }, onLong = { onVideoLong(e.item) },
                            onRate = { rateFor = setOf(e.item.id) },
                            onDelete = { selected = setOf(e.item.id); confirmDelete = true },
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries, key = { if (it is Entry.G) "g-" + it.group.id else "v-" + (it as Entry.V).item.id }) { e ->
                    when (e) {
                        is Entry.G -> GroupCell(platform, e, columns, onOpen = { if (!selecting) openGroupId = e.group.id }, onMenu = { groupMenu = e.group })
                        is Entry.V -> VideoCell(
                            platform, e.item, columns, selecting, e.item.id in validSelected,
                            onClick = { onVideoClick(e.item) }, onLong = { onVideoLong(e.item) },
                            onRate = { rateFor = setOf(e.item.id) },
                        )
                    }
                }
            }
        }
    }

    // ---- puntuar (popup de estrellas) ----
    rateFor?.let { ids ->
        val current = completed.filter { it.id in ids }.map { it.rating }.distinct().singleOrNull() ?: 0
        AlertDialog(
            onDismissRequest = { rateFor = null },
            title = { Text(if (ids.size == 1) "Puntuación" else "Puntuación de ${ids.size} vídeos") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("Elige cuántas estrellas. Así se separan los favoritos.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row {
                        for (n in 1..5) {
                            IconButton(onClick = { platform.rate(ids, n); rateFor = null; selected = emptySet() }, modifier = Modifier.size(52.dp)) {
                                Icon(
                                    if (n <= current) Icons.Default.Star else Icons.Default.StarBorder, "$n estrellas",
                                    Modifier.size(38.dp), tint = Color(0xFFFFC107),
                                )
                            }
                        }
                    }
                    Text(if (current > 0) "Ahora: $current ${if (current == 1) "estrella" else "estrellas"}" else "Ahora: sin puntuar", style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                if (completed.any { it.id in ids && it.rating > 0 }) {
                    TextButton(onClick = { platform.rate(ids, 0); rateFor = null; selected = emptySet() }) { Text("Quitar de favoritos") }
                }
            },
            dismissButton = { TextButton(onClick = { rateFor = null }) { Text("Cancelar") } },
        )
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
                    if (openGroup != null || filtering) {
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

private val StarColor = Color(0xFFFFC107)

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

// ------------------------------------------------------------------ listado ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupRow(platform: VooDooPlatform, e: Entry.G, onOpen: () -> Unit, onMenu: () -> Unit) {
    Card(
        Modifier.combinedClickable(onClick = onOpen, onLongClick = onMenu),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            GroupIcon(platform, e.inside.sortedByDescending { it.createdAt }.take(4), Modifier.size(width = 132.dp, height = 74.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.group.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (e.inside.isEmpty()) "Vacío" else "${e.inside.size} vídeo${if (e.inside.size == 1) "" else "s"} · ${formatBytes(e.inside.sumOf { it.bytesDownloaded })}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onMenu) { Icon(Icons.Default.MoreVert, "Opciones del grupo") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoRow(
    platform: VooDooPlatform, item: DownloadItem, selecting: Boolean, isSel: Boolean,
    onClick: () -> Unit, onLong: () -> Unit, onRate: () -> Unit, onDelete: () -> Unit,
) {
    Card(
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = CardDefaults.cardColors(
            containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) Checkbox(checked = isSel, onCheckedChange = { onClick() })
            val info by produceState<VideoInfo?>(null, item.id, item.filePath) { value = platform.videoInfo(item) }
            Thumb(info, loading = info == null, Modifier.size(width = 132.dp, height = 74.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${item.label} · ${formatBytes(item.bytesDownloaded)}${info?.durationMs?.takeIf { it > 0 }?.let { " · " + formatDurationMs(it) } ?: ""}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!selecting) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onRate, modifier = Modifier.size(40.dp)) { StarIcon(item.rating) }
                    IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Delete, "Eliminar") }
                }
            }
        }
    }
}

/** Estrella de favorito: rellena y con el número si está puntuado; vacía si no. */
@Composable
private fun StarIcon(rating: Int) {
    if (rating > 0) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Star, "$rating estrellas", Modifier.size(28.dp), tint = StarColor)
            Text("$rating", style = MaterialTheme.typography.labelSmall, color = Color.Black)
        }
    } else Icon(Icons.Default.StarBorder, "Marcar como favorito")
}

// -------------------------------------------------------------- cuadrícula ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupCell(platform: VooDooPlatform, e: Entry.G, columns: Int, onOpen: () -> Unit, onMenu: () -> Unit) {
    Column(Modifier.combinedClickable(onClick = onOpen, onLongClick = onMenu)) {
        Box {
            GroupIcon(platform, e.inside.sortedByDescending { it.createdAt }.take(4), Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Icon(
                Icons.Default.Folder, null, Modifier.align(Alignment.TopStart).padding(4.dp).size(if (columns >= 3) 16.dp else 20.dp),
                tint = Color.White.copy(alpha = .9f),
            )
        }
        Text(e.group.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (columns <= 3) {
            Text(
                if (e.inside.isEmpty()) "Vacío" else "${e.inside.size} vídeo${if (e.inside.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoCell(
    platform: VooDooPlatform, item: DownloadItem, columns: Int, selecting: Boolean, isSel: Boolean,
    onClick: () -> Unit, onLong: () -> Unit, onRate: () -> Unit,
) {
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLong)) {
        val info by produceState<VideoInfo?>(null, item.id, item.filePath) { value = platform.videoInfo(item) }
        Box {
            Thumb(info, loading = info == null, Modifier.fillMaxWidth().aspectRatio(16f / 9f), compact = columns >= 3)
            if (isSel) {
                Box(Modifier.matchParentSize().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = .35f)))
            }
            if (selecting) {
                Icon(
                    if (isSel) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null,
                    Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp), tint = Color.White,
                )
            }
            if (!selecting) {
                if (columns <= 2) {
                    IconButton(onClick = onRate, modifier = Modifier.align(Alignment.TopEnd).size(36.dp)) {
                        if (item.rating > 0) StarIcon(item.rating)
                        else Icon(Icons.Default.StarBorder, "Marcar como favorito", tint = Color.White)
                    }
                } else if (item.rating > 0) {
                    Row(
                        Modifier.align(Alignment.TopEnd).padding(3.dp).background(Color(0xB3000000), RoundedCornerShape(8.dp)).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Star, null, Modifier.size(11.dp), tint = StarColor)
                        Text("${item.rating}", style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
        }
        Text(
            item.title, style = if (columns >= 3) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
            maxLines = if (columns >= 4) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
        )
        if (columns == 2) {
            Text(
                "${item.label} · ${formatBytes(item.bytesDownloaded)}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- miniaturas ----

@Composable
private fun Thumb(info: VideoInfo?, loading: Boolean, modifier: Modifier, compact: Boolean = false) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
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
                style = MaterialTheme.typography.labelSmall, color = Color.White,
                fontSize = if (compact) 9.sp else TextUnit.Unspecified,
                modifier = Modifier.align(Alignment.BottomEnd).padding(if (compact) 2.dp else 4.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** Icono de un grupo: mosaico de hasta 4 miniaturas de los vídeos de dentro. */
@Composable
private fun GroupIcon(platform: VooDooPlatform, firstFour: List<DownloadItem>, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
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
