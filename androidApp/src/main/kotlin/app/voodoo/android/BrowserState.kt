package app.voodoo.android

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.voodoo.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream

object BrowserHolder {
    var current: BrowserState? = null
}

class BrowserEvent(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

/**
 * El WebView y todo lo que lo protege: bloqueo de anuncios, pop-ups, redirecciones, apps externas
 * y detección de vídeo. Vive a nivel de Activity para que cambiar de pestaña no recargue la página.
 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserState(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val blocker get() = Graph.blocker
    private val sniffer get() = Graph.sniffer
    private val cfg: AppSettings get() = Graph.settings.flow.value

    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableFloatStateOf(0f)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var hasPage by mutableStateOf(false)
    var blockedCount by mutableIntStateOf(0)
    var picking by mutableStateOf(false)
    var pendingSelector by mutableStateOf<String?>(null)
    var pendingDesc by mutableStateOf("")

    val events = MutableSharedFlow<BrowserEvent>(extraBufferCapacity = 8)

    val webView = WebView(activity)
    private var scriptHandler: ScriptHandler? = null
    private var docStart = false
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private val defaultUa: String

    init {
        BrowserHolder.current = this
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(true)
        s.mediaPlaybackRequiresUserGesture = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.safeBrowsingEnabled = true
        // Sin "; wv" ni "Version/4.0": las webs sirven la versión de Chrome normal.
        defaultUa = s.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        webView.setBackgroundColor(Color.parseColor("#0E0B14"))
        CookieManager.getInstance().setAcceptCookie(true)

        webView.addJavascriptInterface(Bridge(), "VooDooBridge")
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { u, _, _, mime, _ ->
            if (mime?.startsWith("video/") == true) sniffer.offer(u, "download", null)
            else emit(BrowserEvent("Descarga automática bloqueada"))
        }
        docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

        scope.launch {
            Graph.settings.flow.collect { applySettings(it) }
        }
    }

    private fun script(s: AppSettings = cfg) = Js.build(s.blockPopups, s.blockAds, s.hiddenElements)

    private fun siteKey(host: String?) = host?.lowercase()?.removePrefix("www.")

    fun isUserBlocked(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return cfg.blockedDomains.any { h == it || h.endsWith(".$it") }
    }

    fun blockCurrentSite() {
        val host = siteKey(Uri.parse(url).host) ?: return
        Graph.settings.update { it.copy(blockedDomains = (it.blockedDomains + host).distinct()) }
        goHome()
        emit(BrowserEvent("Sitio bloqueado: $host", "Deshacer") { unblock(host) })
    }

    fun unblock(host: String) {
        Graph.settings.update { it.copy(blockedDomains = it.blockedDomains - host) }
    }

    // ---- selector de elementos ----
    fun startPicking() {
        pendingSelector = null
        picking = true
        webView.evaluateJavascript(Js.PICKER, null)
        emit(BrowserEvent("Toca el bloque que quieres ocultar"))
    }

    fun cancelPicking() {
        webView.evaluateJavascript("window.__vooPickStop && window.__vooPickStop()", null)
        picking = false
        pendingSelector = null
    }

    fun confirmPick() {
        val selector = pendingSelector ?: return
        val host = siteKey(Uri.parse(url).host) ?: return
        Graph.settings.update { it.copy(hiddenElements = it.hiddenElements + (host to ((it.hiddenElements[host] ?: emptyList()) + selector).distinct())) }
        webView.evaluateJavascript("window.__vooPickStop && window.__vooPickStop()", null)
        webView.evaluateJavascript(
            "(function(){var s=document.createElement('style');s.textContent=" + org.json.JSONObject.quote("$selector{display:none !important}") + ";document.head.appendChild(s)})()", null
        )
        picking = false
        pendingSelector = null
        emit(BrowserEvent("Elemento oculto para siempre en $host"))
    }

    private fun applySettings(s: AppSettings) {
        val ua = if (s.desktopMode)
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        else defaultUa
        if (webView.settings.userAgentString != ua) {
            webView.settings.userAgentString = ua
            if (hasPage) webView.reload()
        }
        sniffer.userAgent = ua
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, s.allowThirdPartyCookies)
        scriptHandler?.remove()
        if (docStart) {
            scriptHandler = WebViewCompat.addDocumentStartJavaScript(webView, script(s), setOf("*"))
        }
    }

    // ---------- navegación ----------

    fun go(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val target = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            !text.contains(' ') && text.contains('.') -> "https://$text"
            else -> cfg.searchEngine.template.format(Uri.encode(text))
        }
        hasPage = true
        webView.loadUrl(target)
    }

    fun goHome() {
        webView.stopLoading()
        hasPage = false
        url = ""
        title = ""
        loading = false
        sniffer.reset("")
        updateNav()
    }

    fun reloadOrStop() { if (loading) webView.stopLoading() else webView.reload() }

    fun back(): Boolean {
        if (customView != null) { exitFullscreen(); return true }
        if (webView.canGoBack()) { webView.goBack(); return true }
        if (hasPage) { goHome(); return true }
        return false
    }

    fun forward() { if (webView.canGoForward()) webView.goForward() }

    fun clearData() {
        webView.clearCache(true)
        webView.clearHistory()
        goHome()
    }

    fun onPause() = webView.onPause()
    fun onResume() = webView.onResume()
    fun destroy() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); webView.destroy() }

    private fun updateNav() {
        canGoBack = webView.canGoBack() || hasPage
        canGoForward = webView.canGoForward()
    }

    private fun emit(e: BrowserEvent) { events.tryEmit(e) }

    private fun countBlocked() { main.post { blockedCount++ } }

    private fun sameSite(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        fun root(h: String) = h.split('.').takeLast(2).joinToString(".")
        return root(a.lowercase()) == root(b.lowercase())
    }

    // ---------- puente JS ----------

    private inner class Bridge {
        @JavascriptInterface
        fun report(url: String, kind: String, title: String) {
            if (url.length < 4096 && (url.startsWith("http://") || url.startsWith("https://"))) {
                sniffer.offer(url, kind, title.take(200))
            }
        }

        @JavascriptInterface
        fun pick(selector: String, desc: String) {
            if (selector.isBlank() || selector.length > 500) return
            main.post { if (picking) { pendingSelector = selector; pendingDesc = desc.take(80) } }
        }

        @JavascriptInterface
        fun popup(url: String) {
            countBlocked()
            emit(BrowserEvent("Ventana emergente bloqueada"))
        }
    }

    // ---------- cliente web ----------

    private inner class Client : WebViewClient() {
        private val empty get() = WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val u = request.url
            if (isUserBlocked(u.host)) {
                countBlocked()
                if (request.isForMainFrame) {
                    val host = siteKey(u.host) ?: ""
                    emit(BrowserEvent("Sitio bloqueado: $host", "Desbloquear") { unblock(host); webView.loadUrl(u.toString()) })
                    val html = "<html><body style='background:#0E0B14;color:#E8E2F0;font-family:sans-serif;text-align:center;padding-top:30vh'><h2>Sitio bloqueado</h2><p>$host</p></body></html>"
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
                }
                return empty
            }
            if (cfg.blockAds && blocker.isBlocked(u.host)) {
                countBlocked()
                return empty
            }
            sniffer.maybeOfferByUrl(u.toString())
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            val scheme = u.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                if (scheme == "about" || scheme == "blob" || scheme == "data") return false
                // intent://, market://, tel:, mailto:, esquemas de apps… nunca se abren.
                countBlocked()
                emit(BrowserEvent("Bloqueado: intento de abrir otra app"))
                return true
            }
            if (cfg.blockAds && blocker.isBlocked(u.host)) { countBlocked(); return true }
            if (cfg.blockRedirects && request.isForMainFrame && !request.hasGesture() && !request.isRedirect &&
                hasPage && !sameSite(u.host, Uri.parse(url).host)
            ) {
                countBlocked()
                val target = u.toString()
                emit(BrowserEvent("Redirección automática bloqueada", "Abrir") { webView.loadUrl(target) })
                return true
            }
            return false
        }

        override fun onPageStarted(view: WebView, pageUrl: String, favicon: Bitmap?) {
            url = pageUrl
            loading = true
            blockedCount = 0
            sniffer.reset(pageUrl)
            if (picking) { picking = false; pendingSelector = null }
            updateNav()
            if (!docStart) view.evaluateJavascript(script(), null)
        }

        override fun onPageFinished(view: WebView, pageUrl: String) {
            loading = false
            url = pageUrl
            updateNav()
            if (!docStart) view.evaluateJavascript(script(), null)
        }

        override fun doUpdateVisitedHistory(view: WebView, pageUrl: String, isReload: Boolean) {
            if (pageUrl.startsWith("http")) url = pageUrl
            updateNav()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            emit(BrowserEvent("La página se cerró inesperadamente"))
            goHome()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress / 100f }

        override fun onReceivedTitle(view: WebView, t: String) {
            title = t
            sniffer.onTitle(t)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // Se carga en un WebView desechable (sin JS) solo para saber a dónde quería ir.
            val temp = WebView(activity)
            var handled = false
            fun handle(target: String?) {
                if (handled || target.isNullOrBlank() || target.startsWith("about:")) return
                handled = true
                val host = Uri.parse(target).host
                if (cfg.blockPopups.not() || (isUserGesture && sameSite(host, Uri.parse(url).host) && !blocker.isBlocked(host))) {
                    main.post { webView.loadUrl(target) }
                } else {
                    countBlocked()
                    emit(BrowserEvent("Ventana emergente bloqueada (${host ?: "?"})", "Abrir") { webView.loadUrl(target) })
                }
                main.post { temp.stopLoading(); temp.destroy() }
            }
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { handle(r.url.toString()); return true }
                override fun onPageStarted(v: WebView, u: String?, f: Bitmap?) { handle(u) }
            }
            (resultMsg.obj as WebView.WebViewTransport).webView = temp
            resultMsg.sendToTarget()
            return true
        }

        override fun onJsAlert(view: WebView, u: String?, message: String?, result: JsResult): Boolean {
            if (!cfg.blockPopups) return false
            result.cancel(); countBlocked(); return true
        }

        override fun onJsConfirm(view: WebView, u: String?, message: String?, result: JsResult): Boolean {
            if (!cfg.blockPopups) return false
            result.cancel(); countBlocked(); return true
        }

        override fun onJsPrompt(view: WebView, u: String?, message: String?, d: String?, result: JsPromptResult): Boolean {
            if (!cfg.blockPopups) return false
            result.cancel(); countBlocked(); return true
        }

        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) { callback.onCustomViewHidden(); return }
            customView = view
            customCallback = callback
            view.setBackgroundColor(Color.BLACK)
            (activity.window.decorView as FrameLayout).addView(
                view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        override fun onHideCustomView() { exitFullscreen() }
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        (activity.window.decorView as FrameLayout).removeView(v)
        customCallback?.onCustomViewHidden()
        customView = null
        customCallback = null
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }
}
