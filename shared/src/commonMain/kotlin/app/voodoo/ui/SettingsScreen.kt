package app.voodoo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.voodoo.VooDooPlatform
import app.voodoo.model.SearchEngine
import app.voodoo.model.UpdateState

@Composable
fun SettingsScreen(platform: VooDooPlatform) {
    val s by platform.settings.collectAsState()
    val update by platform.updateState.collectAsState()
    val blocklist by platform.blocklistSize.collectAsState()
    val historyCount by platform.historySize.collectAsState()
    var token by remember { mutableStateOf("") }
    var tokenSaved by remember { mutableStateOf(platform.hasUpdateToken) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var clearDialog by remember { mutableStateOf(false) }
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    var openHosts by remember { mutableStateOf(setOf<String>()) }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Ajustes")
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp, containerColor = MaterialTheme.colorScheme.background) {
            listOf("Seguridad", "Navegación", "Sitios", "Vídeo", "Actualizaciones").forEachIndexed { i, name ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(name, maxLines = 1) })
            }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (tab == 0) {
                item { Section("Seguridad") }
                item {
                    Label("Pedir autenticación tras estar en segundo plano")
                    Chips(
                        options = listOf(0 to "Siempre", 30 to "30 s", 60 to "1 min", 300 to "5 min"),
                        selected = s.lockTimeoutSec,
                    ) { v -> platform.updateSettings { it.copy(lockTimeoutSec = v) } }
                }
                item {
                    SwitchRow("Proteger pantalla", "Oculta la app en recientes y bloquea capturas", s.secureScreen) { v -> platform.updateSettings { it.copy(secureScreen = v) } }
                }

            }
            if (tab == 1) {
                item { Section("Navegación") }
                item {
                    Label("Buscador")
                    Chips(SearchEngine.entries.map { it to it.label }, s.searchEngine) { v -> platform.updateSettings { it.copy(searchEngine = v) } }
                }
                item { SwitchRow("Recordar pestañas", "Al abrir la app vuelven las pestañas que tenías abiertas", s.restoreTabs) { v -> platform.updateSettings { it.copy(restoreTabs = v) } } }
                item { SwitchRow("Bloquear anuncios y rastreadores", "$blocklist dominios en la lista", s.blockAds) { v -> platform.updateSettings { it.copy(blockAds = v) } } }
                item { SwitchRow("Bloquear ventanas emergentes", "Pop-ups, pop-unders y diálogos JS molestos", s.blockPopups) { v -> platform.updateSettings { it.copy(blockPopups = v) } } }
                item { SwitchRow("Bloquear redirecciones automáticas", "Saltos a otro sitio sin que toques nada", s.blockRedirects) { v -> platform.updateSettings { it.copy(blockRedirects = v) } } }
                item { SwitchRow("Cookies de terceros", "Desactivadas = más privacidad", s.allowThirdPartyCookies) { v -> platform.updateSettings { it.copy(allowThirdPartyCookies = v) } } }
                item { SwitchRow("Modo escritorio", "Pide la versión de PC de las webs", s.desktopMode) { v -> platform.updateSettings { it.copy(desktopMode = v) } } }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { platform.refreshBlocklist() }) { Text("Actualizar lista de anuncios") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { clearDialog = true }) { Text("Borrar datos") }
                    }
                }

                item { SwitchRow("Guardar historial", "Sugiere páginas ya vistas al escribir en la barra ($historyCount guardadas)", s.saveHistory) { v -> platform.updateSettings { it.copy(saveHistory = v) } } }
                item { OutlinedButton(onClick = { platform.clearHistory() }, enabled = historyCount > 0) { Text("Borrar historial") } }

            }
            if (tab == 2) {
                item { Section("Sitios bloqueados") }
                if (s.blockedDomains.isEmpty()) item {
                    Text("Ninguno. Bloquea un sitio desde el menú del escudo en Home.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(s.blockedDomains, key = { "bd-$it" }) { d ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(d, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { platform.updateSettings { it.copy(blockedDomains = it.blockedDomains - d) } }) { Text("Desbloquear") }
                    }
                }

                item { Section("Protección pausada") }
                if (s.unprotectedSites.isEmpty()) item {
                    Text("Ninguno. Si una web no funciona bien, pausa la protección en ese sitio desde el menú del escudo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(s.unprotectedSites, key = { "up-$it" }) { d ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(d, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { platform.updateSettings { it.copy(unprotectedSites = it.unprotectedSites - d) } }) { Text("Reactivar") }
                    }
                }

                item { Section("Ventanas permitidas") }
                if (s.popupAllowedSites.isEmpty()) item {
                    Text("Ninguno. Desde el menú del escudo puedes permitir las ventanas de un sitio concreto.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(s.popupAllowedSites, key = { "pa-$it" }) { d ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(d, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { platform.updateSettings { it.copy(popupAllowedSites = it.popupAllowedSites - d) } }) { Text("Quitar") }
                    }
                }

                // Minimizado por defecto y agrupado por sitio: pueden ser cientos de reglas.
                item {
                    val total = s.hiddenElements.values.sumOf { it.size }
                    CollapsibleHeader("Elementos ocultos", "$total en ${s.hiddenElements.size} sitios", hiddenOpen) { hiddenOpen = !hiddenOpen }
                }
                if (hiddenOpen) {
                    if (s.hiddenElements.isEmpty()) item {
                        Text("Ninguno. Usa «Ocultar un elemento de esta web» en el menú del escudo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    s.hiddenElements.toList().sortedBy { it.first }.forEach { (host, sels) ->
                        item(key = "hh-$host") {
                            val open = host in openHosts
                            Column(Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth().clickable { openHosts = if (open) openHosts - host else openHosts + host }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(host, style = MaterialTheme.typography.bodyLarge)
                                        Text("${sels.size} elemento${if (sels.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick = { platform.updateSettings { it.copy(hiddenElements = it.hiddenElements - host) } }) { Text("Quitar todos") }
                                }
                                if (open) sels.forEach { sel ->
                                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(sel, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                        TextButton(onClick = {
                                            platform.updateSettings { st ->
                                                val left = (st.hiddenElements[host] ?: emptyList()) - sel
                                                st.copy(hiddenElements = if (left.isEmpty()) st.hiddenElements - host else st.hiddenElements + (host to left))
                                            }
                                        }) { Text("Mostrar") }
                                    }
                                }
                            }
                        }
                    }
                }

            }
            if (tab == 3) {
                item { Section("Detección de vídeos") }
                item {
                    Label("Ignorar vídeos de menos de")
                    Chips(listOf(0 to "Sin límite", 60 to "1 min", 180 to "3 min", 300 to "5 min", 600 to "10 min"), s.minDurationSec) { v -> platform.updateSettings { it.copy(minDurationSec = v) } }
                }
                item {
                    Label("Ignorar vídeos de menos de (tamaño)")
                    Chips(listOf(0 to "Sin límite", 5 to "5 MB", 20 to "20 MB", 50 to "50 MB", 100 to "100 MB"), s.minSizeMb) { v -> platform.updateSettings { it.copy(minSizeMb = v) } }
                }

                item { Section("Reproductor") }
                item {
                    Label("Salto con doble toque (derecha avanza, izquierda retrocede)")
                    Chips(listOf(5 to "5 s", 10 to "10 s", 15 to "15 s", 30 to "30 s"), s.seekSeconds) { v -> platform.updateSettings { it.copy(seekSeconds = v) } }
                }

                item { Section("Descargas") }
                item {
                    Label("Descargas simultáneas")
                    Chips(listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4"), s.maxParallel) { v -> platform.updateSettings { it.copy(maxParallel = v) } }
                }
                item { SwitchRow("Solo con Wi-Fi", "No descarga con datos móviles", s.wifiOnly) { v -> platform.updateSettings { it.copy(wifiOnly = v) } } }
                item { Section("Carpeta permanente de vídeos") }
                item {
                    Text(
                        "Por defecto los vídeos están en una carpeta privada que Android BORRA al desinstalar VooDoo. " +
                            "Si eliges una carpeta aquí, los vídeos se guardan directamente en ella, en una subcarpeta oculta (.voodoo) y con la extensión .vdo " +
                            "(para Android no son vídeos: la galería y otras apps no los ven), y sobreviven a desinstalar la app. Al reinstalar, vuelve a elegir la misma carpeta y reaparecen.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (s.exportTreeUri.isBlank()) "Carpeta: sin elegir (se guardan en la privada)" else "Carpeta: ${platform.exportFolderLabel(s.exportTreeUri)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = { platform.pickExportFolder() }) { Text(if (s.exportTreeUri.isBlank()) "Elegir carpeta" else "Cambiar carpeta") }
                }
                item {
                    Text(
                        "Para pasar los que ya tienes: en Reproductor, mantén pulsado un vídeo, marca los que quieras y pulsa el icono de guardar. " +
                            "Aviso: Android no permite impedir que alguien borre esa carpeta desde un gestor de ficheros; desde VooDoo solo se borran tras confirmar.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item {
                    Text("Carpeta: ${platform.storagePath}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("(Sin carpeta permanente) Incluye .nomedia: no aparecen en la galería. Se borran si desinstalas la app.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

            }
            if (tab == 4) {
                item { Section("Actualizaciones") }
                item {
                    OutlinedTextField(
                        value = s.updateRepo,
                        onValueChange = { v -> platform.updateSettings { it.copy(updateRepo = v.trim()) } },
                        label = { Text("Repositorio (usuario/repo)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(if (tokenSaved) "Token guardado (escribe para cambiarlo)" else "Token de GitHub (opcional si el repo es público)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (token.isNotBlank()) {
                        TextButton(onClick = { platform.setUpdateToken(token.trim()); token = ""; tokenSaved = true }) { Text("Guardar token") }
                    }
                }
                item {
                    Text("Versión instalada: ${platform.appVersion}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    when (val u = update) {
                        UpdateState.Idle -> {}
                        UpdateState.Checking -> Text("Buscando actualizaciones…")
                        UpdateState.UpToDate -> Text("Estás en la última versión", color = MaterialTheme.colorScheme.secondary)
                        is UpdateState.Available -> {
                            Text("Nueva versión ${u.version}", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleSmall)
                            if (u.notes.isNotBlank()) Text(u.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6)
                        }
                        is UpdateState.Downloading -> LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                        UpdateState.ReadyToInstall -> Text("Lista para instalar")
                        is UpdateState.Error -> Text(u.message, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                    when (update) {
                        is UpdateState.Available -> Button(onClick = { platform.downloadUpdate() }) { Text("Descargar actualización") }
                        UpdateState.ReadyToInstall -> Button(onClick = { platform.installUpdate() }) { Text("Instalar") }
                        UpdateState.Checking, is UpdateState.Downloading -> {}
                        else -> OutlinedButton(onClick = { platform.checkForUpdates() }) { Text("Buscar actualizaciones") }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (clearDialog) {
        AlertDialog(
            onDismissRequest = { clearDialog = false },
            title = { Text("Borrar datos de navegación") },
            text = { Text("Cookies, caché, historial y datos de sitios. Las descargas no se tocan.") },
            confirmButton = { TextButton(onClick = { platform.clearBrowsingData(); clearDialog = false }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun CollapsibleHeader(title: String, subtitle: String, open: Boolean, onToggle: () -> Unit) {
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Minimizar" else "Expandir")
    }
}

@Composable
private fun Section(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(label) })
        }
    }
}
