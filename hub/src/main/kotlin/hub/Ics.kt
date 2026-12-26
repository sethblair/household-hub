package hub

import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.time.*
import java.time.format.DateTimeFormatter

/** One line of a calendar file: a name, its parameters and a value. */
private class Prop(val raw: String) {
    val name: String
    val params: Map<String, String>
    val value: String

    init {
        var i = 0; var quoted = false
        while (i < raw.length && (quoted || raw[i] != ':')) { if (raw[i] == '"') quoted = !quoted; i++ }
        value = raw.drop(i + 1)
        val head = mutableListOf(StringBuilder()); quoted = false
        for (c in raw.take(i)) { if (c == '"') quoted = !quoted; if (c == ';' && !quoted) head += StringBuilder() else head.last().append(c) }
        name = head[0].toString().uppercase()
        params = head.drop(1).associate { it.toString().substringBefore('=').uppercase() to it.toString().substringAfter('=', "").trim('"') }
    }
}

private class Block(val name: String) {
    val props = mutableListOf<Prop>(); val blocks = mutableListOf<Block>()
    fun prop(n: String) = props.firstOrNull { it.name == n }
}

/** A moment in a calendar file. [allDay] ones have a date only. */
private class Moment(val local: LocalDateTime, val zone: Zone, val allDay: Boolean) {
    val millis get() = zone.at(local)
}

private fun interface Zone { fun at(local: LocalDateTime): Long }

/**
 * Reads the parts of iCalendar files that the screens show, and changes single lines of a file while leaving the
 * rest of it exactly as Apple wrote it.
 */
object Ics {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private const val MOST_REPEATS = 50_000

    class Read(val items: List<CalendarItem>, val unreadable: Boolean)

    /** Every occurrence that touches the time between [from] and [to]. */
    fun items(text: String, row: Long, from: Long, to: Long, home: ZoneId): Read {
        val cal = parse(text)
        val events = cal.blocks.filter { it.name == "VEVENT" }
        var bad = false
        val out = mutableListOf<CalendarItem>()
        fun <T> guard(e: Block, what: () -> T): T? = runCatching(what).onFailure { if (e.prop("DTSTART") != null) bad = true }.getOrNull()

        for ((uid, same) in events.groupBy { it.prop("UID")?.value }) {
            val main = same.firstOrNull { it.prop("RECURRENCE-ID") == null }
            val changed = same.filter { it.prop("RECURRENCE-ID") != null }
            val repeats = changed.isNotEmpty() || main?.prop("RRULE") != null || main?.prop("RDATE") != null
            fun add(e: Block, begin: Long, end: Long, allDay: Boolean) {
                if (e.prop("STATUS")?.value.equals("CANCELLED", true)) return
                if (begin >= to || (end <= from && begin < from)) return
                out += CalendarItem(row, uid, e.prop("SUMMARY")?.value?.let(::plain) ?: "", e.prop("LOCATION")?.value?.let(::plain) ?: "",
                    begin, end, allDay, repeats, e.prop("ATTENDEE") != null, e.prop("DESCRIPTION")?.value?.let(::plain) ?: "")
            }
            // An occurrence that was changed on its own replaces the one the rule would give.
            val replaced = changed.mapNotNull { c -> guard(c) { moment(c.prop("RECURRENCE-ID")!!, cal, home).millis } }.toSet()
            for (c in changed) guard(c) { val s = moment(c.prop("DTSTART")!!, cal, home); add(c, s.millis, s.zone.at(end(c, s, cal, home)), s.allDay) }
            if (main != null) guard(main) {
                val s = moment(main.prop("DTSTART")!!, cal, home)
                val stop = end(main, s, cal, home)
                val length = if (s.allDay) null else s.zone.at(stop) - s.millis
                val days = Duration.between(s.local, stop)
                fun one(at: LocalDateTime) { val b = s.zone.at(at); add(main, b, if (length == null) s.zone.at(at.plus(days)) else b + length, s.allDay) }
                if (!repeats) one(s.local) else {
                    val without = main.props.filter { it.name == "EXDATE" }.flatMap { p -> p.value.split(',').map { moment(p, cal, home, it).millis } }.toSet() + replaced
                    val starts = LinkedHashSet<LocalDateTime>()
                    val rule = main.prop("RRULE")
                    if (rule == null) starts += s.local else {
                        val it = rule(rule.value, s).iterator(s.local.asDateTime(s.allDay))
                        var n = 0
                        while (it.hasNext() && n++ < MOST_REPEATS) { val at = it.nextDateTime().asLocal(); if (s.zone.at(at) >= to) break; starts += at }
                    }
                    // Extra dates can be written in another zone, so they are placed by the moment they stand for.
                    val extra = main.props.filter { it.name == "RDATE" }.flatMap { p -> p.value.split(',').map { moment(p, cal, home, it.substringBefore('/')).millis } }
                    val known = starts.mapTo(HashSet()) { s.zone.at(it) }
                    starts.filter { s.zone.at(it) !in without }.forEach(::one)
                    extra.filter { it !in known && it !in without }.distinct().forEach { add(main, it, it + (length ?: days.toMillis()), s.allDay) }
                }
            }
        }
        return Read(out, bad)
    }

