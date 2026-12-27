package hub

import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Locks a secret so that only this device can read it again. */
interface Vault { fun lock(plain: ByteArray): ByteArray; fun unlock(locked: ByteArray): ByteArray }

/** The server could not be reached or had something newer. Nothing is decided; try again later. */
class TryLater(why: String, cause: Throwable? = null) : IOException(why, cause)
/** The server does not take the sign-in any more. */
class SignInRefused : IOException("iCloud did not accept the sign-in. Make a new app-specific password and connect again.")

/**
 * Talks to iCloud's calendar service itself, for devices without a calendar store of their own.
 * The sign-in goes to Apple's calendar servers and nowhere else, and is kept locked by [vault].
 */
class CalDav(
    private val store: Store,
    private val vault: Vault,
    private val root: HttpUrl = "https://caldav.icloud.com/".toHttpUrl(),
    private val trusted: (HttpUrl) -> Boolean = { it.isHttps && it.port == 443 && HOST.matches(it.host) },
    private val home: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis,
) : CalendarPort {
    private class Found(val url: HttpUrl, val info: CalendarInfo)
    private class Kept(val url: HttpUrl, val etag: String, val text: String)

    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    private var found: List<Found>? = null
    private var files: MutableMap<String, Kept>? = null
    private var filesOf = 0L
    private var span = 0L to 0L
    private var stamp: String? = null
    private var checked = 0L
    private var refused = false

    override fun signedIn() = store.local(FILE) != null

    override fun signIn(name: String, password: String) {
        require(PASSWORD.matches(password)) { "That is not an app-specific password. It looks like abcd-efgh-ijkl-mnop. Never type your main Apple password here." }
        require(name.length in 3..200 && name.none { it.isISOControl() || it == ':' }) { "Type the email address of your Apple Account." }
        val auth = Credentials.basic(name.trim(), password, Charsets.UTF_8)
        val list = discover(auth)
        val locked = vault.lock(auth.toByteArray())
        store.saveLocal(FILE, buildJsonObject { put("auth", java.util.Base64.getEncoder().encodeToString(locked)) })
        forget(); found = list
    }

    override fun signOut() { store.dropLocal(FILE); forget() }

    private fun forget() { found = null; files = null; stamp = null; checked = 0; refused = false }

    private fun auth(): String {
        if (refused) throw SignInRefused()
        val b = store.local(FILE)?.get("auth")?.jsonPrimitive?.content ?: throw SignInRefused()
        return runCatching { String(vault.unlock(java.util.Base64.getDecoder().decode(b))) }.getOrElse { throw SignInRefused() }
    }

    override fun calendars() = (found ?: discover(auth()).also { found = it }).map { it.info }

    /** The next look at the calendar asks the server, however recent the last one was. */
    override fun refresh() { checked = 0 }

    override fun items(calendar: Long, from: Long, to: Long): List<CalendarItem> {
        load(calendar, from, to)
        var bad = 0
        val out = files!!.entries.flatMap { (path, f) -> Ics.items(f.text, row(path), from, to, home()).also { if (it.unreadable) bad++ }.items }
        skipped = bad
        return out
    }
    override var skipped = 0; private set

    override fun insert(calendar: Long, uid: String, title: String, place: String, begin: Long, end: Long, zone: String, notes: String) {
        val url = place(calendar).newBuilder().addPathSegment("$uid.ics").build()
        write(Request.Builder().url(url).header("If-None-Match", "*").put(Ics.create(uid, title, place, begin, end, now(), notes).toRequestBody(ICS)))
    }

    override fun update(calendar: Long, row: Long, title: String?, place: String?, times: Pair<Long, Long>?, notes: String?, which: Which?) {
        val f = file(calendar, row)
        write(Request.Builder().url(f.url).header("If-Match", f.etag).put(Ics.edit(f.text, title, place, times, now(), home(), notes, which).toRequestBody(ICS)))
    }

    override fun delete(calendar: Long, row: Long, which: Which?) {
        val f = file(calendar, row)
        check(Ics.items(f.text, row, Long.MIN_VALUE / 4, Long.MAX_VALUE / 4, home()).items.none { it.guests || (it.repeats && which == null) })
        if (which?.all == false) return write(Request.Builder().url(f.url).header("If-Match", f.etag).put(Ics.drop(f.text, which.at, now(), home()).toRequestBody(ICS)))
        write(Request.Builder().url(f.url).header("If-Match", f.etag).delete())
    }

    private fun file(calendar: Long, row: Long): Kept {
        check(filesOf == calendar)
        return files!!.entries.single { row(it.key) == row }.value
    }

    private fun write(r: Request.Builder) {
        checked = 0 // Whatever happens, look again before deciding anything else.
        call(r, auth()).use {
            // Someone else changed it a moment ago. The next pass starts from their version.
            if (it.code == 412 || it.code == 409 || it.code == 404) { stamp = null; throw TryLater("changed on the server") }
            check(it.isSuccessful) { "refused with ${it.code}" }
        }
        stamp = null
    }

    private fun place(calendar: Long) = (found ?: discover(auth()).also { found = it }).firstOrNull { it.info.id == calendar }?.url ?: throw TryLater("no such calendar")

    /** Fetches only the files whose tag changed. */
    private fun load(calendar: Long, from: Long, to: Long) {
        if (filesOf != calendar) { files = null; filesOf = calendar; span = 0L to 0L }
        if (span != from to to) { stamp = null; checked = 0; span = from to to }
        if (files != null && now() - checked < LOOK_MS) return
        val url = place(calendar); val auth = auth()
        val tag = dav("PROPFIND", url, 0, auth, "<d:propfind $NS><d:prop><s:getctag/><d:sync-token/></d:prop></d:propfind>").firstOrNull()?.let { it.text("getctag") ?: it.text("sync-token") }
        if (files != null && tag != null && tag == stamp) { checked = now(); return }
        fun z(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
        val tags = dav("REPORT", url, 1, auth, "<c:calendar-query $NS><d:prop><d:getetag/></d:prop><c:filter><c:comp-filter name=\"VCALENDAR\"><c:comp-filter name=\"VEVENT\">" +
            "<c:time-range start=\"${z(from)}\" end=\"${z(to)}\"/></c:comp-filter></c:comp-filter></c:filter></c:calendar-query>")
            .mapNotNull { r -> r.text("getetag")?.let { r.path to it } }.toMap()
        val had = files.orEmpty()
        val next = LinkedHashMap<String, Kept>()
        tags.forEach { (p, t) -> had[p]?.takeIf { it.etag == t }?.let { next[p] = it } }
        for (some in (tags.keys - next.keys).chunked(50)) {
            dav("REPORT", url, 1, auth, "<c:calendar-multiget $NS><d:prop><d:getetag/><c:calendar-data/></d:prop>${some.joinToString("") { "<d:href>${xml(it)}</d:href>" }}</c:calendar-multiget>").forEach { r ->
                val t = r.text("getetag"); val body = r.text("calendar-data")
                if (t != null && body != null && r.path in tags) next[r.path] = Kept(resolve(url, r.path), t, body)
            }
        }
        // A file that is listed but did not arrive must not look deleted.
        if ((tags.keys - next.keys).isNotEmpty()) throw TryLater("an incomplete answer")
        files = next; stamp = tag; checked = now()
    }

    private fun discover(auth: String): List<Found> {
        fun link(url: HttpUrl, name: String): HttpUrl {
            var at = url
            repeat(4) {
                val r = dav("PROPFIND", at, 0, auth, "<d:propfind $NS><d:prop><${if (name == "calendar-home-set") "c" else "d"}:$name/></d:prop></d:propfind>") { to -> at = to }
                r?.firstNotNullOfOrNull { it.link(name) }?.let { return resolve(at, it) }
                if (r != null) throw TryLater("no $name")
            }
            throw TryLater("too many redirects")
        }
        val home = link(link(root, "current-user-principal"), "calendar-home-set")
        val list = dav("PROPFIND", home, 1, auth, "<d:propfind $NS><d:prop><d:resourcetype/><d:displayname/><c:supported-calendar-component-set/><d:current-user-privilege-set/></d:prop></d:propfind>")
        return list.filter { r -> r.has("resourcetype", "calendar") && (!r.any("supported-calendar-component-set") || r.elements("comp").any { it.getAttribute("name").equals("VEVENT", true) }) }.map { r ->
            val rights = r.elements("privilege").flatMap { p -> p.kids().map { it.localName } }
            val url = resolve(home, r.path).let { if (it.encodedPath.endsWith("/")) it else it.newBuilder().addPathSegment("").build() }
            Found(url, CalendarInfo(row(url.encodedPath), r.text("displayname")?.trim()?.ifEmpty { null } ?: "Untitled", "iCloud", rights.isEmpty() || rights.any { it in WRITE }))
        }.sortedBy { it.info.name.lowercase() }
    }

    /** One answer in a multistatus reply, holding only the properties the server could give. */
    private class Answer(val path: String, val props: List<Element>) {
        fun elements(n: String) = props.flatMap { p -> p.getElementsByTagNameNS("*", n).let { l -> (0 until l.length).map { l.item(it) as Element } } }
        fun any(n: String) = elements(n).isNotEmpty()
        fun has(n: String, kid: String) = elements(n).any { e -> e.kids().any { it.localName == kid } }
        fun text(n: String) = elements(n).firstOrNull()?.textContent?.takeIf { it.isNotBlank() }
        fun link(n: String) = elements(n).firstOrNull()?.kids()?.firstOrNull { it.localName == "href" }?.textContent?.trim()
    }

    private fun dav(method: String, url: HttpUrl, depth: Int, auth: String, body: String): List<Answer> = dav(method, url, depth, auth, body) { throw TryLater("moved") }!!

    private fun dav(method: String, url: HttpUrl, depth: Int, auth: String, body: String, moved: (HttpUrl) -> Unit): List<Answer>? {
        val r = Request.Builder().url(url).header("Depth", "$depth").method(method, ("<?xml version=\"1.0\" encoding=\"utf-8\"?>$body").toRequestBody(XML))
        call(r, auth).use { a ->
            if (a.code in listOf(301, 302, 307, 308)) { moved(resolve(url, a.header("Location") ?: throw TryLater("moved nowhere"))); return null }
            if (a.code != 207) throw TryLater("answer ${a.code}")
            val bytes = try { a.body!!.source().let { s -> s.request(MAX_BYTES + 1); if (s.buffer.size > MAX_BYTES) throw TryLater("too much data"); s.readByteArray() } } catch (e: IOException) { throw e as? TryLater ?: TryLater("cut off", e) }
            return parse(String(bytes))
        }
    }

    private fun call(r: Request.Builder, auth: String): Response {
        val q = r.header("Authorization", auth).header("User-Agent", "HouseholdHub/0.9").build()
        check(trusted(q.url)) { "not an iCloud calendar address" }
        val a = try { http.newCall(q).execute() } catch (e: IOException) { throw TryLater("iCloud could not be reached", e) }
        // Asking again with the same password could lock the account, so stop until someone signs in again.
        if (a.code == 401) { a.close(); if (store.local(FILE) != null) refused = true; throw SignInRefused() }
        if (a.code == 429 || a.code >= 500) { a.close(); throw TryLater("busy, ${a.code}") }
        return a
    }

    private fun resolve(base: HttpUrl, link: String): HttpUrl = (base.resolve(link) ?: throw TryLater("bad address")).also { check(trusted(it)) { "not an iCloud calendar address" } }

    private fun parse(text: String): List<Answer> {
        if (text.contains("<!DOCTYPE", ignoreCase = true)) throw TryLater("unexpected answer")
        val doc = try { DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(text.byteInputStream()) } catch (e: Exception) { throw TryLater("unexpected answer", e) }
        return doc.documentElement.kids().filter { it.localName == "response" }.mapNotNull { r ->
            val path = r.kids().firstOrNull { it.localName == "href" }?.textContent?.trim() ?: return@mapNotNull null
            Answer(if (path.startsWith("http")) path.toHttpUrl().encodedPath else path, r.kids().filter { it.localName == "propstat" && it.kids().any { s -> s.localName == "status" && " 200" in s.textContent } }.flatMap { p -> p.kids().filter { it.localName == "prop" } })
        }
    }

    override fun present() = true
    override fun allowed() = signedIn()
    override fun onChange(run: () -> Unit) {}

    companion object {
        private const val FILE = "icloud"
        private const val LOOK_MS = 60_000L
        private const val MAX_BYTES = 32L * 1024 * 1024
        private const val NS = "xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\" xmlns:s=\"http://calendarserver.org/ns/\""
        private val HOST = Regex("(p\\d{1,4}-)?caldav\\.icloud\\.com")
        private val PASSWORD = Regex("[a-z]{4}(-[a-z]{4}){3}")
        private val WRITE = setOf("write", "write-content", "all")
        private val ICS = "text/calendar; charset=utf-8".toMediaType()
        private val XML = "application/xml; charset=utf-8".toMediaType()

        private fun Element.kids() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
        private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        /** A steady number for a path. */
        private fun row(path: String) = java.nio.ByteBuffer.wrap(java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray())).long and 0x1fffffffffffff
    }
}
