package com.example.orcaspatial.p56f38d9d.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.orcaspatial.p56f38d9d.BuildConfig
import com.example.orcaspatial.p56f38d9d.core.BundledWeb
import com.example.orcaspatial.p56f38d9d.core.DownloadDecision
import com.example.orcaspatial.p56f38d9d.core.NavigationDecision
import com.example.orcaspatial.p56f38d9d.core.NavigationPolicy
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import org.json.JSONObject
import java.io.IOException

/**
 * What the Workbench chrome shows about the hosted page. URLs come without query or fragment:
 * a pairing link keeps its credential there, and these states outlive the pairing.
 */
sealed interface PageState {
    data object Idle : PageState
    data class Loading(val url: String, val progress: Int) : PageState
    data class Ready(val url: String, val title: String) : PageState
    data class Failed(val url: String, val description: String) : PageState
    /** The renderer died (OOM or crash); the WebView must be recreated, not reused. */
    data object Crashed : PageState
}

/**
 * Owns one Android WebView that hosts Orca Web.
 *
 * Security posture:
 * - Only [inAppOrigins] may be navigated to in place; everything else opens in the system browser.
 * - The native bridge is registered with [WebViewCompat.addWebMessageListener] for the same
 *   origins only, so iframes from other origins (dev-server previews, docs) cannot reach it.
 * - No file/content access; Orca's own end-to-end pairing crypto stays entirely in the page.
 * - Once Orca Web has paired ([forgetPairingLink]), nothing here loads the pairing link again.
 */
