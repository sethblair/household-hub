package hub

import kotlinx.serialization.json.*
import java.nio.file.Files
import java.time.*
import kotlin.test.*

class CalendarTest {
    private val zone = ZoneId.of("America/Denver")
    private var clock = at("2026-12-28", 9 * 60)
    private val dir = Files.createTempDirectory("calendar").toFile()
    private val store = Store(dir)
    private val phone = Phone()
    private var sync = open()
    private fun open() = CalendarSync(store, phone, { zone }, { clock })

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun at(day: String, minute: Int) = LocalDate.parse(day).atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()

    /** Stands in for Android's calendar store. */
    private inner class Phone : CalendarPort {
        var rows = listOf<Pair<Long, CalendarItem>>()
        var refuse = false; var allow = true; var writes = 0; var n = 100L
        var cals = listOf(CalendarInfo(1, "Household", "icloud", true), CalendarInfo(2, "Work", "icloud", true), CalendarInfo(3, "Holidays", "icloud", false))
        var during: (() -> Unit)? = null
        fun add(uid: String?, title: String, day: String, s: Int, e: Int, cal: Long = 1, f: (CalendarItem) -> CalendarItem = { it }) {
            rows = rows + (cal to f(CalendarItem(n++, uid, title, "", at(day, s), at(day, e))))
        }
        fun get(title: String) = rows.single { it.second.title == title }.second
        private fun write() { if (refuse) error("refused"); writes++ }
        override fun allowed() = allow
        override fun calendars() = cals
        override fun items(calendar: Long, from: Long, to: Long): List<CalendarItem> {
            during?.let { during = null; it() }
            return rows.filter { it.first == calendar && it.second.end > from && it.second.begin < to }.map { it.second }
        }
        override fun insert(calendar: Long, uid: String, title: String, place: String, begin: Long, end: Long, zone: String, notes: String) { write(); rows = rows + (calendar to CalendarItem(n++, uid, title, place, begin, end, notes = notes)) }
        override fun update(calendar: Long, row: Long, title: String?, place: String?, times: Pair<Long, Long>?, notes: String?, which: Which?) { write()
            rows = rows.map { (c, i) -> if (c != calendar || i.row != row) c to i else c to i.copy(title = title ?: i.title, place = place ?: i.place, begin = times?.first ?: i.begin, end = times?.second ?: i.end, notes = notes ?: i.notes) } }
        override fun delete(calendar: Long, row: Long, which: Which?) { write(); rows = rows.filterNot { it.first == calendar && it.second.row == row } }
        override fun onChange(run: () -> Unit) {}
    }

    private fun events() = store.all()["events"]?.value?.jsonArray.orEmpty().map { it.jsonObject }
    private fun event(t: String) = events().single { it["t"]!!.jsonPrimitive.content == t }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
    private fun save(l: List<JsonObject>) { assertIs<PutResult.Saved>(store.put("events", store.all()["events"]?.rev ?: 0, JsonArray(l))) }
    private fun edit(t: String, vararg to: Pair<String, JsonElement>) = save(events().map { if (it.s("t") == t) JsonObject(it + to) else it })
    private fun new(id: String, t: String, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("id" to JsonPrimitive(id), "day" to JsonPrimitive("2026-12-29"),
        "s" to JsonPrimitive(600), "e" to JsonPrimitive(660), "t" to JsonPrimitive(t), "p" to JsonPrimitive(""), "w" to JsonPrimitive("all")) + more)
    private fun drop(t: String) = save(events().filter { it.s("t") != t })
    private fun j(s: String) = JsonPrimitive(s)
    private fun j(n: Int) = JsonPrimitive(n)

