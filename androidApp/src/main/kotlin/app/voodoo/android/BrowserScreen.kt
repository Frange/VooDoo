package app.voodoo.android

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.voodoo.VooDooPlatform
import app.voodoo.model.MediaKind
import app.voodoo.model.VideoCandidate
import app.voodoo.ui.VooMint
import app.voodoo.ui.formatBytes
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(manager: BrowserManager, platform: VooDooPlatform, onOpenDownloads: () -> Unit) {
    val state = manager.current
    val detected by state.sniffer.found.collectAsState()
    val downloads by platform.downloads.collectAsState()
    val settings by platform.settings.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf<String?>(null) }
    var showDiag by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current

    BackHandler(enabled = manager.switcherOpen || state.canGoBack || state.hasPage) {
        if (manager.switcherOpen) manager.switcherOpen = false else state.back()
    }
    BackHandler(enabled = query != null) { focus.clearFocus() }

    LaunchedEffect(manager) {
        manager.events.collect { e ->
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(e.text, e.actionLabel, duration = if (e.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) e.action?.invoke()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (manager.switcherOpen) TabSwitcher(manager) else Column(Modifier.fillMaxSize()) {
            UrlBar(manager, state, settings.desktopMode, menu, { menu = it }, platform, settings.blockPopups,
                settings.popupAllowedSites.any { d -> (android.net.Uri.parse(state.url).host ?: "").removePrefix("www.").let { it == d || it.endsWith(".$d") } },
                settings.unprotectedSites.any { d -> (android.net.Uri.parse(state.url).host ?: "").removePrefix("www.").let { it == d || it.endsWith(".$d") } }, { showDiag = true }) { query = it }
            if (state.picking) PickBanner(state)
            if (state.loading) LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().height(2.dp))
            else Spacer(Modifier.height(2.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val q = query
                if (state.hasPage) {
                    key(state.id) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = {
                                (state.webView.parent as? ViewGroup)?.removeView(state.webView)
                                state.webView
                            },
                        )
                    }
                } else StartPage(state, platform)
                if (q != null) Suggestions(q, state.url, onDismiss = { focus.clearFocus() }) { target -> focus.clearFocus(); state.go(target) }
            }
        }

        if (detected.isNotEmpty() && !manager.switcherOpen) {
            FloatingActionButton(
                onClick = { sheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) {
                BadgedBox(badge = { Badge(containerColor = VooMint) { Text("${detected.size}") } }) {
                    Icon(Icons.Default.Download, "Vídeos detectados")
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomStart).padding(end = 88.dp)) // deja libre el botón flotante de descarga
    }

    state.linkMenu?.let { link ->
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        // Menú contextual compacto, como el de Chrome o Brave al mantener pulsado un enlace.
        ModalBottomSheet(onDismissRequest = { state.linkMenu = null }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text(android.net.Uri.parse(link).host ?: link, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                LinkAction(Icons.Default.OpenInNew, "Abrir en pestaña nueva") { state.linkMenu = null; manager.newTab(link) }
                LinkAction(Icons.Default.Tab, "Abrir en pestaña nueva en segundo plano") {
                    state.linkMenu = null
                    manager.newTab(link, select = false)
                    scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar("Abierto en una pestaña nueva", duration = SnackbarDuration.Short) }
                }
                LinkAction(Icons.Default.ContentCopy, "Copiar dirección del enlace") {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(link)); state.linkMenu = null
                }
            }
        }
    }

    if (showDiag) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        ModalBottomSheet(onDismissRequest = { showDiag = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Diagnóstico", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(state.url + "\n" + state.diagnostics.joinToString("\n")))
                    }) { Text("Copiar todo") }
                }
                Text(state.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                OutlinedButton(onClick = { state.analyzeLayers() }) { Text("Analizar capas de la página") }
                Spacer(Modifier.height(8.dp))
                if (state.diagnostics.isEmpty()) Text("Sin errores registrados en esta página.", style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(state.diagnostics.size) { i ->
                        Text(state.diagnostics[i], style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            DetectedList(detected, downloads.map { it.url }.toSet()) { c ->
                platform.download(c)
                sheet = false // se minimiza y la descarga empieza directamente
                // Aviso breve y sin botón: con botón, el cartel se quedaba fijo y tapaba el botón flotante de descarga.
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar("Descargando ${c.label}…", duration = SnackbarDuration.Short)
                }
            }
        }
    }
}

