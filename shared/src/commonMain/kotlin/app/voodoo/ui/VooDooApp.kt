package app.voodoo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import app.voodoo.VooDooPlatform
import app.voodoo.model.DownloadStatus
import app.voodoo.model.UpdateState

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    DOWNLOADING("Descargando", Icons.Default.Download),
    FINISHED("Finalizado", Icons.Default.CheckCircle),
    SETTINGS("Ajustes", Icons.Default.Settings),
}

@Composable
fun VooDooApp(
    platform: VooDooPlatform,
    /** El navegador (WebView) lo aporta la plataforma. Recibe una acción para saltar a "Descargando". */
    home: @Composable (openDownloads: () -> Unit) -> Unit,
) {
    VooDooTheme {
        var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
        val downloads by platform.downloads.collectAsState()
        val update by platform.updateState.collectAsState()
        val activeCount = downloads.count { it.status != DownloadStatus.COMPLETED }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            label = { Text(t.label, maxLines = 1) },
                            icon = {
                                BadgedBox(badge = {
                                    if (t == Tab.DOWNLOADING && activeCount > 0) Badge { Text("$activeCount") }
                                    if (t == Tab.SETTINGS && update is UpdateState.Available) Badge()
                                }) { Icon(t.icon, contentDescription = t.label) }
                            },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad)) {
                when (tab) {
                    Tab.HOME -> home { tab = Tab.DOWNLOADING }
                    Tab.DOWNLOADING -> DownloadsScreen(platform)
                    Tab.FINISHED -> FinishedScreen(platform)
                    Tab.SETTINGS -> SettingsScreen(platform)
                }
            }
        }
    }
}