@SuppressLint("SetJavaScriptEnabled")
class WorkbenchWebView(
    context: Context,
    /** Exact origin (`scheme://host:port`) for this tab. */
    private val origin: String,
    private val listener: Listener,
    bridgeScript: String?,
) {
    interface Listener {
        fun onPageState(state: PageState)
        fun onBridgeMessage(message: String, sourceOrigin: String, isMainFrame: Boolean)
        fun onShowFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
        /** The page started a download this version cannot save (made in the page, or not a web URL). */
        fun onUnsupportedDownload() {}
    }

    private val inAppOrigins = setOf(origin)
    private val rules = setOf(stripDefaultPort(origin))
    private val assets = context.assets
    val webView: WebView = WebView(context)
    private var destroyed = false
    /** Credential-free fallback for reload, including on errors. */
    private var lastUrl: String = ""
    private var pairingScript: ScriptHandler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    /** Throwaway WebViews resolving window.open() targets, until they are destroyed. */
    private val popupProbes = HashSet<WebView>()
    /**
     * The current main-frame navigation failed. WebView still reports progress and "finished" for
     * its own error page afterwards; those must not turn the failure back into Loading/Ready.
     */
    private var mainFrameFailed = false

    init {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        configureSettings(webView.settings)
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { url, _, _, _, _ -> onDownload(url) }
        installBridge(bridgeScript)
    }

    private fun configureSettings(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = true
        // Orca Web is a desktop-class app: use the real viewport width, no overview zoom-out.
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.textZoom = 100
        // window.open() is routed through onCreateWindow so links never replace the session.
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.userAgentString = settings.userAgentString + " OrcaSpatial/" + BuildConfig.VERSION_NAME + " PICO-Spatial"
    }

    private fun installBridge(script: String?) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, BRIDGE_OBJECT, rules) {
                    _: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, _: JavaScriptReplyProxy ->
                if (destroyed || !isMainFrame || message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
                val data = message.data ?: return@addWebMessageListener
                listener.onBridgeMessage(data, sourceOrigin.toString(), isMainFrame)
            }
        } else {
            Log.w(TAG, "WebMessageListener unsupported; live agent status is unavailable")
        }
        if (script != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, script, rules)
        }
    }

    fun load(target: WorkbenchTarget) {
        if (destroyed) return
        require(target.origin == origin)
        lastUrl = target.homeUrl
        listener.onPageState(PageState.Loading(lastUrl, 0))
        forgetPairingLink()
        if (target.carriesPairing) {
            // Keep the offer out of the initial request and Android's built-in error page.
            // Present it only to this document before Orca Web parses and erases it.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                val path = JSONObject.quote(lastUrl.toUri().encodedPath)
                val suffix = JSONObject.quote(target.loadUrl.removePrefix(lastUrl))
                pairingScript = WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    "if (window.top === window && location.pathname === $path) " +
                        "{ history.replaceState(null, '', location.pathname + $suffix); }",
                    rules,
                )
            } else {
                listener.onPageState(PageState.Failed(lastUrl, "document_start_unsupported"))
                return
            }
        }
        webView.loadUrl(if (target.carriesPairing) lastUrl else target.loadUrl)
    }

    fun forgetPairingLink() {
        pairingScript?.remove()
        pairingScript = null
    }

    fun reload() {
        if (destroyed) return
        forgetPairingLink()
        val current = webView.url
        when {
            current.isNullOrEmpty() -> if (lastUrl.isNotEmpty()) webView.loadUrl(lastUrl)
            // Orca Web erases the fragment after reading it; if it has not, never submit it again.
            PairingLinks.carriesPairing(current) -> webView.loadUrl(lastUrl)
            else -> webView.reload()
        }
    }

    /** Runs [script] in the page; [onResult] gets its JSON-encoded result (`"null"` for undefined). */
    fun evaluate(script: String, onResult: ((String?) -> Unit)? = null) {
        if (destroyed) return
        webView.evaluateJavascript(script, onResult?.let { callback -> ValueCallback<String> { if (!destroyed) callback(it) } })
    }

    fun destroy() {
        if (destroyed) return
        forgetPairingLink()
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        popupProbes.toList().forEach(::destroyProbe)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    private fun onDownload(url: String) {
        // Only the decision is logged, never the URL.
        when (NavigationPolicy.decideDownload(url, inAppOrigins)) {
            DownloadDecision.SYSTEM -> openExternally(url)
            DownloadDecision.UNSUPPORTED -> {
                Log.i(TAG, "Download made in the page: not supported in this version")
                listener.onUnsupportedDownload()
            }
            DownloadDecision.BLOCK -> {
                Log.w(TAG, "Blocked a download with a disallowed URL")
                listener.onUnsupportedDownload()
            }
        }
    }

    private fun destroyProbe(probe: WebView) {
        if (!popupProbes.remove(probe)) return
        probe.stopLoading()
        probe.destroy()
    }

    private fun openExternally(url: String) {
        val uri = runCatching { url.toUri() }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            webView.context.startActivity(intent)
        } catch (missing: ActivityNotFoundException) {
            Log.w(TAG, "No handler for external link")
        }
    }

    private inner class Client : WebViewClient() {
        // These requests run off the UI thread. The origin remains the real server's origin
        // for WebView storage and the bridge. WebSocket connections go directly to Orca.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (!BuildConfig.BUNDLED_ORCA_WEB || request.method != "GET") return null
            val url = request.url.toString()
            if (!request.isForMainFrame && request.url.encodedPath == "/favicon.ico" && NavigationPolicy.originOf(url) == origin) {
                return WebResourceResponse("image/x-icon", null, 204, "No Content", emptyMap(), null)
            }
            val file = BundledWeb.fileFor(url, origin, request.isForMainFrame) ?: return null
            return try {
                WebResourceResponse(
                    BundledWeb.mimeType(file), null, 200, "OK",
                    mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer"),
                    assets.open("orca-web/$file"),
                )
            } catch (_: IOException) {
                // Never fill in missing client code from the network.
                WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return when (NavigationPolicy.decide(url, inAppOrigins)) {
                NavigationDecision.IN_APP -> false
                NavigationDecision.EXTERNAL -> {
                    openExternally(url)
                    true
                }
                NavigationDecision.BLOCK -> {
                    Log.w(TAG, "Blocked navigation to a disallowed scheme")
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            mainFrameFailed = false
            listener.onPageState(PageState.Loading(withoutSecrets(url), view.progress))
        }

        override fun onPageFinished(view: WebView, url: String) {
            forgetPairingLink()
            if (!mainFrameFailed) listener.onPageState(PageState.Ready(withoutSecrets(url), view.title.orEmpty()))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                mainFrameFailed = true
                listener.onPageState(PageState.Failed(withoutSecrets(request.url.toString()), error.description?.toString().orEmpty()))
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 400) {
                mainFrameFailed = true
                listener.onPageState(
                    PageState.Failed(
                        withoutSecrets(request.url.toString()),
                        "HTTP ${response.statusCode} ${response.reasonPhrase.orEmpty()}".trim(),
                    ),
                )
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.e(TAG, "WebView renderer gone (crashed=${detail.didCrash()})")
            destroy()
            listener.onPageState(PageState.Crashed)
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (newProgress < 100 && !mainFrameFailed) {
                listener.onPageState(PageState.Loading(withoutSecrets(view.url ?: lastUrl), newProgress))
            }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (view.progress >= 100 && !mainFrameFailed) {
                listener.onPageState(PageState.Ready(withoutSecrets(view.url ?: lastUrl), title.orEmpty()))
            }
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            // Page text and socket paths may contain credentials. Never forward the console.
            return true
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = listener.onShowFileChooser(filePathCallback, fileChooserParams)

        /**
         * window.open(): resolve the target URL in a throwaway WebView, then apply the policy. The
         * probe is destroyed after its first navigation, or after [POPUP_PROBE_MILLIS] when the page
         * opens a window without a URL or never navigates it. Destruction is posted: a WebView must
         * not be destroyed inside its own callback.
         */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture || destroyed) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val probe = WebView(view.context)
            popupProbes += probe
            val release = Runnable { destroyProbe(probe) }
            probe.webViewClient = object : WebViewClient() {
                private var resolved = false

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // A probe may share a renderer with its opener. Never reuse a dead WebView.
                    resolved = true
                    mainHandler.removeCallbacks(release)
                    if (popupProbes.remove(view)) view.destroy()
                    return true
                }

                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    if (!resolved) {
                        resolved = true
                        val url = request.url.toString()
                        if (NavigationPolicy.decide(url, inAppOrigins) != NavigationDecision.BLOCK) openExternally(url)
                        mainHandler.removeCallbacks(release)
                        mainHandler.post(release)
                    }
                    return true
                }
            }
            // Not probe.postDelayed: a View that is never attached would hold the runnable forever.
            mainHandler.postDelayed(release, POPUP_PROBE_MILLIS)
            transport.webView = probe
            resultMsg.sendToTarget()
            return true
        }
    }

    companion object {
        const val TAG = "OrcaWorkbench"
        const val BRIDGE_OBJECT = "OrcaSpatialHost"

        /** How long a window.open() probe may wait for its first navigation. */
        const val POPUP_PROBE_MILLIS = 15_000L

        /** [url] without fragment or query, where pairing links keep their credential. */
        fun withoutSecrets(url: String): String = url.substringBefore('#').substringBefore('?')

        /** WebView origin rules reject explicit default ports, so normalize `:80`/`:443` away. */
        fun stripDefaultPort(origin: String): String = when {
            origin.startsWith("http://") && origin.endsWith(":80") -> origin.removeSuffix(":80")
            origin.startsWith("https://") && origin.endsWith(":443") -> origin.removeSuffix(":443")
            else -> origin
        }
    }
}
