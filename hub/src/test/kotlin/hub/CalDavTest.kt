package hub

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.file.Files
import java.time.*
import java.util.Base64
import kotlin.test.*

/** The hub's sync against a small calendar server that behaves like iCloud, faults included. */
class CalDavTest {
    private val zone = ZoneId.of("America/Denver")
    private var clock = LocalDateTime.parse("2026-12-28T09:00").atZone(zone).toInstant().toEpochMilli()
    private val dir = Files.createTempDirectory("caldav").toFile()
    private val store = Store(dir)
    private val xor = object : Vault { override fun lock(plain: ByteArray) = plain.map { (it.toInt() xor 0x5a).toByte() }.toByteArray(); override fun unlock(locked: ByteArray) = lock(locked) }
    private val password = "abcd-efgh-ijkl-mnop"

    private class File(var etag: Int, var text: String)
    private val files = linkedMapOf<String, File>()
    private var tag = 1; private var password2 = password; private var fail = 0; private var cutPut = false; private var refuse = false; private val asked = mutableListOf<String>()
    private fun put(name: String, text: String) { files["/7/calendars/home/$name"] = File(++tag, text) }
    private fun ev(uid: String, title: String, start: String, end: String, vararg more: String) = put("$uid.ics", (listOf("BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:$uid", "SUMMARY:$title",
        "DTSTART;TZID=America/Denver:$start", "DTEND;TZID=America/Denver:$end") + more + listOf("END:VEVENT", "END:VCALENDAR")).joinToString("\r\n", postfix = "\r\n"))

