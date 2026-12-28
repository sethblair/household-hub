package hub

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.time.*
import kotlin.test.*

class AroundTest {
    private val home = ZoneId.of("America/Denver")
    private var clock = ZonedDateTime.of(2026, 12, 28, 9, 0, 0, 0, home).toInstant().toEpochMilli()
    private val asked = mutableListOf<String>()
    private fun around(page: (String) -> String) = Around({ clock }, { home }) { asked += it; page(it) }
    private fun JsonObject.items() = this["items"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
    private fun ev(vararg l: String) = "BEGIN:VEVENT\r\n" + l.joinToString("\r\n") + "\r\nEND:VEVENT\r\n"
    private fun cal(vararg e: String) = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + e.joinToString("") + "END:VCALENDAR\r\n"

    @Test fun `reads a library feed from the page people look at`() = runBlocking {
        val a = around { cal(
            ev("UID:1", "DTSTART:20261228T210000Z", "DTEND:20261229T010000Z", "SUMMARY:Games\\, session 1", "LOCATION:Room &amp; hall", "DESCRIPTION:Bring <b>dice</b>.\\nFree.", "CATEGORIES:Teen", "URL:https://x.libcal.com/event/1"),
            ev("UID:2", "DTSTART:20261130T150000Z", "DTEND:20261130T160000Z", "SUMMARY:Long gone"),
            ev("UID:3", "DTSTART;VALUE=DATE:20261227", "DTEND;VALUE=DATE:20261228", "SUMMARY:Yesterday"),
            ev("UID:4", "DTSTART;VALUE=DATE:20261228", "DTEND;VALUE=DATE:20261230", "SUMMARY:Fair", "URL:javascript:alert(1)"),
            ev("UID:5", "DTSTART:20270601T150000Z", "SUMMARY:Far off")) }
        val r = assertNotNull(a.read("https://x.libcal.com/calendar?cid=18&t=d"))
        assertEquals(listOf("https://x.libcal.com/ical_subscribe.php?src=p&cid=18"), asked)
        assertEquals(setOf("Games, session 1", "Fair"), r.items().map { it.s("t") }.toSet())
        val g = r.items().first { it.s("t")!!.startsWith("Games") }
        assertEquals(listOf("Room & hall", "Bring dice .\nFree.", "Teen", "https://x.libcal.com/event/1"), listOf("p", "n", "c", "u").map { g.s(it) })
        assertEquals(Instant.parse("2026-12-28T21:00:00Z").toEpochMilli(), g["s"]!!.jsonPrimitive.long)
        val f = r.items().first { it.s("t") == "Fair" }
        assertEquals(listOf("2026-12-28", "2026-12-29", null), listOf("day", "last", "u").map { f.s(it) })
    }

    private fun closings(list: String) = """<div class="article-content--wrap closings"><div class="closings__updated"> Update 12/28/2026 12:00:13 AM MST </div><div class="closings__listings">$list</div></div>"""

    @Test fun `reads closings, and an empty list is not an error`() = runBlocking {
        var page = closings("""<h4 class="listing__org">Example Public Schools</h4> <p class="listing__notice">2 Hour Delay</p>""")
        val a = around { page }; val u = "https://news.example/closings"
        val r = assertNotNull(a.read(u))
        assertEquals(listOf("closings", "12/28/2026 12:00:13 AM"), listOf(r.s("kind"), r.s("listed")))
        assertEquals("Example Public Schools" to "2 Hour Delay", r.items().single().let { it.s("t") to it.s("n") })
        page = closings(""); a.read(u); assertEquals(1, asked.size, "kept for ten minutes")
        clock += 10 * 60_000L; assertEquals(0, a.read(u)!!.items().size)
        page = "<html>Something else</html>"; clock += 10 * 60_000L
        assertEquals("true", a.read(u)!!.s("old"), "the last good answer, marked")
    }

    @Test fun `an unknown page is an error, and is not asked again at once`() = runBlocking {
        val a = around { "<html>Hello</html>" }
        assertNull(a.read("https://a.example/")); assertNull(a.read("https://a.example/")); assertEquals(1, asked.size)
        assertNull(around { error("offline") }.read("https://c.example/"))
    }

    private fun quick(what: String, f: () -> Unit) { val t = System.nanoTime(); f(); val ms = (System.nanoTime() - t) / 1_000_000; println("$what: $ms ms"); assertTrue(ms < 8000, "$what took $ms ms") }
    private fun titles(vararg e: String) = runBlocking { around { cal(*e) }.read("https://a.example/x.ics")?.items()?.map { it.s("t") } }
    private fun many(n: Int, vararg l: String) = Array(n) { ev("UID:$it", "SUMMARY:x", *l) }

    @Test fun `a hostile feed cannot keep the hub busy`() {
        val good = ev("UID:good", "DTSTART:20261201T170000Z", "RRULE:FREQ=WEEKLY", "SUMMARY:Club")
        for (rule in listOf("FREQ=SECONDLY", "freq=minutely", "FREQ=HOURLY", "FREQ=DAILY;BYHOUR=1,2;BYMINUTE=1,2", "FREQ=YEARLY;BYSECOND=1,2"))
            quick(rule) { assertEquals(setOf<String?>("Club"), titles(good, *many(400, "DTSTART:20261201T170000Z", "RRULE:$rule"))?.toSet(), rule) }
        quick("folded") {
            assertEquals(setOf<String?>("Club"), titles(good, *many(400, "DTSTART:20261201T170000Z", "RR\r\n ULE:FREQ=SEC\r\n ONDLY"))?.toSet())
            assertNull(titles(*many(2000, "DTSTART:20261201T170000Z", "RR\r\n ULE:FREQ=WEEKLY")), "too many, however they are folded")
        }
        quick("old and daily") { assertNull(titles(*many(400, "DTSTART:17000101T170000Z", "RRULE:FREQ=DAILY"))) }
        quick("never") { titles(*many(400, "DTSTART:20261201T170000Z", "RRULE:FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30")) }
        quick("dates") { assertNull(titles(ev("UID:1", "SUMMARY:x", "DTSTART:20261201T170000Z", "RDATE:" + "20261201T170000Z,".repeat(200_000) + "20261201T170000Z", "EXDATE:" + "20261201T170000Z,".repeat(20_000) + "20261201T170000Z", "RDATE:" + "20261202T170000Z,".repeat(300_000) + "20261201T170000Z"))) }
        for (rule in listOf("FREQ=SECONDLY", "FREQ=YEARLY;BYMONTH=3;BYDAY=2SU")) quick("zone $rule") {
            titles("BEGIN:VTIMEZONE\r\nTZID:Odd\r\n" + "BEGIN:STANDARD\r\nDTSTART:00010101T000000\r\nTZOFFSETFROM:-0700\r\nTZOFFSETTO:-0700\r\nRRULE:$rule\r\nEND:STANDARD\r\n".repeat(500) + "END:VTIMEZONE\r\n", *many(5000, "DTSTART;TZID=Odd:20261229T170000"))
        }
    }

    @Test fun `an absurd length is cut to a year`() = runBlocking {
        val i = around { cal(ev("UID:1", "SUMMARY:Timed", "DTSTART:20261228T170000Z", "DURATION:P20000000W"), ev("UID:2", "SUMMARY:Days", "DTSTART;VALUE=DATE:20261228", "DURATION:P20000000W"),
            ev("UID:3", "SUMMARY:Old", "DTSTART:20200101T170000Z", "DURATION:P20000000W"), ev("UID:4", "SUMMARY:Old days", "DTSTART;VALUE=DATE:20200101", "DURATION:P20000000W")) }.read("https://a.example/x.ics")!!.items()
        assertEquals(setOf<String?>("Timed", "Days"), i.map { it.s("t") }.toSet())
        assertEquals(366 * 24 * 3600_000L, i.first { it.s("t") == "Timed" }.let { it["e"]!!.jsonPrimitive.long - it["s"]!!.jsonPrimitive.long })
        assertEquals("2027-12-28", i.first { it.s("t") == "Days" }.s("last"))
    }

    @Test fun `hostile text stays quick`() {
        val t = System.nanoTime()
        Around.plain("<a".repeat(500_000)); Around.plain("&".repeat(500_000)); Around.plain(" ".repeat(500_000)); Around.plain("\n".repeat(500_000))
        assertTrue(System.nanoTime() - t < 3_000_000_000)
        assertEquals("5 < 6 & 7", Around.plain("5 < 6 &amp; 7"))
    }

    @Test fun `webcal addresses are read over https`() = assertEquals("https://a.example/x.ics", Around.address("webcal://a.example/x.ics"))
}
