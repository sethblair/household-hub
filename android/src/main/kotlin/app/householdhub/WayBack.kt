package app.householdhub

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView

/**
 * On the wall there may be no other way back from a browser or Android's settings. While something else is in front,
 * a small button stays on screen. The app also returns by itself when the display turns on, and after a long while
 * without touches. All of this needs Android's "display over other apps", which a person allows once.
 *
 * Some tablets only turn off their backlight and open a sleep screen of their own, so Android never knows that the display
 * is dark. With "usage access" this app can see that such a screen is in front. It looks at nothing else and keeps nothing.
 * The first look after a start goes back up to 12 hours, because that screen may have been in front since the evening.
 */
class WayBack(private val app: Context) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val windows = app.getSystemService(WindowManager::class.java)
    private val displays = app.getSystemService(DisplayManager::class.java)
    private val ops = app.getSystemService(AppOpsManager::class.java)
    private var button: TextView? = null
    private val settle = Runnable(::look)
    private val rest = Runnable(::rested)
    private val comeBack = Runnable { Log.i(TAG, "after waking: in front $inFront, awake ${awake()}"); if (!inFront && awake()) open() }
    private var slept = false
    private var dark = false
    private var top = ""
    private var readTo = 0L
    private val watch = object : Runnable {
        override fun run() { notice(); main.removeCallbacks(this); if (!inFront) main.postDelayed(this, 1000) }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            Log.i(TAG, "heard ${i.action}")
            if (i.action == Intent.ACTION_SCREEN_OFF) asleep() else woke()
        }
    }
    private val lights = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) notice() }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }
    private val allowance = AppOpsManager.OnOpChangedListener { _, _ -> main.post { if (allowed(app)) { if (!inFront) open() } else hide() } }

    init {
        // Only Android itself can send these two.
        app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        displays.registerDisplayListener(lights, main)
        for (op in listOf(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, AppOpsManager.OPSTR_GET_USAGE_STATS)) ops.startWatchingMode(op, app.packageName, allowance)
        current = this
        // Nothing else may ever say that the app is not in front: after an update, or when Android had closed all of it, only the hub starts.
        moved()
    }

    /** Not every tablet tells its apps when the display turns on. This looks at the display itself. */
    private fun notice() { readTop(); if (!awake()) asleep() else if (slept) woke() }

    /** Which screen is in front, when Android allows this app to know. */
    private fun readTop() {
        if (inFront || !allowedToNotice(app)) { top = ""; return }
        val now = System.currentTimeMillis()
        // The first look goes back further, because a sleep screen may have been in front for hours before the hub started.
        val events = runCatching { app.getSystemService(UsageStatsManager::class.java).queryEvents(if (readTo == 0L) now - FIRST_LOOK_MS else maxOf(readTo, now - 60_000), now + 1000) }.getOrNull() ?: return
        readTo = now
        val e = UsageEvents.Event()
        @Suppress("DEPRECATION")
        while (events.getNextEvent(e)) if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
            top = if (e.packageName == app.packageName) "" else e.className.orEmpty().substringAfterLast('.')
            if (sleepScreen() && e.timeStamp > now - 60_000) slept = true // even when it has already gone again
        }
    }

    private fun asleep() { if (!dark) Log.i(TAG, "display off"); dark = true; slept = true; main.removeCallbacks(comeBack); hide() }

    private fun woke() {
        Log.i(TAG, "display on")
        slept = false; dark = false
        main.removeCallbacks(comeBack)
        // Some tablets open an app of their own a moment after the display turns on, so this looks more than once.
        for (ms in listOf(700L, 2200L, 4000L)) main.postDelayed(comeBack, ms)
        moved()
    }

    /** The tablet has just started, or this app was just updated, which closes it. The tablet's own home app may take a while to settle, so this looks for longer. */
    fun started() { Log.i(TAG, "tablet or new version started"); readTop(); woke(); for (ms in listOf(10_000L, 25_000L)) main.postDelayed(comeBack, ms) }

    /** The app came to the front or left it. Leaving also happens when the display turns off, so this waits a moment. */
    private fun moved() { main.removeCallbacks(settle); main.removeCallbacks(watch); if (inFront) { readTo = System.currentTimeMillis(); top = ""; hide() } else { main.postDelayed(settle, 600); main.post(watch) } }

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
        if (runCatching { windows.addView(b, place) }.isSuccess) button = b
        // Without usage access the display may be dark. Then only touches show that someone was here.
        if (button != null && allowedToNotice(app)) waitForRest()
    }

    private fun awake() = app.getSystemService(PowerManager::class.java).isInteractive && displays.getDisplay(Display.DEFAULT_DISPLAY)?.state != Display.STATE_OFF && !sleepScreen()
    private fun sleepScreen() = top.contains("sleep", ignoreCase = true)
    private fun waitForRest() { main.removeCallbacks(rest); main.postDelayed(rest, REST_MS) }
    private fun rested() { if (inFront) return; if (app.getSystemService(AudioManager::class.java).isMusicActive) waitForRest() else open() }

    private fun hide() {
        main.removeCallbacks(rest)
        button?.let { runCatching { windows.removeView(it) } }
        button = null
    }

    private fun open() {
        if (allowed(app) && !Health.stuck(app)) runCatching { Log.i(TAG, "returning to the app"); app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Log.w(TAG, "could not return", it) }
    }

    override fun close() {
        current = null
        main.removeCallbacksAndMessages(null); hide()
        runCatching { app.unregisterReceiver(screen) }
        displays.unregisterDisplayListener(lights)
        ops.stopWatchingMode(allowance)
    }

    companion object {
        private const val TAG = "WayBack"
        private const val REST_MS = 10 * 60_000L
        private const val FIRST_LOOK_MS = 12 * 3600_000L
        private var current: WayBack? = null
        /** Only the main thread touches this. */
        var inFront = false
            set(value) { field = value; current?.moved() }
        fun allowed(c: Context) = Settings.canDrawOverlays(c)
        @Suppress("DEPRECATION")
        fun allowedToNotice(c: Context) = c.getSystemService(AppOpsManager::class.java).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }
}