    /** A new plain event. Times are written in UTC, which is exact for something that happens once. */
    fun create(uid: String, title: String, place: String, begin: Long, end: Long, now: Long, notes: String = "") = fold(listOfNotNull(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Household hub//EN", "BEGIN:VEVENT", "UID:$uid", "DTSTAMP:${utc(now)}",
        "DTSTART:${utc(begin)}", "DTEND:${utc(end)}", "SUMMARY:${escaped(title)}", place.ifEmpty { null }?.let { "LOCATION:${escaped(it)}" }, notes.ifEmpty { null }?.let { "DESCRIPTION:${escaped(it)}" },
        "END:VEVENT", "END:VCALENDAR"))

    /** Changes only what is not null. Only for a file that holds one event without repeats. */
    fun edit(text: String, title: String?, place: String?, times: Pair<Long, Long>?, now: Long, home: ZoneId, notes: String? = null): String {
        val cal = parse(text)
        val event = cal.blocks.single { it.name == "VEVENT" }
        check(event.prop("RRULE") == null && event.prop("RDATE") == null && event.prop("RECURRENCE-ID") == null)
        val start = event.prop("DTSTART")!!
        check(!moment(start, cal, home).allDay)
        val swap = LinkedHashMap<String, String?>()
        title?.let { swap["SUMMARY"] = "SUMMARY:${escaped(it)}" }
        place?.let { swap["LOCATION"] = if (it.isEmpty()) null else "LOCATION:${escaped(it)}" }
        notes?.let { swap["DESCRIPTION"] = if (it.isEmpty()) null else "DESCRIPTION:${escaped(it)}" }
        times?.let { (b, e) ->
            // Keep the event's own time zone where it is a known one.
            val id = start.params["TZID"]; val zone = id?.let(::known)
            fun at(name: String, t: Long) = if (zone != null) "$name;TZID=${if (id.any { it in ":;," }) "\"$id\"" else id}:${Instant.ofEpochMilli(t).atZone(zone).format(STAMP)}" else "$name:${utc(t)}"
            swap["DTSTART"] = at("DTSTART", b); swap["DTEND"] = at("DTEND", e); swap["DURATION"] = null
        }
        swap["SEQUENCE"] = "SEQUENCE:${(event.prop("SEQUENCE")?.value?.trim()?.toIntOrNull() ?: 0) + 1}"
        swap["DTSTAMP"] = "DTSTAMP:${utc(now)}"
        swap["LAST-MODIFIED"] = "LAST-MODIFIED:${utc(now)}"
        val out = mutableListOf<String>(); val path = ArrayDeque<String>(); val done = HashSet<String>()
        for (l in lines(text)) {
            val p = Prop(l)
            if (p.name == "END" && path.lastOrNull() == "VEVENT") swap.forEach { (k, v) -> if (k !in done && v != null) out += v }
            if (p.name == "END") path.removeLastOrNull()
            if (path.lastOrNull() == "VEVENT" && p.name in swap) { if (done.add(p.name)) swap[p.name]?.let { out += it } } else out += l
            if (p.name == "BEGIN") path.addLast(p.value.uppercase())
        }
        return fold(out)
    }

    private fun lines(text: String) = text.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").split('\n').filter { it.isNotBlank() }

    private fun parse(text: String): Block {
        val stack = ArrayDeque(listOf(Block("")))
        for (l in lines(text)) {
            val p = Prop(l)
            when (p.name) {
                "BEGIN" -> { val b = Block(p.value.trim().uppercase()); stack.last().blocks += b; stack.addLast(b) }
                "END" -> if (stack.size > 1) stack.removeLast()
                else -> stack.last().props += p
            }
        }
        return stack.first().blocks.firstOrNull { it.name == "VCALENDAR" } ?: Block("VCALENDAR")
    }

    private fun moment(p: Prop, cal: Block, home: ZoneId, text: String = p.value): Moment {
        val v = text.trim()
        if (v.length == 8) return Moment(LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(), { it.toInstant(ZoneOffset.UTC).toEpochMilli() }, true)
        val t = LocalDateTime.parse(v.removeSuffix("Z"), STAMP)
        val id = p.params["TZID"]
        val z: Zone = if (v.endsWith("Z")) java(ZoneOffset.UTC) else if (id == null) java(home) else known(id)?.let(::java) ?: described(id, cal)
        return Moment(t, z, false)
    }

    private fun end(e: Block, s: Moment, cal: Block, home: ZoneId): LocalDateTime {
        e.prop("DTEND")?.let { p ->
            val m = moment(p, cal, home)
            if (s.allDay) return maxOf(m.local, s.local.plusDays(1))
            // Told in the start's own clock, so that the length survives different zones for start and end.
            return s.local.plus(Duration.ofMillis(maxOf(0, m.millis - s.millis))).let { if (s.zone.at(it) == m.millis) it else fit(it, s.zone, m.millis) }
        }
        e.prop("DURATION")?.let { p ->
            val m = Regex("([+-]?)P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?").matchEntire(p.value.trim())!!.groupValues
            fun n(i: Int) = m[i].toLongOrNull() ?: 0
            if (m[1] != "-") return s.local.plusDays(n(2) * 7 + n(3)).plusHours(n(4)).plusMinutes(n(5)).plusSeconds(n(6))
        }
        return if (s.allDay) s.local.plusDays(1) else s.local
    }

    /** The clock moved between start and end. */
    private fun fit(guess: LocalDateTime, z: Zone, millis: Long) = guess.plus(Duration.ofMillis(millis - z.at(guess)))

    private fun java(z: ZoneId) = Zone { it.atZone(z).toInstant().toEpochMilli() }

    private fun known(id: String): ZoneId? = runCatching { ZoneId.of(id) }.getOrNull()
        ?: Regex("[A-Za-z]+/[A-Za-z_]+(?:/[A-Za-z_]+)?$").find(id)?.let { runCatching { ZoneId.of(it.value) }.getOrNull() }

    /** Some invitations carry their own description of a time zone instead of a known name. */
    private fun described(id: String, cal: Block): Zone {
        val tz = cal.blocks.first { it.name == "VTIMEZONE" && it.prop("TZID")?.value == id }
        tz.prop("X-LIC-LOCATION")?.value?.let(::known)?.let { return java(it) }
        class Phase(val b: Block) {
            val start = LocalDateTime.parse(b.prop("DTSTART")!!.value.trim(), STAMP)
            val offset = b.prop("TZOFFSETTO")!!.value.trim()
            val seconds = offset.trimStart('+', '-').let { it.take(2).toLong() * 3600 + it.substring(2, 4).toLong() * 60 } * if (offset.startsWith("-")) -1 else 1
            fun last(t: LocalDateTime): LocalDateTime? {
                if (t < start) return null
                val r = b.prop("RRULE") ?: return start
                val it = rule(r.value, Moment(start, java(ZoneOffset.UTC), false)).iterator(start.asDateTime(false))
                var best = start; var n = 0
                while (it.hasNext() && n++ < 2000) { val x = it.nextDateTime().asLocal(); if (x > t) break; best = x }
                return best
            }
        }
        val phases = tz.blocks.map(::Phase); check(phases.isNotEmpty())
        return Zone { t ->
            val p = phases.mapNotNull { p -> p.last(t)?.let { it to p } }.maxByOrNull { it.first }?.second ?: phases.minBy { it.start }
            t.toInstant(ZoneOffset.UTC).toEpochMilli() - p.seconds * 1000
        }
    }

    /** The rule in the event's own clock. An end given in UTC has to be told in that clock too. */
    private fun rule(text: String, s: Moment): RecurrenceRule {
        val v = Regex("UNTIL=(\\d{8})(T\\d{6}Z?)?", RegexOption.IGNORE_CASE).replace(text.trim()) { m ->
            val date = m.groupValues[1]; val time = m.groupValues[2].uppercase()
            if (s.allDay) "UNTIL=$date" else if (time.isEmpty()) "UNTIL=${date}T235959" else if (!time.endsWith("Z")) "UNTIL=$date$time" else {
                val t = LocalDateTime.parse((date + time).removeSuffix("Z"), STAMP)
                "UNTIL=" + fit(t, s.zone, t.toInstant(ZoneOffset.UTC).toEpochMilli()).format(STAMP)
            }
        }
        return RecurrenceRule(v, RecurrenceRule.RfcMode.RFC5545_LAX)
    }

    private fun LocalDateTime.asDateTime(allDay: Boolean) = if (allDay) DateTime(year, monthValue - 1, dayOfMonth) else DateTime(year, monthValue - 1, dayOfMonth, hour, minute, second)
    private fun DateTime.asLocal() = LocalDateTime.of(year, month + 1, dayOfMonth, if (isAllDay) 0 else hours, if (isAllDay) 0 else minutes, if (isAllDay) 0 else seconds)

    private fun utc(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneOffset.UTC).format(STAMP) + "Z"
    private fun escaped(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(Regex("\r\n|\r|\n"), "\\\\n")
    private fun plain(s: String) = buildString {
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) { i++; append(if (s[i] == 'n' || s[i] == 'N') '\n' else s[i]) } else append(s[i])
            i++
        }
    }

    /** Lines may hold 75 bytes. Longer ones go on after a line break and a space. */
    private fun fold(l: List<String>) = l.joinToString("") { line ->
        val out = StringBuilder(); var n = 0; var i = 0
        while (i < line.length) {
            val c = String(Character.toChars(line.codePointAt(i))); val size = c.toByteArray().size
            if (n + size > 74) { out.append("\r\n "); n = 1 }
            out.append(c); n += size; i += c.length
        }
        "$out\r\n"
    }
}
