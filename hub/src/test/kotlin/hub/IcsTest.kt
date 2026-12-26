package hub

import java.time.*
import kotlin.test.*

class IcsTest {
    private val denver = ZoneId.of("America/Denver")
    private fun cal(vararg body: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0") + body + "END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    private fun event(vararg l: String) = arrayOf("BEGIN:VEVENT", "UID:u1", *l, "END:VEVENT")
    private fun t(s: String, z: ZoneId = denver) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    private fun read(text: String, from: String = "2026-12-01T00:00", to: String = "2027-12-01T00:00") = Ics.items(text, 7, t(from), t(to), denver)
    private fun starts(text: String, from: String = "2026-12-01T00:00", to: String = "2027-12-01T00:00") = read(text, from, to).also { assertFalse(it.unreadable) }.items.sortedBy { it.begin }
        .map { Instant.ofEpochMilli(it.begin).atZone(if (it.allDay) ZoneOffset.UTC else denver).toLocalDateTime().toString() }

    @Test fun `plain event with folded and escaped text`() {
        val i = read(cal(*event("DTSTART;TZID=America/Denver:20261229T090000", "DTEND;TZID=America/Denver:20261229T100000", "SUMMARY:Dentist\\, Sam\\; bring", "  the \\\\ card\\nand X", "LOCATION:12 Main"))).items.single()
        assertEquals("Dentist, Sam; bring the \\ card\nand X", i.title); assertEquals("12 Main", i.place)
        assertEquals(t("2026-12-29T09:00") to t("2026-12-29T10:00"), i.begin to i.end); assertFalse(i.repeats || i.allDay || i.guests)
    }

    @Test fun `weekly event keeps its clock time across summer time`() = assertEquals(
        listOf("2027-03-08T18:00", "2027-03-15T18:00", "2027-03-22T18:00"),
        starts(cal(*event("DTSTART;TZID=America/Denver:20270308T180000", "DTEND;TZID=America/Denver:20270308T190000", "RRULE:FREQ=WEEKLY;UNTIL=20270323T000000Z"))))

    @Test fun `skipped, moved, cancelled and extra occurrences`() {
        val text = cal(*event("DTSTART;TZID=America/Denver:20261207T090000", "DURATION:PT45M", "RRULE:FREQ=WEEKLY;COUNT=5", "EXDATE;TZID=America/Denver:20261214T090000", "RDATE:20261225T160000Z", "SUMMARY:Class"),
            *event("RECURRENCE-ID;TZID=America/Denver:20261221T090000", "DTSTART;TZID=America/Denver:20261222T110000", "DTEND;TZID=America/Denver:20261222T120000", "SUMMARY:Class moved"),
            *event("RECURRENCE-ID;TZID=America/Denver:20261228T090000", "DTSTART;TZID=America/Denver:20261228T090000", "DTEND;TZID=America/Denver:20261228T100000", "STATUS:CANCELLED"))
        assertEquals(listOf("2026-12-07T09:00", "2026-12-22T11:00", "2026-12-25T09:00", "2027-01-04T09:00"), starts(text))
        assertTrue(read(text).items.all { it.repeats }); assertEquals(45 * 60_000L, read(text).items.minBy { it.begin }.let { it.end - it.begin })
    }

    @Test fun `birthday every year since long ago`() = assertEquals(listOf("2027-02-28T00:00"),
        starts(cal(*event("DTSTART;VALUE=DATE:19800228", "DTEND;VALUE=DATE:19800229", "RRULE:FREQ=YEARLY"))))

    @Test fun `all-day event over three days`() {
        val i = read(cal(*event("DTSTART;VALUE=DATE:20270102", "DTEND;VALUE=DATE:20270105"))).items.single()
        assertTrue(i.allDay); assertEquals(3 * 86_400_000L, i.end - i.begin)
    }

    @Test fun `last weekday rules and overnight events in the window`() {
        assertEquals(listOf("2026-12-31T20:00", "2027-01-29T20:00", "2027-02-26T20:00"), starts(cal(*event("DTSTART;TZID=America/Denver:20261130T200000", "DTEND;TZID=America/Denver:20261130T210000", "RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1")), to = "2027-03-01T00:00"))
        assertEquals(1, read(cal(*event("DTSTART:20261130T200000Z", "DTEND:20261202T200000Z"))).items.size)
    }

    @Test fun `a time zone described in the file`() {
        val tz = arrayOf("BEGIN:VTIMEZONE", "TZID:Mountain Standard Time", "BEGIN:STANDARD", "DTSTART:16010101T020000", "TZOFFSETFROM:-0600", "TZOFFSETTO:-0700", "RRULE:FREQ=YEARLY;BYDAY=1SU;BYMONTH=11", "END:STANDARD",
            "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:-0700", "TZOFFSETTO:-0600", "RRULE:FREQ=YEARLY;BYDAY=2SU;BYMONTH=3", "END:DAYLIGHT", "END:VTIMEZONE")
        fun one(d: String) = starts(cal(*tz, *event("DTSTART;TZID=Mountain Standard Time:$d", "DTEND;TZID=Mountain Standard Time:$d")))
        assertEquals(listOf("2027-01-10T09:00"), one("20270110T090000")); assertEquals(listOf("2027-07-10T09:00"), one("20270710T090000"))
    }

    @Test fun `an event that cannot be read is reported, not guessed`() {
        val r = read(cal(*event("DTSTART;TZID=Nowhere Time:20270110T090000", "SUMMARY:Lost")))
        assertTrue(r.unreadable); assertEquals(emptyList(), r.items)
    }

    @Test fun `an edit leaves every other line alone`() {
        val text = cal("BEGIN:VTIMEZONE", "TZID:Europe/Paris", "BEGIN:STANDARD", "DTSTART:19961027T030000", "TZOFFSETFROM:+0200", "TZOFFSETTO:+0100", "END:STANDARD", "END:VTIMEZONE",
            *event("DTSTART;TZID=Europe/Paris:20261229T170000", "DURATION:PT1H", "SUMMARY;LANGUAGE=en:Call", "DESCRIPTION:Dial 1\\, 2", "X-APPLE-THING;X=\"a:b\":1", "BEGIN:VALARM", "TRIGGER:-PT15M", "ACTION:DISPLAY", "DESCRIPTION:Reminder", "SUMMARY:keep", "END:VALARM", "SEQUENCE:3"))
        val out = Ics.edit(text, "Call, " + "é".repeat(60), null, t("2026-12-30T10:00") to t("2026-12-30T11:30"), 0, denver)
        assertTrue(out.split("\r\n").all { it.toByteArray().size <= 75 })
        val flat = out.replace("\r\n ", "")
        for (l in listOf("DESCRIPTION:Dial 1\\, 2", "X-APPLE-THING;X=\"a:b\":1", "TRIGGER:-PT15M", "SUMMARY:keep", "SEQUENCE:4", "DTSTART;TZID=Europe/Paris:20261230T180000", "DTEND;TZID=Europe/Paris:20261230T193000", "DTSTART:19961027T030000")) assertTrue("$l\r\n" in flat, l)
        assertFalse("DURATION" in flat); assertEquals(1, Regex("\r\nSUMMARY:Call\\\\, ").findAll(flat).count())
        val i = read(out).items.single(); assertEquals("Call, " + "é".repeat(60), i.title); assertEquals(t("2026-12-30T11:30"), i.end)
        val noted = Ics.edit(text, null, null, null, 0, denver, "Gate 4\nBEGIN:VALARM"); assertEquals("Gate 4\nBEGIN:VALARM", read(noted).items.single().notes); assertTrue("DESCRIPTION:Reminder\r\n" in noted)
        assertEquals("", read(Ics.edit(text, null, null, null, 0, denver, "")).items.single().notes); assertEquals("Dial 1, 2", read(text).items.single().notes)
        assertFails { Ics.edit(cal(*event("DTSTART:20261229T170000Z", "RRULE:FREQ=DAILY")), "x", null, null, 0, denver) }
    }

    @Test fun `what is typed cannot add lines to the file`() {
        val out = Ics.create("u", "A\r\nATTENDEE:mailto:x@example.com", "B\nEND:VEVENT", 0, 60_000, 0)
        val i = read(out, "1969-01-01T00:00").items.single(); assertFalse(i.guests); assertEquals("A\nATTENDEE:mailto:x@example.com", i.title); assertEquals("B\nEND:VEVENT", i.place)
    }
}
