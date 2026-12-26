package app.householdhub

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** The wall display: a full-screen view of the hub running inside this same app. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var picking: ValueCallback<Array<Uri>>? = null
    private val home = "http://localhost:${HubService.PORT}/"
    private var keyboard = 0 // height in the page's own pixels
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Health.stuck(this)) return rescue()
        Health.opening(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        HubService.start(this)

        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false // timers ring on their own
            allowFileAccess = false
            allowContentAccess = false // chosen photos arrive through the file picker
            userAgentString += " HouseholdTablet"
        }
        web.addJavascriptInterface(Screen(), "TabletScreen")
        web.webViewClient = object : WebViewClient() {
            // Only the hub opens here. Everything else goes to a normal browser.
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.scheme == "http" && r.url.host == "localhost" && r.url.port == HubService.PORT) return false
                if (r.isForMainFrame && r.url.scheme == "https") runCatching { startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                return true
            }
            override fun onPageFinished(v: WebView, url: String) = tellKeyboard()
            // The hub can take a moment to start after a reboot.
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) main.postDelayed({ web.loadUrl(home) }, 700)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                picking?.onReceiveValue(null)
                picking = cb
                return runCatching { startActivityForResult(p.createIntent(), 2) }.onFailure { picking = null }.isSuccess
            }
        }
        setContentView(web)
        if (Build.VERSION.SDK_INT >= 30) {
            // The page keeps its full size and lays itself out above the keyboard, so it only needs the height.
            // Older versions shrink the page instead.
            window.setDecorFitsSystemWindows(false)
            web.setOnApplyWindowInsetsListener { _, insets ->
                keyboard = Math.round(insets.getInsets(WindowInsets.Type.ime()).bottom / resources.displayMetrics.density)
                tellKeyboard()
                WindowInsets.CONSUMED
            }
        }
        letThisScreenIn()
        web.loadUrl(home)
        main.postDelayed(::lookAtPage, 3000)
    }

    private var looks = 0

    /** Opening went well once the home page has drawn something. If it never does, the rescue screen takes over. */
    private fun lookAtPage() {
        web.evaluateJavascript("!!document.querySelector('#view')?.childElementCount || location.pathname !== '/'") { drawn ->
            if (drawn == "true") Health.reset(this)
            else if (++looks < 40) main.postDelayed(::lookAtPage, 3000)
            else { Health.failed(this); rescue() }
        }
    }

    private fun rescue() { startActivity(Intent(this, RescueActivity::class.java)); finish() }

    private fun tellKeyboard() {
        if (Build.VERSION.SDK_INT >= 30) web.evaluateJavascript("window.tabletKeyboard?.($keyboard)", null)
    }

    /** All the page can do to the tablet itself: change this app's screen brightness and open Android's settings. */
    private inner class Screen {
        @JavascriptInterface fun setBrightness(level: Double) {
            if (level.isNaN()) return
            runOnUiThread { window.attributes = window.attributes.apply { screenBrightness = level.toFloat().coerceIn(0.1f, 1f) } }
        }
        /** On the wall there is no other way to reach Wi-Fi and the rest. */
        @JavascriptInterface fun openSettings() { runOnUiThread { runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } } }
    }

    /** This screen runs the hub, so it needs no code. It still gets its own key like every other screen. */
    private fun letThisScreenIn() {
        val hub = HubService.hub(this)
        val token = CookieManager.getInstance().getCookie(home)?.split("; ")
            ?.firstOrNull { it.startsWith("${hub.cookieName}=") }?.substringAfter('=')
        if (hub.pairing.deviceFor(token) != null) return
        val (_, fresh) = hub.pairing.trust("This tablet")
        CookieManager.getInstance().setCookie(home, "${hub.cookieName}=$fresh; Path=/; Max-Age=31536000; HttpOnly; SameSite=Strict")
        CookieManager.getInstance().flush()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 2) {
            picking?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data))
            picking = null
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (::web.isInitialized && web.canGoBack()) web.goBack() }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); if (::web.isInitialized) web.destroy(); super.onDestroy() }
}
