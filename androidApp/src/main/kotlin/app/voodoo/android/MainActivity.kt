package app.voodoo.android

import android.Manifest
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.voodoo.ui.VooDooApp
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private lateinit var browser: BrowserState

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        browser = BrowserState(this)
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        bindSecureFlag(this)

        // Comprobar actualizaciones una vez al abrir, si hay repo y token configurados.
        lifecycleScope.launch {
            if (Graph.settings.flow.value.updateRepo.isNotBlank() && Graph.secrets.has("github_token")) Graph.updater.check()
        }

        setContent {
            LockGate(this) {
                VooDooApp(Graph.platform) { openDownloads ->
                    BrowserScreen(browser, Graph.platform, openDownloads)
                }
            }
        }
    }

    override fun onStart() { super.onStart(); browser.onResume() }
    override fun onStop() { browser.onPause(); super.onStop() }
    override fun onDestroy() { browser.destroy(); BrowserHolder.current = null; super.onDestroy() }
}

/** FLAG_SECURE según el ajuste: oculta la app en "recientes" y bloquea capturas. */
fun bindSecureFlag(activity: FragmentActivity) {
    activity.lifecycleScope.launch {
        Graph.settings.flow.collect { s ->
            if (s.secureScreen) activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
