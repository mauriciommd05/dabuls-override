package app.dabul.custos

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * The app's own screen: the same dashboard as the PC extension (bundled files, served at https://custos.local/).
 * It only ever shows the app's own pages; it is not a web browser.
 */
class MainActivity : Activity() {
    private lateinit var wv: WebView
    private val LOCAL = "custos.local"
    private var statusTop = 0

    private fun pushInsets() {
        val css = (statusTop / resources.displayMetrics.density).toInt()
        if (::wv.isInitialized) wv.evaluateJavascript("document.documentElement.style.setProperty('--sat','${css}px')", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Crash.install(this)
        Engine.installedAt(this)
        wv = WebView(this)
        wv.setBackgroundColor(Color.parseColor("#27323A"))
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.addJavascriptInterface(Bridge(this), "CustosBridge")
        val loader = WebViewAssetLoader.Builder().setDomain(LOCAL).addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(wv, Bridge.SHIM, setOf("https://$LOCAL"))
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (r.url.host == LOCAL) loader.shouldInterceptRequest(Uri.parse("https://$LOCAL/web${r.url.path}")) else null
            override fun onPageFinished(v: WebView, url: String) { pushInsets() }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.host == LOCAL) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (_: Exception) { }
                return true
            }
        }
        setContentView(wv)
        // Android draws apps edge-to-edge: tell the page how tall the clock/battery bar is, so the header starts below it
        wv.setOnApplyWindowInsetsListener { v, insets ->
            statusTop = if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.statusBars()).top else insets.systemWindowInsetTop
            pushInsets(); v.onApplyWindowInsets(insets)
        }
        wv.loadUrl("https://$LOCAL/options.html" + if (!Engine.hasPw(this, "adult")) "#setup" else "")
    }

    override fun onResume() { super.onResume(); Setup.enforceDns(this); wv.evaluateJavascript("window.__refreshPhone && window.__refreshPhone()", null) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (wv.canGoBack()) wv.goBack() else super.onBackPressed() }
}
