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
    private lateinit var browser: BrowserManager

    private var galleryCb: ((Boolean) -> Unit)? = null
    private val galleryPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        galleryCb?.invoke(ok); galleryCb = null
    }
    private var deleteCb: ((Boolean) -> Unit)? = null
    private val deleteRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        deleteCb?.invoke(r.resultCode == RESULT_OK); deleteCb = null
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (BuildConfig.DEBUG) android.webkit.WebView.setWebContentsDebuggingEnabled(true) // solo en la versión de pruebas
        browser = BrowserManager(this)
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        bindSecureFlag(this)
        GalleryBridge.requestPermission = { cb ->
            galleryCb = cb
            galleryPermission.launch(
                if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        GalleryBridge.requestDelete = { uris, cb ->
            runCatching {
                deleteCb = cb
                val pi = android.provider.MediaStore.createDeleteRequest(contentResolver, uris)
                deleteRequest.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build())
            }.onFailure { deleteCb = null; cb(false) }
        }


        setContent {
            LockGate(this) {
                VooDooApp(Graph.platform) { openDownloads ->
                    BrowserScreen(browser, Graph.platform, openDownloads)
                }
                UpdateGate()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Actualización automática y obligatoria: al abrir/volver a la app (máx. cada 5 min) se comprueba la última release.
        lifecycleScope.launch {
            if (Graph.settings.flow.value.updateRepo.isNotBlank()) Graph.updater.checkAndApply()
        }
        browser.onStart(); Graph.engine.clearCompletedNotice()
    }
    override fun onStop() { browser.onStop(); super.onStop() }
    override fun onDestroy() { GalleryBridge.requestPermission = null; GalleryBridge.requestDelete = null; browser.destroy(); BrowserHolder.current = null; super.onDestroy() }
}

/** FLAG_SECURE según el ajuste: oculta la app en "recientes" y bloquea capturas. */
fun bindSecureFlag(activity: FragmentActivity) {
    activity.lifecycleScope.launch {
        Graph.settings.flow.collect { s ->
            if (s.secureScreen && !BuildConfig.DEBUG) activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
