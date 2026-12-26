package app.householdhub

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import hub.Release
import hub.UpdatePort
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Finds a newer version, checks it and hands it to Android to install.
 *
 * This runs in the app and also in a small process of its own, so that a version that cannot open can still be replaced.
 * For that reason it depends on nothing else in the app, and its state lives in a file.
 */
class Updates(private val c: Context) : UpdatePort {
    private val dir = File(c.filesDir, "updates").apply { mkdirs() }
    private val stateFile = File(dir, "state.json")
    private val apk = File(dir, "next.apk")
    private val source = c.getString(R.string.update_source).ifEmpty { null }?.toHttpUrl()
    private val mine: PackageInfo get() = c.packageManager.getPackageInfo(c.packageName, SIGNERS)

    /** One at a time, across both processes. */
    private fun <T> alone(f: () -> T): T = synchronized(LOCK) { RandomAccessFile(File(dir, "lock"), "rw").use { it.channel.lock().use { f() } } }
    private fun state(): JsonObject = runCatching { Json.parseToJsonElement(stateFile.readText()) as JsonObject }.getOrDefault(JsonObject(emptyMap()))
    private fun save(vararg to: Pair<String, JsonElement?>) = synchronized(LOCK) {
        val next = state().toMutableMap()
        to.forEach { (k, v) -> if (v == null) next.remove(k) else next[k] = v }
        val tmp = File(dir, "state.tmp"); tmp.writeText(JsonObject(next).toString()); tmp.renameTo(stateFile)
    }
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0

    private fun ready(s: JsonObject) = s.long("code") > code(mine) && apk.exists()
    private fun installing(s: JsonObject) = System.currentTimeMillis() - s.long("started") in 0..GIVE_UP

    override fun status(): JsonObject = state().let { s ->
        buildJsonObject {
            put("version", mine.versionName); put("source", source != null); put("overnight", s.text("overnight") == "true")
            put("checked", s.long("checked")); put("installing", installing(s)); put("problem", s["problem"] ?: JsonNull)
            if (ready(s)) { put("ready", s.text("name")); put("notes", s.text("notes")) }
        }
    }

    override fun overnight(on: Boolean) { save("overnight" to JsonPrimitive(on)) }

    override fun check() = alone {
        val base = source ?: return@alone
        try {
            val r = Release.read(String(get(base.resolve("latest/download/latest.json")!!, 64 * 1024L) { from -> java.io.ByteArrayOutputStream().also { out -> val b = ByteArray(8192); while (out.size() <= 64 * 1024) { val n = from.read(b); if (n < 0) break; out.write(b, 0, n) } }.toByteArray() }))
            val s = state()
            if (r.code <= code(mine)) apk.delete()
            else if (!(ready(s) && s.long("code") == r.code && s.text("sha") == r.sha256)) {
                val tmp = File(dir, "download.apk")
                get(base.resolve("download/${r.file}")!!, r.size) { copy(it, tmp, r.size) }
                check(sha(tmp) == r.sha256) { "The download did not match its checksum." }
                keep(tmp, r.notes)
            }
            save("checked" to JsonPrimitive(System.currentTimeMillis()), "problem" to null)
        } catch (e: IOException) {
            save("problem" to JsonPrimitive("Updates could not be reached. The tablet tries again later."))
        } catch (e: Exception) {
            Log.w(TAG, "update refused", e)
            save("problem" to JsonPrimitive("The newest version could not be used: ${e.message}"))
        }
    }

    override fun receive(file: InputStream) = alone {
        val tmp = File(dir, "sent.apk")
        try { copy(file, tmp, UpdatePort.MAX_BYTES); keep(tmp, "") } catch (e: IllegalStateException) { throw IllegalArgumentException(e.message) } finally { tmp.delete() }
        start()
    }

    override fun install() = alone { start() }

    /** Android makes these checks again when it installs. Doing them here means a wrong file never gets that far. */
    private fun keep(file: File, notes: String) {
        val it = c.packageManager.getPackageArchiveInfo(file.path, SIGNERS)
        check(it != null && it.packageName == c.packageName) { "That file is not this app." }
        check(signedByUs(it)) { "That file does not carry this app's signature." }
        check(code(it) > code(mine)) { "That is version ${it.versionName}, and this tablet already has ${mine.versionName}." }
        check(file.renameTo(apk)) { "There was no room to keep it." }
        save("code" to JsonPrimitive(code(it)), "name" to JsonPrimitive(it.versionName), "sha" to JsonPrimitive(sha(apk)), "notes" to JsonPrimitive(notes), "problem" to null, "started" to null)
    }