@Composable
private fun UrlBar(
    manager: BrowserManager, state: BrowserState, desktop: Boolean, menu: Boolean, setMenu: (Boolean) -> Unit,
    platform: VooDooPlatform, blockPopups: Boolean, sitePopups: Boolean, paused: Boolean,
    onDiagnostics: () -> Unit, onQuery: (String?) -> Unit,
) {
    var tfv by remember(state.url) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(state.url)) }
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    // El campo solo puede coger el foco si el usuario lo toca. Si no, el sistema se lo devolvía solo (al cargar una
    // página, al cerrar un panel de la web…) y el panel de sugerencias tapaba la web: "pantalla ennegrecida y bloqueada".
    var allowFocus by remember { mutableStateOf(false) }
    val requester = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(allowFocus) { if (allowFocus) runCatching { requester.requestFocus() } }
    // La X solo aparece cuando el campo ya se ha ampliado del todo.
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(editing) {
        if (editing) { kotlinx.coroutines.delay(220); expanded = true } else expanded = false
    }
    val barHeight by androidx.compose.animation.core.animateDpAsState(if (editing) 44.dp else 38.dp, androidx.compose.animation.core.tween(180), label = "urlH")
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!editing) IconButton(onClick = { state.back() }, enabled = state.canGoBack) { Icon(Icons.Default.ArrowBack, "Atrás") }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.weight(1f).height(barHeight).padding(horizontal = if (editing) 4.dp else 0.dp),
        ) {
          Box {
            Row(Modifier.padding(horizontal = 12.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (state.url.startsWith("https")) Icons.Default.Lock else Icons.Default.Search, null,
                    Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = tfv,
                    onValueChange = { tfv = it; onQuery(it.text) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
                    keyboardActions = KeyboardActions(onGo = { allowFocus = false; focus.clearFocus(); state.go(tfv.text) }),
                    modifier = Modifier.weight(1f).focusRequester(requester).focusProperties { canFocus = allowFocus }.onFocusChanged {
                        editing = it.isFocused
                        if (!it.isFocused) allowFocus = false
                        if (it.isFocused) {
                            tfv = tfv.copy(selection = androidx.compose.ui.text.TextRange(0, tfv.text.length))
                            onQuery(tfv.text)
                        } else onQuery(null)
                    },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (tfv.text.isEmpty()) Text("Buscar o escribir URL", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    },
                )
                if (editing && expanded && tfv.text.isNotEmpty()) {
                    IconButton(onClick = { tfv = androidx.compose.ui.text.input.TextFieldValue(""); onQuery("") }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Borrar dirección", Modifier.size(18.dp))
                    }
                }
            }
            // Mientras no se edita, una capa recoge el toque y es la única vía para dar el foco al campo.
            if (!editing) Box(Modifier.matchParentSize().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            ) { allowFocus = true })
          }
        }
        if (!editing && state.hasPage) {
            IconButton(onClick = { state.startPicking() }) { Icon(Icons.Default.HideSource, "Ocultar elemento") }
        }
        if (!editing && state.hasPage) {
            IconButton(onClick = { state.reloadOrStop() }) { Icon(if (state.loading) Icons.Default.Close else Icons.Default.Refresh, "Recargar") }
        }
        if (!editing) IconButton(onClick = { manager.switcherOpen = true }) {
            Box(
                Modifier.size(24.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("${manager.tabs.size}", style = MaterialTheme.typography.labelMedium) }
        }
        if (!editing) Box {
            IconButton(onClick = { setMenu(true) }) {
                BadgedBox(badge = { if (state.blockedCount > 0) Badge { Text("${state.blockedCount}") } }) { Icon(Icons.Default.Shield, "Protección") }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { setMenu(false) }) {
                DropdownMenuItem(text = { Text("${state.blockedCount} bloqueados en esta página") }, onClick = {}, enabled = false)
                DropdownMenuItem(
                    text = { Text(if (desktop) "Modo móvil" else "Modo escritorio") },
                    leadingIcon = { Icon(if (desktop) Icons.Default.PhoneAndroid else Icons.Default.Computer, null) },
                    onClick = { setMenu(false); platform.updateSettings { it.copy(desktopMode = !desktop) } },
                )
                DropdownMenuItem(
                    text = { Text("Nueva pestaña") },
                    leadingIcon = { Icon(Icons.Default.Add, null) },
                    onClick = { setMenu(false); manager.newTab() },
                )
                if (blockPopups) {
                    DropdownMenuItem(
                        text = { Text(if (state.popupArmed) "Ventana permitida: pulsa el botón de la web" else "Permitir ventana emergente (1 vez)") },
                        leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                        enabled = !state.popupArmed,
                        onClick = { setMenu(false); state.allowPopupOnce() },
                    )
                }
                if (state.hasPage) {
                    DropdownMenuItem(
                        text = { Text("Diagnóstico de la página (${state.diagnostics.size})") },
                        leadingIcon = { Icon(Icons.Default.BugReport, null) },
                        onClick = { setMenu(false); onDiagnostics() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (paused) "Reactivar protección en este sitio" else "Pausar protección en este sitio") },
                        leadingIcon = { Icon(if (paused) Icons.Default.Shield else Icons.Default.RemoveModerator, null) },
                        onClick = { setMenu(false); state.toggleSiteProtection() },
                    )
                }
                if (blockPopups && state.hasPage) {
                    DropdownMenuItem(
                        text = { Text(if (sitePopups) "Bloquear ventanas en este sitio" else "Permitir ventanas en este sitio") },
                        leadingIcon = { Icon(Icons.Default.Window, null) },
                        onClick = { setMenu(false); state.toggleSitePopups() },
                    )
                }
                if (state.hasPage && state.url.startsWith("http")) {
                    val favs by Graph.favorites.items.collectAsState()
                    val isFav = favs.any { it.url.trimEnd('/') == state.url.substringBefore('#').trimEnd('/') }
                    DropdownMenuItem(
                        text = { Text(if (isFav) "Quitar de favoritos" else "Añadir a favoritos") },
                        leadingIcon = { Icon(if (isFav) Icons.Default.Star else Icons.Default.StarBorder, null) },
                        onClick = {
                            setMenu(false)
                            val added = Graph.favorites.toggle(state.url, state.title)
                            manager.events.tryEmit(BrowserEvent(if (added) "Añadido a favoritos" else "Quitado de favoritos"))
                        },
                    )
                }
                if (state.hasPage) {
                    DropdownMenuItem(
                        text = { Text("Ocultar un elemento de esta web") },
                        leadingIcon = { Icon(Icons.Default.HideSource, null) },
                        onClick = { setMenu(false); state.startPicking() },
                    )
                    DropdownMenuItem(
                        text = { Text("Bloquear este sitio") },
                        leadingIcon = { Icon(Icons.Default.Block, null) },
                        onClick = { setMenu(false); state.blockCurrentSite() },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Inicio") },
                    leadingIcon = { Icon(Icons.Default.Home, null) },
                    onClick = { setMenu(false); state.goHome() },
                )
                DropdownMenuItem(
                    text = { Text("Borrar datos de navegación") },
                    leadingIcon = { Icon(Icons.Default.DeleteSweep, null) },
                    onClick = { setMenu(false); platform.clearBrowsingData() },
                )
            }
        }
    }
}

