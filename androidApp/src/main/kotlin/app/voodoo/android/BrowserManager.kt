package app.voodoo.android

import android.app.Activity
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.MutableSharedFlow

/** Pestañas del navegador. Una pestaña nueva solo se crea cuando el usuario lo pide. */
class BrowserManager(private val activity: Activity) {
    val events = MutableSharedFlow<BrowserEvent>(extraBufferCapacity = 8)
    val tabs = mutableStateListOf<BrowserState>()
    var currentIndex by mutableIntStateOf(0)
    var switcherOpen by mutableStateOf(false)

    val current: BrowserState get() = tabs[currentIndex]

    init {
        BrowserHolder.current = this
        tabs += BrowserState(activity, this)
        // Muchas webs piden el vídeo desde un service worker: esas peticiones no pasan por la pestaña, se miran aquí.
        runCatching {
            android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                    runCatching { tabs.getOrNull(currentIndex)?.sniffer?.maybeOfferByUrl(request.url.toString()) }
                    return null
                }
            })
        }
    }

    fun newTab(url: String? = null, select: Boolean = true) {
        if (tabs.size >= MAX_TABS) {
            events.tryEmit(BrowserEvent("Máximo $MAX_TABS pestañas: cierra alguna"))
            return
        }
        val t = BrowserState(activity, this)
        tabs += t
        if (select) select(tabs.lastIndex)
        url?.let { t.go(it) }
    }

    fun select(i: Int) {
        if (i !in tabs.indices) return
        currentIndex = i
        current.onResume()
        switcherOpen = false
    }

    /** Pestaña para una ventana emergente que el usuario ha permitido: queda enlazada a la página que la abrió. */
    fun openPopupTab(opener: BrowserState): BrowserState? {
        if (tabs.size >= MAX_TABS) return null
        val t = BrowserState(activity, this)
        t.opener = opener
        t.hasPage = true
        tabs += t
        select(tabs.lastIndex)
        // Red de seguridad: si la ventana no llega a cargar nada, se cierra y se vuelve a la página de origen.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val i = tabs.indexOf(t)
            if (i >= 0 && t.webView.url == null && !t.loading) {
                close(i)
                events.tryEmit(BrowserEvent("La ventana no se pudo abrir"))
            }
        }, 5000)
        return t
    }

    /** Cierra una pestaña por referencia (la usa "Atrás" en ventanas emergentes). */
    fun closeTab(t: BrowserState) {
        val i = tabs.indexOf(t)
        if (i >= 0) close(i)
    }

    /** window.close() desde la propia página (típico al terminar un inicio de sesión). */
    fun closeByWebView(w: android.webkit.WebView) {
        val i = tabs.indexOfFirst { it.webView === w }
        if (i >= 0) close(i)
    }

    fun close(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs[i]
        if (tabs.size == 1) { t.goHome(); return } // la última pestaña se vacía, no se cierra
        val wasCurrent = i == currentIndex
        tabs.removeAt(i)
        t.destroy()
        currentIndex = when {
            i < currentIndex -> currentIndex - 1
            i == currentIndex -> minOf(i, tabs.lastIndex)
            else -> currentIndex
        }
        current.onResume()
        // Al cerrarse una ventana emergente se vuelve a la página que la abrió.
        t.opener?.let { o -> val oi = tabs.indexOf(o); if (wasCurrent && oi >= 0) select(oi) }
    }

    fun clearData() {
        tabs.forEach { it.clearData() }
    }

    fun onStart() = current.onResume()
    fun onStop() = tabs.forEach { it.onPause() }
    fun destroy() { tabs.forEach { it.destroy() }; tabs.clear() }

    companion object { const val MAX_TABS = 12 }
}
