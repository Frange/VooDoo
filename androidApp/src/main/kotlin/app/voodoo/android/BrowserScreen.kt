package app.voodoo.android

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.focus.onFocusChanged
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
fun BrowserScreen(state: BrowserState, platform: VooDooPlatform, onOpenDownloads: () -> Unit) {
    val detected by platform.detected.collectAsState()
    val downloads by platform.downloads.collectAsState()
    val settings by platform.settings.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    BackHandler(enabled = state.canGoBack || state.hasPage) { state.back() }

    LaunchedEffect(state) {
        state.events.collect { e ->
            val r = snackbar.showSnackbar(e.text, e.actionLabel, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) e.action?.invoke()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            UrlBar(state, settings.desktopMode, menu, { menu = it }, platform)
            if (state.picking) PickBanner(state)
            if (state.loading) LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().height(2.dp))
            else Spacer(Modifier.height(2.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.hasPage) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = {
                            (state.webView.parent as? ViewGroup)?.removeView(state.webView)
                            state.webView
                        },
                    )
                } else StartPage(state, platform)
            }
        }

        if (detected.isNotEmpty()) {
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            DetectedList(detected, downloads.map { it.url }.toSet()) { c ->
                platform.download(c)
                scope.launch {
                    val r = snackbar.showSnackbar("Añadido a descargas", "Ver")
                    if (r == SnackbarResult.ActionPerformed) onOpenDownloads()
                }
            }
        }
    }
}

@Composable
private fun UrlBar(state: BrowserState, desktop: Boolean, menu: Boolean, setMenu: (Boolean) -> Unit, platform: VooDooPlatform) {
    var text by remember(state.url) { mutableStateOf(state.url) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { state.back() }, enabled = state.canGoBack) { Icon(Icons.Default.ArrowBack, "Atrás") }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.weight(1f).height(44.dp),
        ) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (state.url.startsWith("https")) Icons.Default.Lock else Icons.Default.Search, null,
                    Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
                    keyboardActions = KeyboardActions(onGo = { focus.clearFocus(); state.go(text) }),
                    modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) Text("Buscar o escribir URL", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    },
                )
            }
        }
        if (state.hasPage) {
            IconButton(onClick = { state.reloadOrStop() }) { Icon(if (state.loading) Icons.Default.Close else Icons.Default.Refresh, "Recargar") }
        }
        Box {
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
private fun PickBanner(state: BrowserState) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.pendingSelector == null) "Toca el bloque que quieres ocultar" else "Seleccionado: ${state.pendingDesc}",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2,
            )
            if (state.pendingSelector != null) TextButton(onClick = { state.confirmPick() }) { Text("Ocultar siempre") }
            TextButton(onClick = { state.cancelPicking() }) { Text("Cancelar") }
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
    }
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
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(c.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull(
                                    if (c.kind == MediaKind.HLS) "HLS" else "MP4",
                                    c.sizeBytes.takeIf { it > 0 }?.let { formatBytes(it) },
                                    c.durationSec.takeIf { it > 0 }?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())} min" },
                                    c.bandwidth.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (c.url in alreadyQueued) Icon(Icons.Default.CheckCircle, "En descargas", tint = VooMint, modifier = Modifier.padding(12.dp))
                        else IconButton(onClick = { onDownload(c) }) { Icon(Icons.Default.Download, "Descargar") }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
