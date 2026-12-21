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
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream

object BrowserHolder {
    var current: BrowserManager? = null
}

class BrowserEvent(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

/**
 * El WebView y todo lo que lo protege: bloqueo de anuncios, pop-ups, redirecciones, apps externas
 * y detección de vídeo. Vive a nivel de Activity para que cambiar de pestaña no recargue la página.
 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserState(private val activity: Activity, private val manager: BrowserManager) {
    val id = java.util.UUID.randomUUID().toString()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val blocker get() = Graph.blocker
    val sniffer = VideoSniffer(Graph.http)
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
    var pickCount by mutableIntStateOf(0)
    /** true = el elemento se oculta en toda la web (lo parecido); false = solo ese elemento exacto. */
    var pickSite by mutableStateOf(true)
    /** Cuántos elementos de esta página se ocultarían con el alcance elegido. */
    var pickMatches by mutableIntStateOf(0)
    var previewing by mutableStateOf(false)

    var linkMenu by mutableStateOf<String?>(null)

    /** Registro de la página actual (errores JS, fallos de red, bloqueos) para diagnosticar webs que no funcionan. */
    val diagnostics = mutableStateListOf<String>()
    private fun diag(line: String) {
        main.post {
            if (diagnostics.size >= 200) diagnostics.removeAt(0)
            diagnostics.add(line)
        }
    }
    var opener: BrowserState? = null

    /** Pestaña recuperada al abrir la app: no se carga hasta que se muestra (para no cargar 12 webs a la vez). */
    private var pendingUrl: String? = null

    fun restore(savedUrl: String, titleHint: String = "") {
        hasPage = true
        url = savedUrl
        title = titleHint
        pendingUrl = savedUrl
    }

    fun loadPending() {
        val u = pendingUrl ?: return
        pendingUrl = null
        webView.loadUrl(u)
    }

    // ---- ventanas emergentes: permiso de una sola vez ----
    @Volatile private var allowUntil = 0L
    var popupArmed by mutableStateOf(false)
        private set

    private fun popupAllowedNow() = System.currentTimeMillis() < allowUntil

    /** Ventana pedida por la propia web tras un clic real (mismo sitio / login conocido). */
    @Volatile private var scriptPopupUntil = 0L

    private fun siteAllowsPopups(): Boolean {
        val h = siteKey(Uri.parse(url).host) ?: return false
        return cfg.popupAllowedSites.any { h == it || h.endsWith(".$it") }
    }

    fun toggleSitePopups() {
        val h = siteKey(Uri.parse(url).host) ?: return
        val on = !siteAllowsPopups()
        Graph.settings.update { it.copy(popupAllowedSites = if (on) (it.popupAllowedSites + h).distinct() else it.popupAllowedSites - h) }
        emit(BrowserEvent(if (on) "Ventanas permitidas siempre en $h" else "Ventanas bloqueadas de nuevo en $h"))
    }

    fun allowPopupOnce() {
        allowUntil = System.currentTimeMillis() + 60_000
        popupArmed = true
        emit(BrowserEvent("Permitido una vez: vuelve a pulsar el botón de la web (60 s)"))
        main.postDelayed({ if (System.currentTimeMillis() >= allowUntil) disarmPopup() }, 61_000)
    }

    private fun disarmPopup() {
        allowUntil = 0
        popupArmed = false
    }

    val webView = WebView(activity)
    private var scriptHandler: ScriptHandler? = null
    private var docStart = false
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private val defaultUa: String

    init {
        // IMPRESCINDIBLE: sin esto el WebView queda con alto "wrap_content" y Chromium calcula la unidad CSS `vh` como 0.
        // Todo panel con `max-height: 80vh` (filtros, logins, avisos de cookies, el aviso inicial de YouTube…) salía
        // aplastado o cortado, con el fondo oscuro encima y la página bloqueada.
        webView.layoutParams = android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.javaScriptCanOpenWindowsAutomatically = true // onCreateWindow decide qué ventanas se aceptan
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
        // Como cualquier navegador: lienzo blanco y modo claro. Un fondo oscuro volvía invisibles los paneles
        // que no definen su propio fondo, y el tema oscuro de la app hacía que las webs activasen su modo oscuro.
        webView.setBackgroundColor(Color.WHITE)
        @Suppress("DEPRECATION")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            androidx.webkit.WebSettingsCompat.setForceDark(s, androidx.webkit.WebSettingsCompat.FORCE_DARK_OFF)
        }
        CookieManager.getInstance().setAcceptCookie(true)

        webView.addJavascriptInterface(Bridge(), "VooDooBridge")
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { u, _, _, mime, _ ->
            if (mime?.startsWith("video/") == true) sniffer.offer(u, "download", null)
            else emit(BrowserEvent("Descarga automática bloqueada"))
        }
        // Pulsación larga en un enlace: tú eliges si abrirlo en otra pestaña.
        val hrefHandler = Handler(Looper.getMainLooper()) { m ->
            m.data?.getString("url")?.takeIf { it.startsWith("http") }?.let { linkMenu = it }
            true
        }
        webView.setOnLongClickListener {
            val t = webView.hitTestResult.type
            if (t == WebView.HitTestResult.SRC_ANCHOR_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                webView.requestFocusNodeHref(hrefHandler.obtainMessage())
                true
            } else false
        }
        docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

        applySettings(cfg)
        scope.launch {
            Graph.settings.flow.collect { applySettings(it) }
        }
    }

    private fun script(s: AppSettings = cfg) = Js.build(s.blockPopups, s.blockAds, s.hiddenElements, s.unprotectedSites)

    /** ¿La página actual tiene la protección pausada? (el bloqueo lo decide la página, no cada recurso). */
    private fun unprotected(): Boolean {
        val h = siteKey(Uri.parse(url).host) ?: return false
        return cfg.unprotectedSites.any { h == it || h.endsWith(".$it") }
    }

    fun toggleSiteProtection() {
        val h = siteKey(Uri.parse(url).host) ?: return
        val pause = !unprotected()
        Graph.settings.update { it.copy(unprotectedSites = if (pause) (it.unprotectedSites + h).distinct() else it.unprotectedSites - h) }
        webView.reload()
        emit(BrowserEvent(if (pause) "Protección pausada en $h" else "Protección reactivada en $h"))
    }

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

    /** Vuelca a "Diagnóstico" cómo están las capas de la página (para webs que se quedan bloqueadas). */
    fun analyzeLayers() {
        val ws = webView.settings
        diag("WEBVIEW ${webView.width}x${webView.height}px densidad=${webView.resources.displayMetrics.density} fuente=${webView.resources.configuration.fontScale} " +
            "textZoom=${ws.textZoom} wideViewPort=${ws.useWideViewPort} overview=${ws.loadWithOverviewMode} escala=${webView.scale} " +
            "ua=${ws.userAgentString.take(90)}")
        webView.evaluateJavascript(Js.ANALYZE) { raw ->
            val arr = runCatching { org.json.JSONArray(org.json.JSONTokener(raw).nextValue() as String) }.getOrNull()
            if (arr == null) diag("ANALISIS  sin resultado") else (0 until arr.length()).forEach { diag(arr.getString(it)) }
        }
    }

    // ---- selector de elementos (múltiple, con vista previa) ----
    fun startPicking() {
        pickCount = 0
        previewing = false
        picking = true
        webView.evaluateJavascript(Js.PICKER, null)
        pickMatches = 0
        webView.evaluateJavascript("window.__vooPickScope && window.__vooPickScope($pickSite)", null)
        emit(BrowserEvent("Toca los bloques que quieras ocultar"))
    }

    fun togglePreview() {
        previewing = !previewing
        webView.evaluateJavascript("window.__vooPickPreview && window.__vooPickPreview($previewing)", null)
    }

    /** Sube del último bloque tocado a su contenedor padre (para quitar la fila/sección entera). */
    fun pickParent() {
        webView.evaluateJavascript("window.__vooPickUp ? window.__vooPickUp() : 0") { r -> r?.toIntOrNull()?.let { pickCount = it }; refreshPickMatches() }
    }

    fun pickChild() {
        webView.evaluateJavascript("window.__vooPickDown ? window.__vooPickDown() : 0") { r -> r?.toIntOrNull()?.let { pickCount = it }; refreshPickMatches() }
    }

    fun setPickScope(site: Boolean) {
        pickSite = site
        webView.evaluateJavascript("window.__vooPickScope ? window.__vooPickScope($site) : 0") { r -> r?.toIntOrNull()?.let { pickMatches = it } }
    }

    fun refreshPickMatches() {
        webView.evaluateJavascript("window.__vooPickCount ? window.__vooPickCount() : 0") { r -> r?.toIntOrNull()?.let { pickMatches = it } }
    }

    fun cancelPicking() {
        webView.evaluateJavascript("window.__vooPickStop && window.__vooPickStop(false)", null)
        picking = false; previewing = false; pickCount = 0
    }

    fun confirmPick() {
        val host = siteKey(Uri.parse(url).host) ?: return
        // Se deja aplicado el efecto en la página actual y se guardan los selectores para el futuro.
        webView.evaluateJavascript(
            "window.__vooPickPreview && window.__vooPickPreview(true); window.__vooPickCommit ? window.__vooPickCommit() : '[]'"
        ) { raw ->
            val arr = runCatching { org.json.JSONArray(org.json.JSONTokener(raw).nextValue() as String) }.getOrNull()
            val list = arr?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            if (list.isNotEmpty()) {
                Graph.settings.update { it.copy(hiddenElements = it.hiddenElements + (host to ((it.hiddenElements[host] ?: emptyList()) + list).distinct())) }
            }
            webView.evaluateJavascript("window.__vooPickStop && window.__vooPickStop(true)", null)
            picking = false; previewing = false; pickCount = 0
            emit(BrowserEvent(if (list.size == 1) "Elemento oculto en $host" else "${list.size} elementos ocultos en $host"))
        }
    }

    private var lastPopups = false
    private var lastAds = false
    private var lastHidden: Map<String, List<String>> = emptyMap()
    private var lastUnprot: List<String> = emptyList()

    private fun applySettings(s: AppSettings) {
        val ua = if (s.desktopMode)
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        else defaultUa
        if (webView.settings.userAgentString != ua) {
            webView.settings.userAgentString = ua
            if (hasPage && webView.url != null) webView.reload()
        }
        sniffer.userAgent = ua
        // Modo móvil: la web se maqueta al ancho real de la pantalla (si no, las webs sin viewport salen a ~980 px y
        // todo se ve enano: avisos de cookies, paneles...). Modo escritorio: ancho de escritorio reducido para que quepa.
        webView.settings.useWideViewPort = s.desktopMode
        webView.settings.loadWithOverviewMode = s.desktopMode
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, s.allowThirdPartyCookies)
        if (s.blockPopups == lastPopups && s.blockAds == lastAds && s.hiddenElements == lastHidden && s.unprotectedSites == lastUnprot && scriptHandler != null) return
        lastPopups = s.blockPopups; lastAds = s.blockAds; lastHidden = s.hiddenElements; lastUnprot = s.unprotectedSites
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
        webView.requestFocus() // el teclado y los toques pasan a la web, no se quedan en la barra de dirección
    }

    fun goHome() {
        webView.stopLoading()
        hasPage = false
        pendingUrl = null
        url = ""
        title = ""
        loading = false
        sniffer.reset("")
        updateNav()
        manager.saveTabs()
    }

    fun reloadOrStop() { if (loading) webView.stopLoading() else webView.reload() }

    fun back(): Boolean {
        if (customView != null) { exitFullscreen(); return true }
        if (webView.canGoBack()) { webView.goBack(); return true }
        // Una ventana emergente sin historial se cierra y devuelve a la página que la abrió.
        if (opener != null) { manager.closeTab(this); return true }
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
    fun onResume() { webView.onResume(); loadPending() }
    fun destroy() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); webView.destroy() }

    private fun updateNav() {
        canGoBack = webView.canGoBack() || hasPage
        canGoForward = webView.canGoForward()
    }

    private fun emit(e: BrowserEvent) { manager.events.tryEmit(e) }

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
        fun picked(count: Int) {
            main.post { if (picking) { pickCount = count; refreshPickMatches() } }
        }

        @JavascriptInterface
        fun popupAllowed(): Boolean = popupAllowedNow() || siteAllowsPopups()

        @JavascriptInterface
        fun expect() { scriptPopupUntil = System.currentTimeMillis() + 2000 }

        @JavascriptInterface
        fun popup(url: String) {
            countBlocked()
            emit(BrowserEvent("Ventana emergente bloqueada", "Permitir 1 vez") { allowPopupOnce() })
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
            sniffer.maybeOfferByUrl(u.toString())
            val adByPath = cfg.blockAds && !request.isForMainFrame && !unprotected() &&
                BlockRules.thirdPartyAdPath(Uri.parse(url).host, u.host, u.path)
            if (cfg.blockAds && !unprotected() && (adByPath || blocker.isBlocked(u.host))) {
                countBlocked()
                diag("BLOQUEADO  ${u.host}${u.path.orEmpty().take(60)}")
                // Scripts: respuesta vacía válida (se dispara onload, no onerror) para no romper el código de la web.
                val p = u.path?.lowercase().orEmpty()
                if (p.endsWith(".js") || request.requestHeaders["Accept"]?.contains("script") == true) {
                    return WebResourceResponse("application/javascript", "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))
                }
                return empty
            }
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            val scheme = u.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") return false
                // intent://, market://, tel:, mailto:, esquemas de apps… nunca se abren.
                countBlocked()
                emit(BrowserEvent("Bloqueado: intento de abrir otra app"))
                return true
            }
            if (unprotected()) return false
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
            diagnostics.clear()
            if (picking) { picking = false; previewing = false; pickCount = 0 }
            updateNav()
            if (!docStart) view.evaluateJavascript(script(), null)
        }

        override fun onPageFinished(view: WebView, pageUrl: String) {
            loading = false
            url = pageUrl
            if (cfg.saveHistory && pageUrl.startsWith("http") && !isUserBlocked(Uri.parse(pageUrl).host)) {
                Graph.history.record(pageUrl, view.title.orEmpty())
            }
            updateNav()
            manager.saveTabs()
            if (!docStart) view.evaluateJavascript(script(), null)
        }

        override fun doUpdateVisitedHistory(view: WebView, pageUrl: String, isReload: Boolean) {
            if (pageUrl.startsWith("http")) url = pageUrl
            updateNav()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            diag("RED  ${error.description}  ${request.url}")
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (response.statusCode >= 400) diag("HTTP ${response.statusCode}  ${request.url}")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            emit(BrowserEvent("La página se cerró inesperadamente"))
            goHome()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress / 100f }

        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR || m.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                diag("JS ${m.messageLevel().name.take(4)}  ${m.message()}  (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
            }
            return false
        }

        override fun onReceivedTitle(view: WebView, t: String) {
            title = t
            sniffer.onTitle(t)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // Permitida (una vez) o bloqueo desactivado: ventana real en una pestaña enlazada con la página.
            if (!cfg.blockPopups || unprotected() || popupAllowedNow() || siteAllowsPopups() || System.currentTimeMillis() < scriptPopupUntil) {
                scriptPopupUntil = 0
                val tab = manager.openPopupTab(this@BrowserState)
                if (tab != null) {
                    disarmPopup()
                    (resultMsg.obj as WebView.WebViewTransport).webView = tab.webView
                    resultMsg.sendToTarget()
                    return true
                }
            }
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
                    emit(BrowserEvent("Ventana emergente bloqueada (${host ?: "?"})", "Permitir 1 vez") { allowPopupOnce() })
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

        override fun onCloseWindow(window: WebView) { main.post { manager.closeByWebView(window) } }

        // Los diálogos alert/confirm/prompt normales se dejan pasar; solo se corta el spam (más de 3 en 5 s).
        private val dialogTimes = ArrayDeque<Long>()

        private fun dialogSpam(): Boolean {
            val now = System.currentTimeMillis()
            while (dialogTimes.isNotEmpty() && now - dialogTimes.first() > 5000) dialogTimes.removeFirst()
            dialogTimes.addLast(now)
            return cfg.blockPopups && dialogTimes.size > 3
        }

        override fun onJsAlert(view: WebView, u: String?, message: String?, result: JsResult): Boolean {
            if (!dialogSpam()) return false
            result.cancel(); countBlocked(); return true
        }

        override fun onJsConfirm(view: WebView, u: String?, message: String?, result: JsResult): Boolean {
            if (!dialogSpam()) return false
            result.cancel(); countBlocked(); return true
        }

        override fun onJsPrompt(view: WebView, u: String?, message: String?, d: String?, result: JsPromptResult): Boolean {
            if (!dialogSpam()) return false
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
