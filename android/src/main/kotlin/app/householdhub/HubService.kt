package app.householdhub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import hub.CalDav
import hub.House
import hub.Hub
import hub.Store
import hub.TuyaLan
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import java.io.File
import java.io.FileNotFoundException

/** Keeps the hub running while the tablet shows something else, and restarts it after a reboot. */
class HubService : Service() {
    private var server: EmbeddedServer<*, *>? = null
    private var wayBack: WayBack? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("hub", "Household hub", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, "hub").setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle("Household hub is running").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
        // The app keeps failing to open. The rescue screen takes over until a newer version arrives.
        if (Health.stuck(this)) return stopSelf()
        Updates.schedule(this)
        // A tablet that does not allow this must still open the app.
        wayBack = runCatching { WayBack(applicationContext) }.getOrNull()
        Tailnet.watch(this, main)
        server = embeddedServer(CIO, port = PORT, host = "0.0.0.0") { hub(this@HubService).install(this) }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val after = intent?.getStringExtra(AFTER)
        if (after != null) wayBack?.started()
        if (after == RESTART && server != null) Tailnet.afterRestart(this, main)
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        wayBack?.close()
        server?.stop(200, 1000)
        super.onDestroy()
    }

    companion object {
        const val PORT = 8420
        private const val AFTER = "after"
        const val RESTART = "restart"
        const val UPDATE = "update"
        private var shared: Hub? = null

        /** One hub per app, used by both the service and the screen. */
        @Synchronized fun hub(c: Context): Hub = shared ?: c.applicationContext.let { app ->
            File(app.filesDir, "hub").let { dir -> val store = Store(dir); Hub(store, { path ->
                try { app.assets.open("web/$path").use { it.readBytes() } } catch (_: FileNotFoundException) { null }
            }, port = CalDav(store, KeystoreVault()), photosDir = dir, house = House(store, KeystoreVault(), tuya = TuyaLan(listening = { listen(app) })), update = Updates(app)) }.also { shared = it; it.calendar?.start() }
        }

        /** Android drops messages sent to everyone unless an app asks for them. */
        private fun listen(c: Context): AutoCloseable = c.getSystemService(android.net.wifi.WifiManager::class.java).createMulticastLock("smart-life").run {
            setReferenceCounted(false); acquire(); AutoCloseable { release() }
        }

        /** [after] when nobody opened the app: the tablet has just started, or a new version was just installed. The app then comes to the front by itself. */
        fun start(c: Context, after: String? = null) { c.startForegroundService(Intent(c, HubService::class.java).putExtra(AFTER, after)) }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED) HubService.start(c, HubService.RESTART) }
}
