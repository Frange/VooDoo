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

    private var folderCb: ((String?) -> Unit)? = null
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        folderCb?.invoke(uri?.toString()); folderCb = null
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
        // A propósito NO se pide permiso de notificaciones: sin él, Android 13+ no muestra la de descargas (el servicio sigue
        // funcionando; solo aparece en el "Administrador de tareas" del sistema).
        bindSecureFlag(this)
        GalleryBridge.requestPermission = { cb ->
            galleryCb = cb
            galleryPermission.launch(
                if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        ExportBridge.pickFolder = { cb -> folderCb = cb; folderPicker.launch(null) }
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
            Graph.updater.resumeIfPermitted()
            Graph.updater.checkAndApply()
        }
        lifecycleScope.launch { runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Graph.engine.migrateFolderToVdo() } } }
        // La lista de bloqueo se renueva sola cada semana (y se descarga la primera vez que hay conexión).
        lifecycleScope.launch { if (Graph.settings.flow.value.blockAds) runCatching { Graph.blocker.refreshIfStale() } }
        browser.onStart(); Graph.engine.clearCompletedNotice()
    }
    override fun onStop() { browser.onStop(); super.onStop() }
    override fun onDestroy() { GalleryBridge.requestPermission = null; GalleryBridge.requestDelete = null; ExportBridge.pickFolder = null; browser.destroy(); BrowserHolder.current = null; super.onDestroy() }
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
