package app.householdhub

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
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
import android.widget.FrameLayout
import android.widget.TextView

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
                if (r.isForMainFrame && r.url.scheme == "https") openLink(r.url)
                return true
            }
            override fun onPageFinished(v: WebView, url: String) = tellKeyboard()
            // The hub can take a moment to start after a reboot.
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (!r.isForMainFrame) return
                cover()
                main.postDelayed({ web.loadUrl(home) }, 300)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                picking?.onReceiveValue(null)
                picking = cb
                return runCatching { startActivityForResult(p.createIntent(), 2) }.onFailure { picking = null }.isSuccess
            }
        }
        setContentView(FrameLayout(this).apply { addView(web); addView(cover) })
        cover()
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

    private val cover by lazy {
        TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 22f
            isClickable = true // touches must not reach the page underneath
            setTextColor(getColor(R.color.start_text))
            setBackgroundColor(getColor(R.color.start_back))
        }
    }
    private var covered = false
    private val sayWaiting = Runnable { cover.setText(R.string.starting) }
    private val uncover = Runnable(::uncoverWhenDrawn)

    /** Hides the page, and the browser's own error text, until the hub has answered and the page has drawn. */
    private fun cover() {
        if (covered) return
        covered = true
        cover.animate().cancel()
        cover.alpha = 1f
        cover.text = ""
        cover.visibility = View.VISIBLE
        main.postDelayed(sayWaiting, 1500) // a quick start needs no words
        main.postDelayed(uncover, 100)
    }

    private fun uncoverWhenDrawn() {
        main.postDelayed(uncover, 100)
        web.evaluateJavascript(DRAWN) { drawn ->
            if (drawn != "true" || !covered) return@evaluateJavascript
            covered = false
            main.removeCallbacks(uncover)
            main.removeCallbacks(sayWaiting)
            cover.animate().alpha(0f).setDuration(250).withEndAction { cover.visibility = View.GONE }
        }
    }

    /** A browser that knows how shows the page with a close button that leads back here. Others just open it. */
    private fun openLink(url: Uri) {
        val page = Intent(Intent.ACTION_VIEW, url).putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        runCatching { startActivity(page) }
    }

    override fun onStart() { super.onStart(); WayBack.inFront = true }
    override fun onStop() { WayBack.inFront = false; super.onStop() }

    private var looks = 0

    /** Opening went well once the home page has drawn something. If it never does, the rescue screen takes over. */
    private fun lookAtPage() {
        web.evaluateJavascript(DRAWN) { drawn ->
            if (drawn == "true") Health.reset(this)
            else if (++looks < 40) main.postDelayed(::lookAtPage, 3000)
            else { Health.failed(this); rescue() }
        }
    }

    private fun rescue() { startActivity(Intent(this, RescueActivity::class.java)); finish() }

    private fun tellKeyboard() {
        if (Build.VERSION.SDK_INT >= 30) web.evaluateJavascript("window.tabletKeyboard?.($keyboard)", null)
    }

    /** All the page can do to the tablet itself: change this app's screen brightness, open Android's settings, and open Tailscale or ask it to connect. */
    private inner class Screen {
        @JavascriptInterface fun setBrightness(level: Double) {
            if (level.isNaN()) return
            runOnUiThread { window.attributes = window.attributes.apply { screenBrightness = level.toFloat().coerceIn(0.1f, 1f) } }
        }
        /** On the wall there is no other way to reach Wi-Fi and the rest. */
        @JavascriptInterface fun openSettings() { runOnUiThread { runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } } }
        /** Whether the button that leads back from other apps may be shown, and Android's page for allowing it. */
        @JavascriptInterface fun canReturn() = WayBack.allowed(this@MainActivity)
        @JavascriptInterface fun allowReturn() { runOnUiThread { runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }.onFailure { openSettings() } } }
        /** The same for seeing that the tablet's own sleep screen is in front. */
        @JavascriptInterface fun canNotice() = WayBack.allowedToNotice(this@MainActivity)
        @JavascriptInterface fun allowNotice() { runOnUiThread { runCatching { startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }.onFailure { openSettings() } } }
        /** Phones and computers reach this tablet through Tailscale. See [Tailnet]. */
        @JavascriptInterface fun tailscale() = Tailnet.state(this@MainActivity)
        @JavascriptInterface fun connectTailscale() { runOnUiThread { Tailnet.connect(this@MainActivity) } }
        @JavascriptInterface fun openTailscale() { runOnUiThread { Tailnet.open(this@MainActivity) } }
        /** Android's own list, where a person can have it keep Tailscale connected. */
        @JavascriptInterface fun openVpn() { runOnUiThread { runCatching { startActivity(Intent(android.provider.Settings.ACTION_VPN_SETTINGS)) }.onFailure { openSettings() } } }
        /** Android does not let an app switch networks itself, so this opens its own list of them. The extras ask for a button that leads back here. */
        @JavascriptInterface fun openWifi() {
            val list = Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                .putExtra("extra_prefs_show_button_bar", true).putExtra("extra_prefs_set_next_text", "").putExtra("extra_prefs_set_back_text", "Back to the app")
            runOnUiThread { runCatching { startActivity(list) }.onFailure { openSettings() } }
        }
    }

    /** This screen runs the hub, so it needs no code. It still gets its own key like every other screen. */
    private fun letThisScreenIn() {
        val hub = HubService.hub(this)
        val token = CookieManager.getInstance().getCookie(home)?.split("; ")
            ?.firstOrNull { it.startsWith("${hub.cookieName}=") }?.substringAfter('=')
        val fresh = hub.pairing.own(token, "This tablet") ?: return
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
    override fun onBackPressed() {
        if (!::web.isInitialized) return
        // The page first closes whatever lies on top.
        web.evaluateJavascript("window.tabletBack?.()") { closed -> if (closed != "true" && web.canGoBack()) web.goBack() }
    }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); if (::web.isInitialized) web.destroy(); super.onDestroy() }

    private companion object {
        /** True once one of the hub's own pages shows something. The browser's error page is never on localhost. */
        const val DRAWN = "location.host === 'localhost:${HubService.PORT}' && (!!document.querySelector('#view')?.childElementCount || location.pathname !== '/')"
    }
}