@Composable
private fun Suggestions(query: String, currentUrl: String, onDismiss: () -> Unit = {}, onPick: (String) -> Unit) {
    val history = Graph.history
    val all by history.entries.collectAsState()
    val typing = query.isNotBlank() && query != currentUrl
    val list = remember(query, all) { if (typing) history.suggest(query, 8) else history.recent(8) }
    val favs by Graph.favorites.items.collectAsState()
    val q = query.trim().lowercase()
    val favMatches = remember(query, favs) {
        if (!typing) favs else favs.filter { it.url.lowercase().contains(q) || it.title.lowercase().contains(q) }
    }
    // Tocar fuera de las sugerencias las cierra; y los toques no "atraviesan" el panel hasta la web de debajo.
    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) }
    ) {
        if (typing) item("go") {
            Row(Modifier.fillMaxWidth().clickable { onPick(query) }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(16.dp))
                Text("Buscar o ir a «$query»", maxLines = 1, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (list.isEmpty()) item("empty") {
            Text(
                if (typing) "Sin coincidencias en el historial" else "Aún no hay historial",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(20.dp),
            )
        } else {
            if (favMatches.isNotEmpty()) {
                item("fh") { Text("Favoritos", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)) }
                items(favMatches.take(6), key = { "f" + it.url }) { f ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(f.url) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(f.title.ifBlank { f.url }, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                            Text(f.url.removePrefix("https://").removePrefix("http://"), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (favMatches.isNotEmpty()) {
                item("fh") { Text("Favoritos", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)) }
                items(favMatches.take(6), key = { "f" + it.url }) { f ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(f.url) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(f.title.ifBlank { f.url }, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                            Text(f.url.removePrefix("https://").removePrefix("http://"), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!typing) item("h") { Text("Recientes", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)) }
            items(list.size, key = { list[it].url }) { i ->
                val e = list[i]
                Row(Modifier.fillMaxWidth().clickable { onPick(e.url) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(e.title.ifBlank { android.net.Uri.parse(e.url).host ?: e.url }, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                        Text(e.url, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkAction(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun TabSwitcher(manager: BrowserManager) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pestañas · ${manager.tabs.size}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = { manager.newTab() }) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nueva")
            }
            TextButton(onClick = { manager.switcherOpen = false }) { Text("Listo") }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(manager.tabs, key = { _, t -> t.id }) { i, t ->
                val current = i == manager.currentIndex
                Card(
                    onClick = { manager.select(i) },
                    border = if (current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp, end = 4.dp).heightIn(min = 96.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (t.hasPage) (android.net.Uri.parse(t.url).host ?: "") else "Nueva pestaña",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { manager.close(i) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Cerrar pestaña", Modifier.size(18.dp)) }
                        }
                        Text(
                            if (t.hasPage) t.title.ifBlank { t.url } else "Página de inicio",
                            style = MaterialTheme.typography.bodyMedium, maxLines = 4,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickBanner(state: BrowserState) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                when {
                    state.previewing -> "Así quedaría la página. ¿Guardar?"
                    state.pickCount == 0 -> "Toca los bloques que quieras ocultar (vuelve a tocar para quitar)"
                    else -> "${state.pickCount} seleccionado${if (state.pickCount == 1) "" else "s"}. «Toda la web» lo oculta en cualquier página del sitio; «Subir» amplía al contenedor padre"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (state.pickCount > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    FilterChip(selected = !state.pickSite, onClick = { state.setPickScope(false) }, label = { Text("Solo este") })
                    FilterChip(selected = state.pickSite, onClick = { state.setPickScope(true) }, label = { Text("Toda la web") })
                    Text("→ ${state.pickMatches} aquí", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.pickCount > 0 && !state.previewing) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { state.pickParent() }) { Icon(Icons.Default.ArrowUpward, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Subir (padre)") }
                    OutlinedButton(onClick = { state.pickChild() }) { Icon(Icons.Default.ArrowDownward, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Bajar") }
                }
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { state.cancelPicking() }) { Text("Cancelar") }
                TextButton(onClick = { state.togglePreview() }, enabled = state.pickCount > 0) { Text(if (state.previewing) "Seguir editando" else "Vista previa") }
                Button(onClick = { state.confirmPick() }, enabled = state.pickCount > 0 && state.previewing) { Text("Guardar") }
            }
        }
    }
}

@Composable
private fun StartPage(state: BrowserState, platform: VooDooPlatform) {
    val size by platform.blocklistSize.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.PlayCircle, null, Modifier.size(88.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("VooDoo", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Escribe una dirección o busca arriba.\nSin anuncios, sin pop-ups, sin abrir otras apps.\nCuando haya un vídeo, aparecerá el botón de descarga.",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(16.dp))
        AssistChip(onClick = {}, label = { Text("$size dominios bloqueados") }, leadingIcon = { Icon(Icons.Default.Shield, null, Modifier.size(18.dp)) })
        val favs by Graph.favorites.items.collectAsState()
        if (favs.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text("Favoritos", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                favs.forEach { f ->
                    InputChip(
                        selected = false,
                        onClick = { state.go(f.url) },
                        label = { Text(f.title.ifBlank { f.url }.take(22), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Star, null, Modifier.size(16.dp)) },
                        trailingIcon = {
                            Icon(Icons.Default.Close, "Quitar", Modifier.size(16.dp).clickable { Graph.favorites.remove(f.url) })
                        },
                    )
                }
            }
        }
    }
}

private fun formatDuration(sec: Double): String {
    val t = sec.toLong()
    val h = t / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, (t % 3600) / 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}

@Composable
private fun DetectedList(items: List<VideoCandidate>, alreadyQueued: Set<String>, onDownload: (VideoCandidate) -> Unit) {
    val groups = items.groupBy { it.group }
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text("Vídeos detectados", style = MaterialTheme.typography.titleLarge); Spacer(Modifier.height(4.dp)) }
        groups.values.forEach { g ->
            item(key = "h-" + g.first().group) {
                Text(g.first().title, style = MaterialTheme.typography.titleSmall, maxLines = 2, color = MaterialTheme.colorScheme.primary)
            }
            g.forEach { c ->
                item(key = c.id) {
                    val queued = c.url in alreadyQueued
                    Surface(
                        onClick = { if (!queued) onDownload(c) },
                        enabled = !queued,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.label, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    listOfNotNull(
                                        if (c.kind == MediaKind.HLS) "HLS" else "MP4",
                                        c.sizeBytes.takeIf { it > 0 }?.let { (if (c.sizeIsEstimate) "~" else "") + formatBytes(it) },
                                        c.durationSec.takeIf { it > 0 }?.let { formatDuration(it) },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (queued) Icon(Icons.Default.CheckCircle, "En descargas", tint = VooMint, modifier = Modifier.padding(12.dp))
                            else Icon(Icons.Default.Download, "Descargar", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(12.dp))
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
