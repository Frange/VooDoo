package app.voodoo.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.voodoo.model.UpdateState
import kotlinx.coroutines.launch

/** Pantalla obligatoria: mientras haya una release más nueva en GitHub no se puede usar la app. */
@Composable
fun UpdateGate() {
    val state by Graph.updater.state.collectAsState()
    val pending = Graph.updater.pendingVersion
    val blocking = pending != null && state !is UpdateState.UpToDate && state !is UpdateState.Idle
    if (!blocking) return
    val scope = rememberCoroutineScope()
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Actualización obligatoria", style = MaterialTheme.typography.headlineSmall)
            Text("Hay una versión nueva de VooDoo ($pending). Hay que instalarla para seguir usando la app.", textAlign = TextAlign.Center)
            when (val s = state) {
                is UpdateState.Downloading -> {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Text("Descargando… ${(s.progress * 100).toInt()} %")
                }
                is UpdateState.Checking, is UpdateState.Available -> {
                    CircularProgressIndicator()
                    Text("Preparando la descarga…")
                }
                is UpdateState.ReadyToInstall -> {
                    Text(
                        "Instalando… Android te pedirá confirmar. Si sale Google Play Protect (\"app bloqueada\" o \"escanear\"), " +
                            "elige «Instalar de todos modos» (en «Más detalles»). Si no aparece nada, pulsa el botón.",
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = { scope.launch { Graph.updater.retry() } }) { Text("Instalar ahora") }
                }
                is UpdateState.Error -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    Text("Instalada: ${BuildConfig.VERSION_NAME}  ·  Nueva: $pending", style = MaterialTheme.typography.bodySmall)
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    if (Graph.updater.signatureMismatch) {
                        Button(onClick = {
                            ctx.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_DELETE, android.net.Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) { Text("Desinstalar esta versión") }
                    }
                    Button(onClick = { scope.launch { Graph.updater.retry() } }) { Text("Reintentar") }
                }
                else -> {}
            }
        }
    }
}