    private val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        intercept(ApplicationCallPipeline.Call) {
            val m = call.request.httpMethod.value; val p = call.request.path(); val body = call.receiveText()
            asked += "$m $p"
            suspend fun multi(vararg r: Pair<String, String>) = call.respondText("<?xml version='1.0'?><multistatus xmlns='DAV:'>" + r.joinToString("") { (h, x) ->
                "<response><href>$h</href><propstat><prop>$x</prop><status>HTTP/1.1 200 OK</status></propstat><propstat><prop><displayname/></prop><status>HTTP/1.1 404 Not Found</status></propstat></response>" } + "</multistatus>", ContentType.Text.Xml, HttpStatusCode.MultiStatus)
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
            val c = "xmlns='urn:ietf:params:xml:ns:caldav'"
            when {
                call.request.headers["Authorization"] != "Basic " + Base64.getEncoder().encodeToString("a@example.com:$password2".toByteArray()) -> call.respond(HttpStatusCode.Unauthorized)
                fail > 0 -> { fail--; call.respond(HttpStatusCode.ServiceUnavailable) }
                "current-user-principal" in body -> multi("/" to "<current-user-principal><href>/7/principal/</href></current-user-principal>")
                "calendar-home-set" in body -> multi(p to "<calendar-home-set $c><href xmlns='DAV:'>/7/calendars/</href></calendar-home-set>")
                "resourcetype" in body -> {
                    fun cal(n: String, comp: String, w: String) = "<displayname>$n</displayname><resourcetype><collection/><calendar $c/></resourcetype><supported-calendar-component-set $c><comp name='$comp'/></supported-calendar-component-set><current-user-privilege-set><privilege><read/></privilege>$w</current-user-privilege-set>"
                    multi("/7/calendars/" to "<resourcetype><collection/></resourcetype>", "/7/calendars/home/" to cal("Household", "VEVENT", "<privilege><write/></privilege>"), "/7/calendars/tasks/" to cal("Reminders", "VTODO", ""), "/7/calendars/hol/" to cal("Holidays", "VEVENT", ""))
                }
                "getctag" in body -> multi(p to "<getctag xmlns='http://calendarserver.org/ns/'>$tag</getctag>")
                "calendar-query" in body -> multi(*files.filterKeys { it.startsWith(p) }.map { it.key to "<getetag>\"${it.value.etag}\"</getetag>" }.toTypedArray())
                "calendar-multiget" in body -> multi(*Regex("href>([^<]+)<").findAll(body).mapNotNull { r -> files[r.groupValues[1]]?.let { r.groupValues[1] to "<getetag>\"${it.etag}\"</getetag><calendar-data $c>${esc(it.text)}</calendar-data>" } }.toList().toTypedArray())
                refuse && (m == "PUT" || m == "DELETE") -> call.respond(HttpStatusCode.Forbidden)
                m == "PUT" || m == "DELETE" -> {
                    val f = files[p]; val want = call.request.headers["If-Match"]
                    if (want == null && f != null || want != null && want != "\"${f?.etag}\"") return@intercept call.respond(HttpStatusCode.PreconditionFailed)
                    if (m == "PUT") files[p] = File(++tag, body) else { files.remove(p); tag++ }
                    if (cutPut) { cutPut = false; call.respond(HttpStatusCode.BadGateway) } else call.respond(HttpStatusCode.NoContent)
                }
                else -> call.respond(HttpStatusCode.NotFound)
            }
        }
    }.start()
    private val port = runBlocking { server.engine.resolvedConnectors().first().port }
    private val dav = CalDav(store, xor, "http://127.0.0.1:$port/".toHttpUrl(), { it.host == "127.0.0.1" }, { zone }, { clock })
    private val sync = CalendarSync(store, dav, { zone }, { clock })

    @AfterTest fun stop() { server.stop(0, 0); dir.deleteRecursively() }

    private fun connect() { sync.signIn("a@example.com", password); assertTrue(sync.choose(dav.calendars().single { it.name == "Household" }.id)) }
    private fun events() = store.all()["events"]?.value?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
    private fun titles() = events().map { it.s("t") }
    private fun save(l: List<JsonObject>) { assertIs<PutResult.Saved>(store.put("events", store.all()["events"]?.rev ?: 0, JsonArray(l))) }
    private fun edit(t: String, vararg to: Pair<String, JsonElement>) = save(events().map { if (it.s("t") == t) JsonObject(it + to) else it })
    private fun new(id: String, t: String) = buildJsonObject { put("id", id); put("day", "2026-12-29"); put("s", 600); put("e", 660); put("t", t); put("p", ""); put("w", "all") }
    private fun later() { clock += 61_000 }

    @Test fun `connects, lists only event calendars and never stores the password in the open`() {
        ev("a", "Dentist", "20261229T090000", "20261229T100000"); connect()
        assertEquals(listOf("Holidays" to false, "Household" to true), dav.calendars().map { it.name to it.writable })
        assertEquals(listOf<String?>("Dentist"), titles())
        val all = dir.walk().filter { it.isFile }.joinToString { it.readText() }
        for (x in listOf(password, "a@example.com", Base64.getEncoder().encodeToString("a@example.com:$password".toByteArray()))) assertFalse(x in all)
        assertFalse(store.all().values.any { "icloud" in it.toString() })
        sync.signOut(); assertFalse(dav.signedIn()); assertEquals(emptyList(), titles()); assertEquals(1, files.size)
    }

    @Test fun `a main password is turned away before anything is sent`() {
        assertFailsWith<IllegalArgumentException> { sync.signIn("a@example.com", "Hunter2!") }; assertEquals(0, asked.size)
        password2 = "wxyz-wxyz-wxyz-wxyz"; assertFailsWith<SignInRefused> { sync.signIn("a@example.com", password) }; assertFalse(dav.signedIn())
    }

    @Test fun `changes go both ways and only changed files are fetched`() {
        ev("a", "Dentist", "20261229T090000", "20261229T100000", "DESCRIPTION:Keep me"); ev("b", "Gym", "20261229T060000", "20261229T070000", "RRULE:FREQ=WEEKLY"); connect()
        assertTrue(titles().count { it == "Gym" } > 100)
        edit("Dentist", "s" to JsonPrimitive(615), "t" to JsonPrimitive("Dentist, Sam")); sync.sync()
        val t = files.getValue("/7/calendars/home/a.ics").text
        for (l in listOf("DESCRIPTION:Keep me", "DTSTART;TZID=America/Denver:20261229T101500", "SUMMARY:Dentist\\, Sam")) assertTrue(l in t, l)
        ev("c", "From phone", "20261230T090000", "20261230T100000"); later(); sync.sync(); assertTrue("From phone" in titles())
        later(); asked.clear(); sync.sync(); assertEquals(1, asked.size)
        save(events().filter { it.s("t") != "Dentist, Sam" }); sync.sync(); clock += CalendarSync.UNDO_MS; sync.sync()
        assertFalse("/7/calendars/home/a.ics" in files); assertEquals(2, files.size)
    }

    private val gym get() = files.getValue("/7/calendars/home/g.ics").text
    private fun days(t: String) = events().filter { it.s("t") == t }.map { "${it.s("day")} ${it.s("s")}-${it.s("e")}" }
    private fun change(day: String, vararg to: Pair<String, JsonElement>) = save(events().map { if (it.s("day") == day) JsonObject(it + to) else it })
    private fun mark(l: Map<String, JsonElement>) { assertIs<PutResult.Saved>(store.put("evdel", store.all()["evdel"]?.rev ?: 0, JsonObject(l))) }
    private fun weekly(vararg more: String) { ev("g", "Gym", "20261229T060000", "20261229T070000", "RRULE:FREQ=WEEKLY;COUNT=8", *more); connect(); assertEquals(8, events().size) }

    @Test fun `one of a series is moved, changed again and deleted`() {
        weekly(); val id = events()[1].s("id")
        assertTrue(events().all { it["ro"] == null && it.s("rep") == "1" })
        change("2027-01-05", "day" to JsonPrimitive("2027-01-06"), "s" to JsonPrimitive(600), "e" to JsonPrimitive(660), "sc" to JsonPrimitive("one")); sync.sync()
        assertTrue("RECURRENCE-ID;TZID=America/Denver:20270105T060000" in gym && "DTSTART;TZID=America/Denver:20270106T100000" in gym, gym)
        assertEquals(8, days("Gym").size); assertEquals("2027-01-06 600-660", days("Gym")[1]); assertEquals(id, events()[1].s("id")); assertTrue(events().none { "sc" in it })
        change("2027-01-06", "t" to JsonPrimitive("Swim")); sync.sync(); assertEquals(listOf("2027-01-06 600-660"), days("Swim")); assertEquals(7, days("Gym").size); assertEquals(id, events()[1].s("id"))
        save(events().filter { it.s("t") != "Swim" }); sync.sync(); assertEquals(7, events().size); clock += CalendarSync.UNDO_MS; sync.sync()
        assertTrue("EXDATE;TZID=America/Denver:20270105T060000" in gym && "Swim" !in gym, gym); assertEquals(7, events().size); later(); sync.sync(); assertEquals(7, events().size)
    }

    @Test fun `a whole series gets a new time, and keeps its days and ids`() {
        ev("g", "Gym", "20261229T060000", "20261229T070000", "RRULE:FREQ=WEEKLY;BYDAY=TU;UNTIL=20270209T130000Z", "EXDATE;TZID=America/Denver:20270112T060000"); connect()
        change("2027-01-05", "day" to JsonPrimitive("2027-01-07"), "s" to JsonPrimitive(720), "e" to JsonPrimitive(780), "sc" to JsonPrimitive("one")); sync.sync()
        val was = days("Gym"); val ids = events().map { it.s("id") }; assertEquals(6, was.size); assertEquals("2027-01-07 720-780", was[1])
        change("2026-12-29", "s" to JsonPrimitive(1080), "e" to JsonPrimitive(1170), "t" to JsonPrimitive("Late gym"), "sc" to JsonPrimitive("all")); sync.sync()
        assertEquals(listOf("2026-12-29", "2027-01-19", "2027-01-26", "2027-02-02", "2027-02-09").map { "$it 1080-1170" }, days("Late gym"))
        assertEquals(listOf("2027-01-07 720-780"), days("Gym")); assertEquals(ids, events().map { it.s("id") })
        // From the one that was moved to another day, the series still keeps its own days.
        change("2027-01-07", "s" to JsonPrimitive(480), "e" to JsonPrimitive(540), "sc" to JsonPrimitive("all")); sync.sync()
        assertEquals(listOf("2026-12-29", "2027-01-07", "2027-01-19", "2027-01-26", "2027-02-02", "2027-02-09").map { "$it 480-540" }, (days("Late gym") + days("Gym")).sorted())
        assertEquals(ids, events().map { it.s("id") }); later(); sync.sync(); assertEquals(6, events().size)
    }

    @Test fun `a deleted series can be undone, and then goes for good`() {
        weekly(); val e = events()[2]; val id = e.s("id")!!; val before = gym
        fun off() { mark(mapOf(id to JsonPrimitive("all"))); save(events().filter { it.s("id") != id }); sync.sync(); assertEquals(0, events().size); assertEquals(before, gym) }
        off(); clock += 5000; sync.sync(); assertEquals(0, events().size); assertEquals("null", sync.brief().s("problem") ?: "null")
        mark(emptyMap()); save(events() + e); sync.sync(); assertEquals(8, events().size); clock += 60_000; sync.sync(); assertEquals(8, events().size); assertEquals(before, gym)
        off(); clock += CalendarSync.UNDO_MS; sync.sync(); assertEquals(0, files.size); assertEquals(JsonObject(emptyMap()), store.all()["evdel"]!!.value)
    }

    @Test fun `a refused series delete brings everything back`() {
        weekly(); val id = events()[2].s("id")!!; mark(mapOf(id to JsonPrimitive("all"))); save(events().filter { it.s("id") != id }); sync.sync()
        refuse = true; clock += CalendarSync.UNDO_MS; sync.sync(); assertEquals(8, events().size); assertTrue("403" in sync.brief().s("problem")!!)
        sync.sync(); assertEquals(8, events().size); assertEquals(1, files.size)
    }

    @Test fun `a tap on refresh asks Apple at once and says how it went`() {
        assertEquals("false", sync.brief().s("connected")); connect(); clock += 5000
        ev("c", "From phone", "20261230T090000", "20261230T100000"); sync.sync(); assertFalse("From phone" in titles())
        clock += 5000; val r = sync.refresh(); assertTrue("From phone" in titles()); assertEquals("$clock", r.s("synced")); assertEquals("true", r.s("connected"))
        asked.clear(); sync.refresh(); assertEquals(0, asked.size)
        clock += 5000; fail = 1; assertTrue("could not be reached" in sync.refresh().s("problem")!!); assertTrue("From phone" in titles())
        assertNull(sync.refresh()["problem"]!!.jsonPrimitive.contentOrNull)
    }

    @Test fun `an edit made while the server is away is kept and sent later`() {
        ev("a", "Dentist", "20261229T090000", "20261229T100000"); connect(); later()
        edit("Dentist", "s" to JsonPrimitive(570)); fail = 1; assertFailsWith<TryLater> { sync.sync() }
        assertEquals("570", events().single().s("s")); sync.sync()
        assertTrue("T093000" in files.values.single().text)
    }

    @Test fun `a new event is not doubled when the answer gets lost`() {
        connect(); save(listOf(new("abc1234", "Vet"))); cutPut = true
        assertFailsWith<TryLater> { sync.sync() }; assertEquals(1, files.size)
        sync.sync(); sync.sync(); assertEquals(1, files.size); assertEquals(listOf<String?>("Vet"), titles()); assertEquals("abc1234", events().single().s("id"))
    }

    @Test fun `someone else's change at the same moment is not overwritten`() {
        ev("a", "Dentist", "20261229T090000", "20261229T100000"); connect()
        edit("Dentist", "s" to JsonPrimitive(570)); ev("a", "Dentist at 5th St", "20261229T090000", "20261229T100000")
        assertFailsWith<TryLater> { sync.sync() }; sync.sync()
        val t = files.values.single().text; assertTrue("SUMMARY:Dentist at 5th St" in t && "T093000" in t)
        assertEquals("Dentist at 5th St" to "570", events().single().let { it.s("t") to it.s("s") })
    }

    @Test fun `a cancelled password stops asking and clears nothing`() {
        ev("a", "Dentist", "20261229T090000", "20261229T100000"); connect(); password2 = "wxyz-wxyz-wxyz-wxyz"; later()
        assertFailsWith<SignInRefused> { sync.sync() }; asked.clear(); assertFailsWith<SignInRefused> { sync.sync() }
        assertEquals(0, asked.size); assertEquals(listOf<String?>("Dentist"), titles())
    }

    @Test fun `the sign-in only ever goes to Apple's calendar servers`() {
        val real = CalDav(store, xor)
        val f = CalDav::class.java.getDeclaredField("trusted").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val ok = f.get(real) as (okhttp3.HttpUrl) -> Boolean
        for (u in listOf("https://caldav.icloud.com/", "https://p42-caldav.icloud.com/7/")) assertTrue(ok(u.toHttpUrl()), u)
        for (u in listOf("http://caldav.icloud.com/", "https://caldav.icloud.com.evil.test/", "https://evilcaldav.icloud.com/", "https://caldav.icloud.com:8443/", "https://www.icloud.com/")) assertFalse(ok(u.toHttpUrl()), u)
    }

    @Test fun `all-day series and series that are too unusual`() {
        put("b.ics", "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:b\r\nSUMMARY:Bins\r\nDTSTART;VALUE=DATE:20261229\r\nDTEND;VALUE=DATE:20261230\r\nRRULE:FREQ=WEEKLY;COUNT=3\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        ev("o", "Odd", "20261229T060000", "20261229T070000", "RRULE:FREQ=WEEKLY;COUNT=2", "EXRULE:FREQ=MONTHLY"); connect()
        fun bins() = files.getValue("/7/calendars/home/b.ics").text
        assertTrue(events().filter { it.s("t") == "Odd" }.all { it.s("ro") == "repeat" && "rep" !in it }); assertEquals("1", events().first { it.s("t") == "Bins" }.s("all"))
        change("2027-01-05", "day" to JsonPrimitive("2027-01-06")); sync.sync()
        assertTrue("RECURRENCE-ID;VALUE=DATE:20270105" in bins() && "DTSTART;VALUE=DATE:20270106" in bins() && "DTEND;VALUE=DATE:20270107" in bins(), bins())
        change("2026-12-29", "t" to JsonPrimitive("Bins out"), "sc" to JsonPrimitive("all")); sync.sync(); assertEquals(2, days("Bins out").size); assertEquals(1, days("Bins").size)
        save(events().filter { it.s("day") != "2027-01-12" }); sync.sync(); clock += CalendarSync.UNDO_MS; sync.sync(); assertTrue("EXDATE;VALUE=DATE:20270112" in bins(), bins())
    }

    /** Set CALDAV_URL to try a real server, such as Radicale, with an empty calendar called Test. */
    @Test fun `a real calendar server`() {
        val url = System.getenv("CALDAV_URL")?.toHttpUrl() ?: return
        val real = CalDav(store, xor, url, { it.host == url.host }, { zone }, { clock }); val s = CalendarSync(store, real, { zone }, { clock })
        s.signIn("a@example.com", password); val id = real.calendars().single { it.name == "Test" }.id; assertTrue(s.choose(id))
        save(events() + new("real1234", "Made here")); s.sync(); assertEquals(listOf<String?>("Made here"), titles())
        edit("Made here", "t" to JsonPrimitive("Renamed; here"), "s" to JsonPrimitive(630)); s.sync()
        val again = CalDav(store, xor, url, { it.host == url.host }, { zone }, { clock })
        fun on() = again.also { it.refresh() }.items(id, clock - 86_400_000L * 30, clock + 86_400_000L * 30)
        assertEquals("Renamed; here", on().single().title); assertEquals("real1234", events().single().s("id"))
        save(emptyList()); s.sync(); clock += CalendarSync.UNDO_MS; s.sync(); assertEquals(0, on().size)
    }
}
