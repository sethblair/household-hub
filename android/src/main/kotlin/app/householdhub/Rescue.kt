package app.householdhub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/** Counts openings that never got as far as showing the home page. */
object Health {
    private const val TOO_MANY = 3
    private fun file(c: Context) = File(c.filesDir, "openings")
    private fun count(c: Context) = runCatching { file(c).readText().toInt() }.getOrDefault(0)

    fun opening(c: Context) = file(c).writeText("${count(c) + 1}")
    fun failed(c: Context) = file(c).writeText("$TOO_MANY")
    fun reset(c: Context) { file(c).delete() }
    fun stuck(c: Context) = count(c) >= TOO_MANY
}

/**
 * Shown when the app keeps failing to open. It runs in a process of its own and uses nothing from the rest of the app,
 * so a broken version can still be replaced from the wall.
 */
class RescueActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var words: TextView
    private val updates by lazy { Updates(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val space = (24 * resources.displayMetrics.density).toInt()
        fun text(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; gravity = Gravity.CENTER; setPadding(space, 0, space, space) }
        fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; textSize = 18f; isAllCaps = false; setPadding(space, space / 2, space, space / 2); setOnClickListener { f() } }
        words = text("Looking for a newer version…", 18f)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(text("The household app could not open", 30f))
            addView(words)
            addView(button("Try to open it again", ::again))
            addView(button("Look for a newer version", ::look))
            addView(button("Wi-Fi settings") { open(Settings.ACTION_WIFI_SETTINGS) })
            addView(button("Tablet settings") { open(Settings.ACTION_SETTINGS) })
        })
        Updates.schedule(this)
        look()
        // It may only have been a bad moment, and there might be nobody at the wall.
        main.postDelayed(::again, 15 * 60_000L)
    }

    private fun again() { Health.reset(this); startActivity(Intent(this, MainActivity::class.java)); finish() }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun open(what: String) { runCatching { startActivity(Intent(what)) }.onFailure { words.text = "This tablet has no such page." } }

    private fun look() {
        words.text = "Looking for a newer version…"
        Thread {
            updates.check(); updates.install()
            val s = updates.status()
            fun t(k: String) = (s[k] as? JsonPrimitive)?.contentOrNull
            main.post { words.text = t("problem") ?: if (t("ready") != null) "Installing version ${t("ready")}…" else "Version ${t("version")} is the newest one so far. This tablet looks again every hour and installs a newer one by itself." }
        }.start()
    }
}