    private fun signedByUs(it: PackageInfo): Boolean {
        // The new file may have moved to a newer key, as long as it can show that ours came before it.
        val ours = mine.signingInfo?.apkContentsSigners.orEmpty().map { s -> s.toCharsString() }.toSet()
        val theirs = it.signingInfo?.let { i -> if (i.hasMultipleSigners()) i.apkContentsSigners else i.signingCertificateHistory }.orEmpty().map { s -> s.toCharsString() }
        return ours.isNotEmpty() && theirs.toSet().containsAll(ours)
    }

    private fun start() {
        val s = state()
        if (!ready(s) || installing(s)) return
        save("started" to JsonPrimitive(System.currentTimeMillis()), "problem" to null)
        try {
            val installer = c.packageManager.packageInstaller
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            p.setAppPackageName(c.packageName); p.setSize(apk.length())
            // Android allows an app to replace itself without asking, and asks anyway where it does not.
            if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            installer.openSession(installer.createSession(p)).use { session ->
                session.openWrite("app", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(c, 1, Intent(c, UpdateReceiver::class.java).setAction(RESULT), flags).intentSender)
            }
        } catch (e: Exception) { Log.w(TAG, "install failed", e); failed("The tablet could not start the installation.") }
    }

    fun failed(why: String) = save("started" to null, "problem" to JsonPrimitive(why))
    fun installed() { apk.delete(); save("started" to null, "problem" to null) }

    /** From the timer. A version that will not open is replaced at once, others only at night if that was chosen. */
    fun tick() {
        check()
        if (Health.stuck(c) || (state().text("overnight") == "true" && LocalTime.now().hour in 2..4)) install()
    }

    private fun code(i: PackageInfo): Long = i.longVersionCode

    private fun copy(from: InputStream, to: File, most: Long) = to.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024); var n = 0L
        while (true) { val k = from.read(buffer); if (k < 0) break; n += k; check(n <= most) { "The file is too big." }; out.write(buffer, 0, k) }
        out.fd.sync()
    }

    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").let { d -> f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; d.digest().joinToString("") { "%02x".format(it) } }

    /** GitHub passes a download on to its own file servers. Nowhere else is followed. */
    private fun <T> get(first: HttpUrl, most: Long, use: (InputStream) -> T): T {
        var at = first
        repeat(5) {
            if (!at.isHttps || !(at.host == "github.com" || at.host.endsWith(".githubusercontent.com"))) throw IOException("unexpected address")
            http.newCall(Request.Builder().url(at).build()).execute().use { a ->
                if (a.isRedirect) { at = a.header("Location")?.let(at::resolve) ?: throw IOException("moved nowhere"); return@repeat }
                if (!a.isSuccessful) throw IOException("answer ${a.code}")
                val body = a.body ?: throw IOException("empty")
                if (body.contentLength() > most) throw IOException("too big")
                return use(body.byteStream())
            }
        }
        throw IOException("too many redirects")
    }

    companion object {
        const val RESULT = "app.householdhub.INSTALL_RESULT"
        private const val TAG = "updates"
        private const val GIVE_UP = 5 * 60_000L
        private val LOCK = Any()
        private val SIGNERS = PackageManager.GET_SIGNING_CERTIFICATES
        private val http by lazy { OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

        fun schedule(c: Context) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(1) == null) jobs.schedule(JobInfo.Builder(1, ComponentName(c, UpdateJob::class.java))
                .setPeriodic(3_600_000).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
        }
    }
}

/** Looks for a new version every hour, in its own process. */
class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Thread { try { Updates(applicationContext).tick() } finally { jobFinished(p, false) } }.start()
        return true
    }
    override fun onStopJob(p: JobParameters) = true
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val updates = Updates(c)
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Health.reset(c); updates.installed(); Updates.schedule(c); HubService.start(c)
            return
        }
        if (i.action != Updates.RESULT) return
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> updates.installed()
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                runCatching { c.startActivity(ask!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { updates.failed("Android wants a yes on the tablet. Tap Install there.") }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.failed("The installation was cancelled on the tablet.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> updates.failed("The tablet has no room for the new version.")
            else -> updates.failed("Android did not install it: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.take(200) ?: "no reason given"}")
        }
    }
}
