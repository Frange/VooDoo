package app.voodoo.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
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
    var token by remember { mutableStateOf("") }
    var tokenSaved by remember { mutableStateOf(platform.hasUpdateToken) }
    var clearDialog by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Ajustes")
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

            item { Section("Navegación") }
            item {
                Label("Buscador")
                Chips(SearchEngine.entries.map { it to it.label }, s.searchEngine) { v -> platform.updateSettings { it.copy(searchEngine = v) } }
            }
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

            item { Section("Elementos ocultos") }
            if (s.hiddenElements.values.all { it.isEmpty() }) item {
                Text("Ninguno. Usa «Ocultar un elemento de esta web» en el menú del escudo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.hiddenElements.forEach { (host, sels) ->
                items(sels, key = { "he-$host-$it" }) { sel ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(host, style = MaterialTheme.typography.bodyMedium)
                            Text(sel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        TextButton(onClick = {
                            platform.updateSettings { st ->
                                val left = (st.hiddenElements[host] ?: emptyList()) - sel
                                st.copy(hiddenElements = if (left.isEmpty()) st.hiddenElements - host else st.hiddenElements + (host to left))
                            }
                        }) { Text("Mostrar") }
                    }
                }
            }

            item { Section("Descargas") }
            item {
                Label("Descargas simultáneas")
                Chips(listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4"), s.maxParallel) { v -> platform.updateSettings { it.copy(maxParallel = v) } }
            }
            item { SwitchRow("Solo con Wi-Fi", "No descarga con datos móviles", s.wifiOnly) { v -> platform.updateSettings { it.copy(wifiOnly = v) } } }
            item {
                Text("Carpeta: ${platform.storagePath}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Incluye .nomedia: no aparecen en la galería. Se borran si desinstalas la app.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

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
                    label = { Text(if (tokenSaved) "Token guardado (escribe para cambiarlo)" else "Token de acceso de GitHub (solo lectura)") },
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
