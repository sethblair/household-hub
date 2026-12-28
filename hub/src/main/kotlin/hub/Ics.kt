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

    /** On the calendar itself: how much more work a stranger's file may ask for, and the time zones it describes. */
    var steps = Long.MAX_VALUE; var limited = false
    val zones = HashMap<String, Result<Zone>>()
    fun step() { check(steps > 0) { "too much work" }; steps-- }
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
    private const val MOST_REPEATING = 500
    private val REPEATS = setOf("RRULE", "RDATE", "RECURRENCE-ID")

    /** [over] means that [items] stopped early because the file asked for too much. */
    class Read(val items: List<CalendarItem>, val unreadable: Boolean, val over: Boolean = false)

    /** Ordinary rules give at most one time a day. Others can hold millions, which only a hostile or broken file does. */
    private val OFTEN = Regex("FREQ=(SECONDLY|MINUTELY|HOURLY)|BY(HOUR|MINUTE|SECOND)=", RegexOption.IGNORE_CASE)

    /**
     * Every occurrence that touches the time between [from] and [to]. For a file from a stranger, [most] limits the work:
     * the times looked at in the whole file. Rules that repeat within a day are then left out.
     */
    fun items(text: String, row: Long, from: Long, to: Long, home: ZoneId, most: Long? = null): Read {
        val cal = parse(text)
        if (most != null) { cal.steps = most; cal.limited = true }
        val events = cal.blocks.filter { it.name == "VEVENT" }
        var bad = false
        val out = mutableListOf<CalendarItem>()
        fun <T> guard(e: Block, what: () -> T): T? = runCatching(what).onFailure { if (e.prop("DTSTART") != null) bad = true }.getOrNull()

        // Each of these is compared with every event, so their number is limited too. Counted here, after folded lines are joined.
        if (most != null && events.count { e -> e.props.any { it.name in REPEATS } } > MOST_REPEATING) return Read(emptyList(), true, true)
        for ((uid, same) in events.groupBy { it.prop("UID")?.value }) {
            if (most != null && same.any { e -> e.props.any { it.name == "RRULE" && OFTEN.containsMatchIn(it.value) } }) continue
            val main = same.firstOrNull { it.prop("RECURRENCE-ID") == null }
            val changed = same.filter { it.prop("RECURRENCE-ID") != null }
            val repeats = changed.isNotEmpty() || main?.prop("RRULE") != null || main?.prop("RDATE") != null
            val guests = same.any { it.prop("ATTENDEE") != null }; val fixed = repeats && !simple(events)
            fun add(e: Block, begin: Long, end: Long, allDay: Boolean, at: Long = begin) {
                if (e.prop("STATUS")?.value.equals("CANCELLED", true)) return
                if (begin >= to || (end <= from && begin < from)) return
                out += CalendarItem(row, uid, e.prop("SUMMARY")?.value?.let(::plain) ?: "", e.prop("LOCATION")?.value?.let(::plain) ?: "",
                    begin, end, allDay, repeats, guests, e.prop("DESCRIPTION")?.value?.let(::plain) ?: "", if (repeats) at else null, fixed)
            }
            // An occurrence that was changed on its own replaces the one the rule would give.
            val replaced = changed.mapNotNull { c -> guard(c) { moment(c.prop("RECURRENCE-ID")!!, cal, home).millis } }.toSet()
            for (c in changed) guard(c) { val s = moment(c.prop("DTSTART")!!, cal, home); add(c, s.millis, s.zone.at(end(c, s, cal, home)), s.allDay, moment(c.prop("RECURRENCE-ID")!!, cal, home).millis) }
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
                        while (it.hasNext() && n++ < MOST_REPEATS) { cal.step(); val at = it.nextDateTime().asLocal(); if (s.zone.at(at) >= to) break; starts += at }
                    }
                    // Extra dates can be written in another zone, so they are placed by the moment they stand for.
                    val extra = main.props.filter { it.name == "RDATE" }.flatMap { p -> p.value.split(',').map { moment(p, cal, home, it.substringBefore('/')).millis } }
                    val known = starts.mapTo(HashSet()) { s.zone.at(it) }
                    starts.filter { s.zone.at(it) !in without }.forEach(::one)
                    extra.filter { it !in known && it !in without }.distinct().forEach { add(main, it, it + (length ?: days.toMillis()), s.allDay) }
                }
            }
        }
        return Read(out, bad, cal.steps <= 0)
    }

    class About(val url: String?, val categories: String)

    /** Links and categories by event id. The household's own calendar does not use them, but public feeds do. */
    fun about(text: String): Map<String, About> = parse(text).blocks.filter { it.name == "VEVENT" }.mapNotNull { e ->
        e.prop("UID")?.value?.let { it to About(e.prop("URL")?.value?.trim(), e.prop("CATEGORIES")?.value?.let(::plain).orEmpty()) }
    }.toMap()

    /** A new plain event. Times are written in UTC, which is exact for something that happens once. */
    fun create(uid: String, title: String, place: String, begin: Long, end: Long, now: Long, notes: String = "") = fold(listOfNotNull(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Household hub//EN", "BEGIN:VEVENT", "UID:$uid", "DTSTAMP:${utc(now)}",
        "DTSTART:${utc(begin)}", "DTEND:${utc(end)}", "SUMMARY:${escaped(title)}", place.ifEmpty { null }?.let { "LOCATION:${escaped(it)}" }, notes.ifEmpty { null }?.let { "DESCRIPTION:${escaped(it)}" },
        "END:VEVENT", "END:VCALENDAR"))

    /**
     * Changes only what is not null. For a repeating event [which] says if one occurrence or the whole series is meant.
     * One occurrence becomes an entry of its own beside the series, the way Apple's calendar does it.
     */
    fun edit(text: String, title: String?, place: String?, times: Pair<Long, Long>?, now: Long, home: ZoneId, notes: String? = null, which: Which? = null): String {
        val f = Sheet(text, home)
        val words = LinkedHashMap<String, String?>()
        title?.let { words["SUMMARY"] = "SUMMARY:${escaped(it)}" }
        place?.let { words["LOCATION"] = if (it.isEmpty()) null else "LOCATION:${escaped(it)}" }
        notes?.let { words["DESCRIPTION"] = if (it.isEmpty()) null else "DESCRIPTION:${escaped(it)}" }
        fun change(n: Int, more: Map<String, String?>) { f.parts[n] = swap(f.parts[n], words + more + touched(f.events[n], now)) }
        if (which == null) {
            check(f.events.size == 1 && !f.repeats)
            change(0, times?.let { f.span(0, it) }.orEmpty())
            return f.text()
        }
        check(f.changeable)
        val own = f.changed(which.at)
        if (!which.all) {
            if (own != null) change(own, times?.let { f.span(own, it) }.orEmpty())
            else {
                val copy = swap(f.parts[f.main], words + f.span(f.main, times ?: f.length(which.at)) + touched(f.events[f.main], now) +
                    mapOf("RRULE" to null, "RDATE" to null, "EXDATE" to null, "EXRULE" to null, "RECURRENCE-ID" to f.at("RECURRENCE-ID", which.at)))
                f.parts.add(copy)
            }
            return f.text()
        }
        if (times == null) change(f.main, emptyMap()) else {
            check(!f.start.allDay)
            val rule = f.events[f.main].prop("RRULE")?.value.orEmpty().uppercase()
            check(listOf("BYHOUR", "BYMINUTE", "BYSECOND").none { it in rule })
            fun wall(t: Long) = Instant.ofEpochMilli(t).atZone(home).toLocalDateTime()
            // Only the time of day changes, also when this one was moved to another day before.
            val by = Duration.between(wall(which.at).toLocalTime(), wall(times.first).toLocalTime())
            val from = f.start.local.plus(by)
            // On another day in the event's own time zone the rule would put it on the wrong weekday.
            check(from.toLocalDate() == f.start.local.toLocalDate() || "BY" !in rule)
            val head = f.events[f.main].prop("DTSTART")!!
            val z = if (head.value.trim().endsWith("Z")) "Z" else ""
            fun write(name: String, t: LocalDateTime) = name + head.raw.dropLast(head.value.length + 1).drop("DTSTART".length) + ":" + t.format(STAMP) + z
            // Every date that points at an occurrence moves along with it.
            f.parts[f.main] = f.parts[f.main].map { l -> Prop(l).let { if (it.name == "EXDATE" || it.name == "RDATE") shift(it, by) else if (it.name == "RRULE") until(l, by) else l } }.toMutableList()
            for (n in f.parts.indices) if (n != f.main) f.parts[n] = f.parts[n].map { l -> Prop(l).let { if (it.name == "RECURRENCE-ID") shift(it, by) else l } }.toMutableList()
            change(f.main, mapOf("DTSTART" to write("DTSTART", from), "DTEND" to write("DTEND", from.plus(Duration.between(wall(times.first), wall(times.second)))), "DURATION" to null))
        }
        if (own != null) change(own, times?.let { f.span(own, it) }.orEmpty())
        return f.text()
    }

    /** Takes one occurrence out of a repeating event. */
    fun drop(text: String, at: Long, now: Long, home: ZoneId): String {
        val f = Sheet(text, home); check(f.changeable)
        val main = swap(f.parts[f.main], touched(f.events[f.main], now))
        main.add(main.size - 1, f.at("EXDATE", at))
        f.parts[f.main] = main
        f.changed(at)?.let { f.parts.removeAt(it) }
        return f.text()
    }

    /** A calendar file cut into its events, so that one can be changed while every other line stays as it is. */
    private class Sheet(text: String, private val home: ZoneId) {
        private val before = mutableListOf<String>(); private val after = mutableListOf<String>()
        val parts = mutableListOf<MutableList<String>>()
        private val cal = parse(text)
        val events = cal.blocks.filter { it.name == "VEVENT" }

        init {
            var part: MutableList<String>? = null
            for (l in lines(text)) {
                val p = Prop(l); val v = p.value.trim().uppercase()
                if (part == null && p.name == "BEGIN" && v == "VEVENT") part = mutableListOf<String>().also { parts += it }
                (part ?: if (parts.isEmpty()) before else after) += l
                if (p.name == "END" && v == "VEVENT") part = null
            }
            check(parts.isNotEmpty() && parts.size == events.size)
        }

        val main = events.indexOfFirst { it.prop("RECURRENCE-ID") == null }
        val repeats = events.any { e -> listOf("RRULE", "RDATE", "RECURRENCE-ID").any { e.prop(it) != null } }
        val changeable = simple(events)
        val start by lazy { moment(events[main].prop("DTSTART")!!, cal, home) }

        fun changed(at: Long): Int? = events.indexOfFirst { e -> e.prop("RECURRENCE-ID")?.let { moment(it, cal, home).millis } == at }.takeIf { it >= 0 }

        /** Writes a moment the way the series writes its start, in its own time zone where that is a known one. */
        fun at(name: String, t: Long, like: Prop = events[main].prop("DTSTART")!!): String {
            if (moment(like, cal, home).allDay) return "$name;VALUE=DATE:" + Instant.ofEpochMilli(t).atZone(ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE).take(8)
            val id = like.params["TZID"]; val zone = id?.let(::known) ?: return "$name:${utc(t)}"
            return "$name;TZID=${if (id.any { it in ":;," }) "\"$id\"" else id}:${Instant.ofEpochMilli(t).atZone(zone).format(STAMP)}"
        }

        fun span(n: Int, times: Pair<Long, Long>): Map<String, String?> {
            val like = events[n].prop("DTSTART")!!
            return mapOf("DTSTART" to at("DTSTART", times.first, like), "DTEND" to at("DTEND", times.second, like), "DURATION" to null)
        }

        /** Start and end of the occurrence that the rule puts at [at]. */
        fun length(at: Long): Pair<Long, Long> = at to at + start.zone.at(end(events[main], start, cal, home)) - start.millis

        fun text() = fold(before + parts.flatten() + after)
    }

    /** One series with a plain start, and nothing that means "this one and all after it". */
    private fun simple(events: List<Block>): Boolean {
        val main = events.filter { it.prop("RECURRENCE-ID") == null }
        return main.size == 1 && main[0].let { m -> m.prop("DTSTART") != null && (m.prop("RRULE") != null || m.prop("RDATE") != null) && m.prop("EXRULE") == null && m.props.count { it.name == "RRULE" } < 2 &&
            m.props.none { it.name == "RDATE" && '/' in it.value } } && events.none { it.prop("RECURRENCE-ID")?.params?.containsKey("RANGE") == true } && events.map { it.prop("UID")?.value }.distinct().size == 1
    }

    private fun touched(e: Block, now: Long) = mapOf("SEQUENCE" to "SEQUENCE:${(e.prop("SEQUENCE")?.value?.trim()?.toIntOrNull() ?: 0) + 1}", "DTSTAMP" to "DTSTAMP:${utc(now)}", "LAST-MODIFIED" to "LAST-MODIFIED:${utc(now)}")

    /** Puts [new] in place of the event's own lines of those names. Alarms inside it stay as they are. */
    private fun swap(event: List<String>, new: Map<String, String?>): MutableList<String> {
        val out = mutableListOf<String>(); var depth = 0; val done = HashSet<String>()
        for (l in event) {
            val p = Prop(l)
            if (p.name == "END" && --depth == 0) new.forEach { (k, v) -> if (k !in done && v != null) out += v }
            if (depth == 1 && p.name in new) { if (done.add(p.name)) new[p.name]?.let { out += it } } else out += l
            if (p.name == "BEGIN") depth++
        }
        return out
    }

    private fun shift(p: Prop, by: Duration): String = p.raw.dropLast(p.value.length) + p.value.split(',').joinToString(",") { v ->
        val t = v.trim(); check(t.length > 8)
        LocalDateTime.parse(t.removeSuffix("Z"), STAMP).plus(by).format(STAMP) + if (t.endsWith("Z")) "Z" else ""
    }

    private fun until(rule: String, by: Duration) = Regex("(UNTIL=)(\\d{8}T\\d{6})", RegexOption.IGNORE_CASE).replace(rule) { m -> m.groupValues[1] + LocalDateTime.parse(m.groupValues[2], STAMP).plus(by).format(STAMP) }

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
        cal.step()
        val v = text.trim()
        if (v.length == 8) return Moment(LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(), { it.toInstant(ZoneOffset.UTC).toEpochMilli() }, true)
        val t = LocalDateTime.parse(v.removeSuffix("Z"), STAMP)
        val id = p.params["TZID"]
        val z: Zone = if (v.endsWith("Z")) java(ZoneOffset.UTC) else if (id == null) java(home) else known(id)?.let(::java) ?: cal.zones.getOrPut(id) { runCatching { described(id, cal) } }.getOrThrow()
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
                check(!cal.limited || !OFTEN.containsMatchIn(r.value))
                val it = rule(r.value, Moment(start, java(ZoneOffset.UTC), false)).iterator(start.asDateTime(false))
                var best = start; var n = 0
                while (it.hasNext() && n++ < 2000) { cal.step(); val x = it.nextDateTime().asLocal(); if (x > t) break; best = x }
                return best
            }
        }
        val phases = tz.blocks.map { cal.step(); Phase(it) }; check(phases.isNotEmpty())
        return Zone { t ->
            val p = phases.mapNotNull { p -> cal.step(); p.last(t)?.let { it to p } }.maxByOrNull { it.first }?.second ?: phases.minBy { it.start }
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
