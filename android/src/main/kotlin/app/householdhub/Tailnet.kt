package app.householdhub

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.util.Log
import hub.Network

/**
 * The Tailscale app on this same tablet. Without it no phone or computer reaches the hub, and it does not always connect again by
 * itself when the tablet restarts. It has a message for other apps that asks it to connect, which is all that is used here.
 * Nothing is read from it, and it still decides itself whether it is signed in and allowed to connect.
 */
object Tailnet {
    private const val TAG = "Tailnet"
    private const val APP = "com.tailscale.ipn"
    private const val CONNECT = "$APP.CONNECT_VPN"
    private const val LOOK_MS = 10 * 60_000L

    fun installed(c: Context) = opener(c) != null
    fun connected() = Network.ownAddresses().isNotEmpty()

    /** "on", "off", or "none" when the app is not on this tablet. */
    fun state(c: Context) = if (connected()) "on" else if (installed(c)) "off" else "none"

    private fun opener(c: Context) = c.packageManager.getLaunchIntentForPackage(APP)
    fun open(c: Context) = runCatching { c.startActivity(opener(c)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    /** Newer versions have a page without a screen for this. Android lets that one connect even when Tailscale has been idle. */
    private fun quickPage(c: Context) = Intent(CONNECT).setPackage(APP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        .takeIf { c.packageManager.resolveActivity(it, 0) != null }?.let { runCatching { c.startActivity(it) }.isSuccess } ?: false
    private fun message(c: Context) = runCatching { c.sendBroadcast(Intent(CONNECT).setComponent(ComponentName(APP, "$APP.IPNReceiver")).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)) }

    /** Someone asked for it. */
    fun connect(c: Context) { if (!connected() && !quickPage(c)) message(c) }

    /** Remembers that this tablet uses Tailscale, so that one where it was never set up is left alone. */
    fun watch(c: Context, main: Handler) {
        main.post(object : Runnable {
            override fun run() { if (connected()) used(c).edit().putBoolean("used", true).apply() else main.postDelayed(this, LOOK_MS) }
        })
    }

    /** After the tablet has restarted. The quiet way comes first. */
    fun afterRestart(c: Context, main: Handler) {
        if (!used(c).getBoolean("used", false)) return
        fun later(ms: Long, ask: () -> Unit) = main.postDelayed({ if (!connected() && installed(c)) { Log.i(TAG, "asking Tailscale to connect"); ask() } }, ms)
        later(8_000) { message(c) }
        later(35_000) { quickPage(c) }
        later(90_000) { message(c) }
    }

    private fun used(c: Context) = c.getSharedPreferences("tailnet", Context.MODE_PRIVATE)
}
