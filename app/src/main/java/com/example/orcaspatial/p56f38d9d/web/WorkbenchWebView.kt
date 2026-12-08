package com.example.orcaspatial.p56f38d9d.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.orcaspatial.p56f38d9d.BuildConfig
import com.example.orcaspatial.p56f38d9d.core.NavigationDecision
import com.example.orcaspatial.p56f38d9d.core.NavigationPolicy

/** What the Workbench chrome shows about the hosted page. */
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
 */
@SuppressLint("SetJavaScriptEnabled")
class WorkbenchWebView(
    context: Context,
    /** Exact origins (`scheme://host:port`) the Workbench may display. Fixed for this instance. */
    val inAppOrigins: Set<String>,
    private val listener: Listener,
    bridgeScript: String?,
) {
    interface Listener {
        fun onPageState(state: PageState)
        fun onBridgeMessage(message: String, sourceOrigin: String, isMainFrame: Boolean)
        fun onShowFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    }

    val webView: WebView = WebView(context)
    private var destroyed = false
    private var lastUrl: String = ""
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
        webView.setDownloadListener { url, _, _, _, _ -> openExternally(url) }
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
        if (inAppOrigins.isEmpty()) return
        val rules = inAppOrigins.map { stripDefaultPort(it) }.toSet()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, BRIDGE_OBJECT, rules) {
                    _: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, _: JavaScriptReplyProxy ->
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

    fun load(url: String) {
        if (destroyed) return
        lastUrl = url
        listener.onPageState(PageState.Loading(url, 0))
        webView.loadUrl(url)
    }

    fun reload() {
        if (destroyed) return
        if (webView.url.isNullOrEmpty() && lastUrl.isNotEmpty()) load(lastUrl) else webView.reload()
    }

    fun evaluate(script: String) {
        if (!destroyed) webView.evaluateJavascript(script, null)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    private fun openExternally(url: String) {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            webView.context.startActivity(intent)
        } catch (missing: ActivityNotFoundException) {
            Log.w(TAG, "No handler for external link", missing)
        }
    }

    private inner class Client : WebViewClient() {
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
            listener.onPageState(PageState.Loading(url, view.progress))
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (!mainFrameFailed) listener.onPageState(PageState.Ready(url, view.title.orEmpty()))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                mainFrameFailed = true
                listener.onPageState(PageState.Failed(request.url.toString(), error.description?.toString().orEmpty()))
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 400) {
                mainFrameFailed = true
                listener.onPageState(
                    PageState.Failed(request.url.toString(), "HTTP ${response.statusCode} ${response.reasonPhrase.orEmpty()}".trim()),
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
            if (newProgress < 100 && !mainFrameFailed) listener.onPageState(PageState.Loading(view.url ?: lastUrl, newProgress))
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (view.progress >= 100 && !mainFrameFailed) listener.onPageState(PageState.Ready(view.url ?: lastUrl, title.orEmpty()))
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            if (BuildConfig.DEBUG) {
                // Debug builds only, and never with URL fragments: pairing links carry their secret there.
                Log.d(WEB_CONSOLE_TAG, "${consoleMessage.messageLevel()}: ${redactFragments(consoleMessage.message())}")
            }
            return true
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = listener.onShowFileChooser(filePathCallback, fileChooserParams)

        /** window.open(): resolve the target URL in a throwaway WebView, then apply the policy. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val probe = WebView(view.context)
            probe.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (NavigationPolicy.decide(url, inAppOrigins) != NavigationDecision.BLOCK) openExternally(url)
                    v.destroy()
                    return true
                }
            }
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            transport.webView = probe
            resultMsg.sendToTarget()
            return true
        }
    }

    companion object {
        const val TAG = "OrcaWorkbench"
        const val WEB_CONSOLE_TAG = "OrcaWebConsole"
        const val BRIDGE_OBJECT = "OrcaSpatialHost"

        private val FRAGMENT = Regex("#[^\\s\"'<>]+")

        /** Replaces every `#fragment` in [text]; Orca pairing links keep their credential there. */
        fun redactFragments(text: String): String = FRAGMENT.replace(text, "#…")

        /** WebView origin rules reject explicit default ports, so normalize `:80`/`:443` away. */
        fun stripDefaultPort(origin: String): String = when {
            origin.startsWith("http://") && origin.endsWith(":80") -> origin.removeSuffix(":80")
            origin.startsWith("https://") && origin.endsWith(":443") -> origin.removeSuffix(":443")
            else -> origin
        }
    }
}