    @Test fun `only the chosen calendar is shown, and samples go`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); phone.add("b@apple", "Secret", "2026-12-29", 540, 600, cal = 2)
        save(listOf(new("smp1", "Made up", "sample" to j(1)), new("typed1", "Typed before")))
        assertTrue(sync.choose(1))
        assertEquals(setOf("Dentist", "Typed before"), events().map { it.s("t") }.toSet())
        val d = event("Dentist"); assertEquals(listOf("2026-12-29", "540", "600", "all"), listOf("day", "s", "e", "w").map { d.s(it) }); assertNull(d["ro"])
        // Events typed earlier are not put in the shared calendar until someone says so.
        assertEquals(0, phone.writes); assertEquals(1, sync.status()["local"]!!.jsonPrimitive.int)
        sync.upload(); assertEquals("Typed before", phone.get("Typed before").title); assertEquals(1, phone.rows.count { it.second.title == "Typed before" })
        assertEquals(1, events().count { it.s("t") == "Typed before" }); assertEquals("typed1", event("Typed before").s("id"))
        assertFalse(sync.choose(99))
        sync.choose(null); assertEquals(emptyList(), events()); assertEquals(3, phone.rows.size)
    }

    @Test fun `notes go both ways, and long ones are never cut in Apple's calendar`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600) { it.copy(notes = "Bring card\r\nGate 4\n") }
        phone.add("b@apple", "Call", "2026-12-29", 700, 760) { it.copy(notes = "x".repeat(9000), repeats = true) }
        phone.add("c@apple", "Trip", "2026-12-29", 800, 860) { it.copy(notes = "y".repeat(9000)) }
        sync.choose(1)
        assertEquals("Bring card\nGate 4", event("Dentist").s("n")); assertEquals(500, event("Call").s("n")!!.length)
        // A form gives back the text as it was shown.
        edit("Dentist", "p" to j("Main St")); sync.sync(); assertEquals("Bring card\r\nGate 4\n", phone.get("Dentist").notes)
        edit("Dentist", "n" to j("Gate 5")); edit("Trip", "n" to j("short")); sync.sync()
        assertEquals("Gate 5", phone.get("Dentist").notes); assertEquals(9000, phone.get("Trip").notes.length); assertEquals(4000, event("Trip").s("n")!!.length)
        edit("Dentist", "n" to j("")); save(events() + new("newone", "Lunch", "n" to j("Table for 4"))); sync.sync()
        assertEquals("", phone.get("Dentist").notes); assertNull(event("Dentist")["n"]); assertEquals("Table for 4", event("Lunch").s("n"))
    }

    @Test fun `changes go both ways and only what changed is written`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1)
        edit("Dentist", "s" to j(615), "e" to j(675), "day" to j("2026-12-30"))
        // Apple renames it in the same moment. Both changes survive.
        phone.rows = phone.rows.map { it.first to it.second.copy(title = "Dentist, Sam") }
        sync.sync()
        assertEquals(at("2026-12-30", 615) to at("2026-12-30", 675), phone.get("Dentist, Sam").let { it.begin to it.end }); assertEquals("615", event("Dentist, Sam").s("s"))
        val w = phone.writes; sync.sync(); open().sync(); assertEquals(w, phone.writes)
        phone.rows = emptyList(); sync.sync(); assertEquals(emptyList(), events()); assertEquals(w, phone.writes)
    }

    @Test fun `a new event is added once, even if the app stops half way`() {
        sync.choose(1)
        save(listOf(new("abc1234", "Vet", "w" to j("mia"))))
        val before = store.local("calendar")!!
        sync.sync(); assertEquals("abc1234", event("Vet").s("id")); assertEquals("mia", event("Vet").s("w"))
        store.saveLocal("calendar", before); sync = open(); sync.sync()
        assertEquals(1, phone.rows.size); assertEquals(1, events().size)
    }

    @Test fun `tags stay with the event and never reach Apple`() {
        phone.add("gym@apple", "Gym", "2026-12-29", 420, 480) { it.copy(repeats = true, ruleAt = it.begin) }
        phone.add("gym@apple", "Gym late", "2026-12-31", 480, 540) { it.copy(repeats = true, ruleAt = it.begin) }
        sync.choose(1)
        assertNull(event("Gym")["ro"]); assertEquals("1", event("Gym").s("rep"))
        edit("Gym", "w" to j("sam"), "c" to j("#112233")); sync.sync()
        assertEquals(0, phone.writes); assertEquals("420", event("Gym").s("s"))
        assertEquals("sam", event("Gym late").s("w")); assertEquals("#112233", event("Gym late").s("c"))
        sync.choose(null); sync.choose(1); assertEquals("sam", event("Gym").s("w"))
        edit("Gym", "w" to j("all"), "c" to JsonNull); sync.sync(); assertEquals("all", event("Gym late").s("w")); assertNull(event("Gym")["c"])
    }

    @Test fun `delete waits for undo`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1)
        val e = event("Dentist")
        drop("Dentist"); sync.sync(); assertEquals(0, phone.writes); assertEquals(emptyList(), events())
        clock += 6000; save(listOf(e)); sync.sync(); clock += 60_000; sync.sync(); assertEquals(1, phone.rows.size)
        drop("Dentist"); sync.sync(); clock += CalendarSync.UNDO_MS; sync.sync(); assertEquals(0, phone.rows.size)
        assertEquals(emptyList(), events())
    }

    @Test fun `a screen that loses everything cannot empty the calendar`() {
        repeat(8) { phone.add("e$it@apple", "Event $it", "2026-12-29", 60 * it, 60 * it + 30) }; sync.choose(1)
        save(emptyList()); sync.sync(); clock += 60_000; sync.sync()
        assertEquals(8, phone.rows.size); assertEquals(8, events().size); assertEquals(0, phone.writes)
    }

    @Test fun `starting over with samples does not empty a small calendar`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1)
        save(listOf(new("smp1", "Made up", "sample" to j(1)))); sync.sync(); clock += 60_000; sync.sync()
        assertEquals(1, phone.rows.size); assertEquals(listOf("Dentist"), events().map { it.s("t") }); assertEquals(0, phone.writes)
    }

    @Test fun `a backup never writes to the calendar`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); phone.add("b@apple", "Old", "2026-12-29", 700, 760); sync.choose(1)
        edit("Dentist", "w" to j("sam")); sync.sync()
        val saved = store.all().mapValues { it.value.value }
        phone.rows = phone.rows.filter { it.second.title != "Old" }; phone.add("c@apple", "Newer", "2026-12-29", 800, 860); sync.sync()
        sync.startOver { store.restore(saved) }; sync.sync()
        assertEquals(setOf("Dentist", "Newer"), events().map { it.s("t") }.toSet()); assertEquals("sam", event("Dentist").s("w"))
        clock += 60_000; sync.sync(); assertEquals(0, phone.writes); assertEquals(2, phone.rows.size)
    }

    @Test fun `a refused change is put back, and a refused new event is kept`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1); phone.refuse = true
        edit("Dentist", "s" to j(0)); save(events() + new("new12345", "Lunch")); sync.sync()
        assertEquals("540", event("Dentist").s("s")); assertNotNull(event("Lunch")); assertNotEquals(JsonNull, sync.status()["problem"])
        phone.refuse = false; sync.sync(); assertEquals("Lunch", phone.get("Lunch").title); assertEquals(1, events().count { it.s("t") == "Lunch" })
    }

    @Test fun `overnight, guest and locked events are shown but not written`() {
        fun utc(d: String) = LocalDate.parse(d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        phone.add("h@apple", "Birthday", "2026-12-30", 0, 0) { it.copy(allDay = true, begin = utc("2026-12-30"), end = utc("2026-12-31")) }
        phone.add("t@apple", "Trip", "2026-12-30", 0, 0) { it.copy(allDay = true, begin = utc("2026-12-30"), end = utc("2027-01-02")) }
        phone.add("n@apple", "Party", "2026-12-31", 21 * 60, 25 * 60)
        phone.add("m@apple", "To midnight", "2026-12-31", 22 * 60, 24 * 60)
        phone.add("g@apple", "Meeting", "2026-12-31", 600, 660) { it.copy(guests = true) }
        sync.choose(1)
        fun of(t: String) = events().filter { it.s("t") == t }.map { "${it.s("day")} ${it.s("s")}-${it.s("e")} ${it.s("all")} ${it.s("ro")}" }
        assertEquals(listOf("2026-12-30 0-1440 1 null"), of("Birthday"))
        assertEquals(listOf("2026-12-30", "2026-12-31", "2027-01-01").map { "$it 0-1440 1 days" }, of("Trip"))
        assertEquals(listOf("2026-12-31 1260-1440 null days", "2027-01-01 0-60 null days"), of("Party"))
        assertEquals(listOf("2026-12-31 1320-1440 null null"), of("To midnight"))
        assertEquals(events().size, events().map { it.s("id") }.toSet().size)
        for (t in listOf("Trip", "Party", "Meeting")) edit(t, "t" to j("$t!"), "e" to j(1439))
        edit("To midnight", "e" to j(1439)); sync.sync()
        save(events().filter { it.s("t") !in listOf("Trip", "Meeting") }); sync.sync(); clock += 60_000; sync.sync()
        assertEquals(0, phone.writes); assertEquals(3, of("Trip").size); assertEquals(1, of("Meeting").size)
        // The end of an all-day event is not a time that anyone can change.
        edit("Birthday", "e" to j(1439), "s" to j(5)); sync.sync(); assertEquals(0, phone.writes)
        edit("Birthday", "t" to j("Birthday!"), "day" to j("2027-01-04")); sync.sync()
        assertEquals(utc("2027-01-04") to utc("2027-01-05"), phone.get("Birthday!").let { it.begin to it.end }); assertEquals(listOf("2027-01-04 0-1440 1 null"), of("Birthday!"))
        sync.choose(3); phone.add("x@apple", "Holiday", "2026-12-31", 60, 120, cal = 3); sync.sync(); assertEquals("locked", event("Holiday").s("ro"))
    }

    @Test fun `ids chosen by a stranger cannot reach the page`() {
        phone.add("\"><img src=x>", "Odd", "2026-12-29", 540, 600); phone.add("\"><img src=x>", "Odd twin", "2026-12-29", 540, 600); sync.choose(1)
        assertEquals(2, events().size); events().forEach { assertTrue(Regex("[a-z0-9]+").matches(it.s("id")!!)) }
    }

    @Test fun `a missing calendar or permission changes nothing`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1)
        val cals = phone.cals; phone.cals = emptyList(); sync.sync(); assertEquals(1, events().size); assertNotEquals(JsonNull, sync.status()["problem"])
        phone.cals = cals; phone.allow = false; sync.sync(); assertEquals(1, events().size)
        phone.allow = true; sync.sync(); assertEquals(JsonNull, sync.status()["problem"])
    }

    @Test fun `a tablet without a calendar store still starts`() {
        val none = object : CalendarPort by phone {
            override fun present() = false
            override fun allowed() = false
            override fun onChange(run: () -> Unit) = throw SecurityException("Failed to find provider com.android.calendar")
        }
        val s = CalendarSync(store, none, { zone }, { clock }); s.start()
        assertEquals("false", s.status()["present"].toString()); assertEquals(emptyList(), events())
    }

    @Test fun `a screen saving during a pass is not lost`() {
        phone.add("a@apple", "Dentist", "2026-12-29", 540, 600); sync.choose(1)
        phone.add("b@apple", "From Apple", "2026-12-29", 700, 760)
        phone.during = { save(events() + new("mid12345", "Meanwhile")) }
        sync.sync()
        assertEquals(setOf("Dentist", "From Apple", "Meanwhile"), events().map { it.s("t") }.toSet()); assertEquals(3, phone.rows.size)
    }

    @Test fun `summer time does not move an event`() {
        sync.choose(1); save(listOf(new("dst12345", "Early", "day" to j("2027-03-14"), "s" to j(8 * 60), "e" to j(1440)))); sync.sync()
        val i = phone.get("Early"); assertEquals("08:00", Instant.ofEpochMilli(i.begin).atZone(zone).toLocalTime().toString())
        assertEquals("2027-03-15T00:00", Instant.ofEpochMilli(i.end).atZone(zone).toLocalDateTime().toString()); assertEquals("1440", event("Early").s("e"))
    }
}
