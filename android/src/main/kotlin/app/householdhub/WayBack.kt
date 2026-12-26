package app.householdhub

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView

/**
 * On the wall there may be no other way back from a browser or Android's settings. While something else is in front,
 * a small button stays on screen. The app also returns by itself when the display turns on, and after a long while
 * without touches. All of this needs Android's "display over other apps", which a person allows once.
 */
class WayBack(private val app: Context) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val windows = app.getSystemService(WindowManager::class.java)
    private val ops = app.getSystemService(AppOpsManager::class.java)
    private var button: TextView? = null
    private val settle = Runnable(::look)
    private val rest = Runnable(::rested)
    private val comeBack = Runnable { if (!inFront && awake()) open() }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            main.removeCallbacks(comeBack)
            if (i.action == Intent.ACTION_SCREEN_OFF) return hide()
            // Some tablets open an app of their own a moment after the display turns on, so this looks more than once.
            for (ms in listOf(700L, 2200L, 4000L)) main.postDelayed(comeBack, ms)
        }
    }
    private val allowance = AppOpsManager.OnOpChangedListener { _, _ -> main.post { if (allowed(app)) { if (!inFront) open() } else hide() } }

    init {
        // Only Android itself can send these two.
        app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, app.packageName, allowance)
        current = this
    }

    /** The app came to the front or left it. Leaving also happens when the display turns off, so this waits a moment. */
    private fun moved() { main.removeCallbacks(settle); if (inFront) hide() else main.postDelayed(settle, 600) }

    private fun look() {
        if (inFront || button != null || !allowed(app) || !awake() || Health.stuck(app)) return
        val dp = app.resources.displayMetrics.density
        val b = TextView(app).apply {
            setText(R.string.back); textSize = 18f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0); minHeight = (56 * dp).toInt()
            background = GradientDrawable().apply { setColor(0xFF111316.toInt()); cornerRadius = 28 * dp; setStroke((2 * dp).toInt(), 0xFFFFFFFF.toInt()) }
            setOnClickListener { open() }
            // Touches elsewhere arrive only as "outside", without a place, which is all that is needed here.
            setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { waitForRest(); true } else false }
        }
        val place = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM or Gravity.START; x = (20 * dp).toInt(); y = (20 * dp).toInt() }
        if (runCatching { windows.addView(b, place) }.isSuccess) { button = b; waitForRest() }
    }

    private fun awake() = app.getSystemService(PowerManager::class.java).isInteractive
    private fun waitForRest() { main.removeCallbacks(rest); main.postDelayed(rest, REST_MS) }
    private fun rested() { if (inFront) return; if (app.getSystemService(AudioManager::class.java).isMusicActive) waitForRest() else open() }

    private fun hide() {
        main.removeCallbacks(rest)
        button?.let { runCatching { windows.removeView(it) } }
        button = null
    }

    private fun open() {
        if (allowed(app) && !Health.stuck(app)) runCatching { app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun close() {
        current = null
        main.removeCallbacksAndMessages(null); hide()
        runCatching { app.unregisterReceiver(screen) }
        ops.stopWatchingMode(allowance)
    }

    companion object {
        private const val REST_MS = 10 * 60_000L
        private var current: WayBack? = null
        /** Only the main thread touches this. */
        var inFront = false
            set(value) { field = value; current?.moved() }
        fun allowed(c: Context) = Settings.canDrawOverlays(c)
    }
}
