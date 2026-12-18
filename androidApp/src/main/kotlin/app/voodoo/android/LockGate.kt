package app.voodoo.android

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.voodoo.ui.VooDooTheme

private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
private var prompting = false

/** Huella / cara / PIN / patrón / contraseña del propio móvil. Si no hay bloqueo configurado, NO se entra. */
fun authenticate(activity: FragmentActivity, onError: (String?) -> Unit) {
    if (prompting) return
    if (BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) != BiometricManager.BIOMETRIC_SUCCESS) {
        onError("Configura un bloqueo de pantalla (PIN, patrón o huella) en los ajustes del móvil para usar VooDoo.")
        return
    }
    prompting = true
    val prompt = BiometricPrompt(
        activity, ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                onError(null)
                AppLock.unlock()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                prompting = false
                onError(errString.toString())
            }
        },
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("VooDoo")
            .setSubtitle("Desbloquea para continuar")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
    )
}

@Composable
fun LockGate(activity: FragmentActivity, content: @Composable () -> Unit) {
    if (!AppLock.locked) {
        content()
        return
    }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (AppLock.locked && !AppLock.autoPrompted) {
                AppLock.autoPrompted = true
                authenticate(activity) { error = it }
            }
        }
    }
    VooDooTheme {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Default.Lock, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(16.dp))
                Text("VooDoo", style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(4.dp))
                Text("Bloqueado", color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let {
                    Spacer(Modifier.height(16.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(24.dp))
                Button(onClick = { authenticate(activity) { error = it } }) { Text("Desbloquear") }
            }
        }
    }
}
