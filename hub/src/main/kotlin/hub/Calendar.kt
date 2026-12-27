package hub

import kotlinx.serialization.json.*
import java.io.IOException
import java.security.MessageDigest
import java.time.*
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class CalendarInfo(val id: Long, val name: String, val account: String, val writable: Boolean)

/** One occurrence. A repeating event gives one for each time it happens. */
data class CalendarItem(
    val row: Long, val uid: String?, val title: String, val place: String,
    val begin: Long, val end: Long, val allDay: Boolean = false, val repeats: Boolean = false, val guests: Boolean = false, val notes: String = "",
    /** For a repeating event: when its rule put this one, which stays the same when only this one is moved. */
    val ruleAt: Long? = null,
    /** A repeating event that is too unusual to change safely. */
    val fixed: Boolean = false,
)

/** Which part of a repeating event a change is for: the one that the rule put at [at], or [all] of them. */
data class Which(val at: Long, val all: Boolean)

/** Where the calendar lives. A method throws [TryLater] when nothing can be said yet, and anything else when a change was refused. */
interface CalendarPort {
    /** False when the device has no calendar store at all. */
    fun present(): Boolean = true
    fun allowed(): Boolean
    fun calendars(): List<CalendarInfo>
    fun items(calendar: Long, from: Long, to: Long): List<CalendarItem>
    fun insert(calendar: Long, uid: String, title: String, place: String, begin: Long, end: Long, zone: String, notes: String)
    /** Changes only what is not null. */
    fun update(calendar: Long, row: Long, title: String?, place: String?, times: Pair<Long, Long>?, notes: String?, which: Which? = null)
    fun delete(calendar: Long, row: Long, which: Which? = null)
    fun onChange(run: () -> Unit)
    fun signedIn(): Boolean = true
    /** Checks the sign-in with the server before keeping it. */
    fun signIn(name: String, password: String) { error("no sign-in here") }
    fun signOut() {}
    fun refresh() {}
    /** Events that could not be read in the last look. */
    val skipped: Int get() = 0
}

/**
 * Keeps the "events" document and one chosen calendar in step.
 *
 * `shown` is what the calendar held when the two last agreed, so a difference in the document is something a person
 * did on a screen, and a difference in the calendar came from Apple. Only events within one day and without guests are
 * ever written. For a repeating one the screen says with `sc` whether "one" or "all" is meant, and `evdel` names the
 * occurrences whose whole series was deleted. If the calendar refuses a change, its own version comes back.
 */
class CalendarSync(
    private val store: Store,
    private val port: CalendarPort,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis,
    private val changed: () -> Unit = {},
) {
    private class Entry(val json: JsonObject, val item: CalendarItem)

    private val gone = HashMap<String, Long>()
    private val marked = HashMap<String, Long>()
    private var problem: String? = null
    private var synced = 0L
    private var tries = 0
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "calendar").apply { isDaemon = true } }
    private var next: ScheduledFuture<*>? = null

    fun start() {
        // A calendar that cannot be watched must never keep the app from opening.
        runCatching { port.onChange { poke() } }
        // Moves the window along, and catches anything a notice missed.
        worker.scheduleWithFixedDelay({ run() }, 0, 5, TimeUnit.MINUTES)
    }

    /** Several changes close together become one pass. */
    fun poke(ms: Long = 400) = synchronized(worker) {
        next?.cancel(false)
        next = worker.schedule({ run() }, ms, TimeUnit.MILLISECONDS)
    }

    private fun run() {
        try { sync(); tries = 0 } catch (e: SignInRefused) { problem = e.message } catch (e: Exception) {
            problem = UNREACHED
            poke(minOf(300_000L, 10_000L shl minOf(5, tries++)))
            return
        }
        if (synchronized(this) { gone.isNotEmpty() }) poke(5000)
    }

    @Synchronized fun status(): JsonObject = buildJsonObject {
        val ok = port.allowed()
        put("present", port.present())
        put("allowed", ok)
        put("chosen", state()["id"] ?: JsonNull)
        put("calendars", buildJsonArray {
            if (ok) (try { port.calendars() } catch (e: IOException) { problem = e.message; emptyList() }).forEach { c -> addJsonObject { put("id", c.id); put("name", c.name); put("account", c.account); put("writable", c.writable) } }
        })
        put("synced", synced)
        put("problem", problem)
        put("local", if (state()["id"] == null) 0 else events().second.count { it.flag("loc") })
    }

    /** Throws with words for the person when it does not work. */
    @Synchronized fun signIn(name: String, password: String) { port.signIn(name, password); problem = null }
    @Synchronized fun signOut() { choose(null); port.signOut() }

    /** Null disconnects. Tags stay, so they return if the same calendar is chosen again. */
    @Synchronized fun choose(id: Long?): Boolean {
        val c = id?.let { port.calendars().firstOrNull { c -> c.id == it } ?: return false }
        synced = 0; problem = null; gone.clear()
        store.saveLocal(LOCAL, if (c == null) JsonObject(emptyMap()) else buildJsonObject { put("id", c.id); put("name", c.name); put("account", c.account); put("fresh", true) })
        if (c == null) {
            while (true) {
                val (rev, all) = events()
                if (store.put("events", rev, JsonArray(all.filterNot { it.flag("cal") })) is PutResult.Saved) break
            }
            changed()
        } else syncOrLater()
        return true
    }

    /** Puts events that were typed before the calendar was connected into it. */
    @Synchronized fun upload() {
        while (true) {
            val (rev, all) = events()
            if (store.put("events", rev, JsonArray(all.map { JsonObject(it - "loc") })) is PutResult.Saved) break
        }
        syncOrLater()
    }

    /** Whether a calendar is connected and when it last answered. Asks nobody, so screens can call it freely. */
    @Synchronized fun brief(): JsonObject = buildJsonObject { put("connected", state()["id"] != null); put("synced", synced); put("problem", problem) }

    /** Someone tapped refresh. Looks at the calendar now, and says how it went. */
    @Synchronized fun refresh(): JsonObject {
        if (now() - synced >= SOON_MS || problem != null) {
            port.refresh()
            try { sync() } catch (e: SignInRefused) { problem = e.message } catch (e: Exception) { problem = UNREACHED; poke(10_000) }
        }
        return brief()
    }

    private fun syncOrLater() = try { sync() } catch (e: IOException) { problem = e.message; poke(5000) }

    /** After a backup is put back, the calendar decides what is in it. Nothing from the backup is written to it. */
    @Synchronized fun startOver(restore: () -> Unit) {
        restore()
        val st = state()
        if (st["id"] != null) store.saveLocal(LOCAL, JsonObject(st - "shown" + ("fresh" to JsonPrimitive(true))))
        gone.clear()
    }

    @Synchronized fun sync() {
        val st = state()
        val id = st["id"]?.jsonPrimitive?.longOrNull ?: return
        if (!port.allowed()) { problem = "Connect iCloud on the calendar page first."; return }
        val cal = port.calendars().firstOrNull { it.id == id }
        // Leave everything alone: the account may only be signed out for a moment.
        if (cal == null) { problem = "The chosen calendar is no longer in that iCloud account."; return }
        repeat(5) { if (pass(cal, state())) { synced = now(); changed(); return } }
        poke(2000)
    }

    /** False when a screen saved something meanwhile, so the pass has to be done again. */
    private fun pass(cal: CalendarInfo, st: JsonObject): Boolean {
        problem = null
        val fresh = st.flag("fresh")
        val shown = (st["shown"] as? JsonObject).orEmpty().mapValues { it.value.jsonObject }
        val (rev, doc) = events()
        val tagDoc = store.all()["eventTags"]
        val tags = (tagDoc?.value as? JsonObject).orEmpty().toMutableMap()
        val today = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        val first = today.minusDays(BACK); val last = today.plusDays(AHEAD)
        fun read() = view(port.items(cal.id, first.atStartOfDay(zone()).toInstant().toEpochMilli(), last.atStartOfDay(zone()).toInstant().toEpochMilli()), cal, tags, first, last)

        var there = read()
        var wrote = false
        // When the server cannot be reached the whole pass stops, and the change stays in the document for next time.
        fun attempt(what: () -> Unit) = try { what(); wrote = true; true } catch (e: IOException) { throw e } catch (e: Exception) { problem = "The calendar did not accept a change (${CODE.find(e.message.orEmpty())?.value ?: e.javaClass.simpleName})."; false }
        val keep = mutableListOf<JsonObject>()

        for (e in doc) {
            val eid = e.text("id")
            if (e.flag("sample")) continue
            if (e.flag("loc") || (fresh && !e.flag("cal"))) { keep += JsonObject(e - "sc" + ("loc" to JsonPrimitive(1))); continue }
            val was = shown[eid]; val cur = there[eid]
            if (cur == null) {
                if (was != null || fresh) continue // Removed in Apple's calendar.
                val day = e.day() ?: continue
                if (e.flag("cal") && (e["ro"] != null || e.flag("rep") || e.flag("all") || day < first || day >= last)) continue
                val uid = (if (OWN_ID.matches(eid)) eid else hash(eid)) + "." + java.util.UUID.randomUUID().toString().replace("-", "").take(12) + OWN
                if (attempt { val (b, x) = e.times(day); port.insert(cal.id, uid, e.text("t"), e.text("p"), b, x, zone().id, e.text("n")) }) tag(tags, uid, e)
                else keep += e
                continue
            }
            if (was == null) continue
            if (TAG.any { e.value(it) != was.value(it) }) tag(tags, cur.item.key(), e)
            if (cur.json["ro"] != null) continue
            val title = e.text("t").takeIf { it != was.text("t") && it != cur.json.text("t") }
            val place = e.text("p").takeIf { it != was.text("p") && it != cur.json.text("p") }
            // Only the start of a very long text is shown, so it is not written back.
            var notes = e.text("n").takeIf { it != was.text("n") && it != cur.json.text("n") }
            var tooLong = false
            if (notes != null && cur.item.notes.length > (if (cur.item.repeats) SHORT_NOTES else LONG_NOTES)) { notes = null; tooLong = true }
            val which = if (cur.item.repeats) Which(cur.item.ruleAt!!, e.text("sc") == "all") else null
            val whole = cur.item.allDay
            // The form cannot show midnight as an end, so it gives back 23:59.
            val moved = listOf("day", "s", "e").filter { if (whole) it == "day" else true }.filter { which?.all != true || it != "day" }.any { k -> e.value(k) != was.value(k) && !(k == "e" && e.num(k) == 1439 && was.num(k) == 1440) }
            val day = if (which?.all == true) cur.json.day() else e.day()
            val times = if (moved) day?.let { if (whole) it.utc() to it.plusDays(1).utc() else e.times(it) }?.takeIf { it != cur.item.begin to cur.item.end } else null
            if (title != null || place != null || times != null || notes != null) attempt { port.update(cal.id, cur.item.row, title, place, times, notes, which) }
            if (tooLong) problem = "The notes of “${cur.item.title}” are too long to change here. Change them in Apple's calendar."
        }

        // Taken off a screen. Wait a little, because the screen offers Undo, and never clear out a whole calendar at once.
        val here = doc.mapTo(HashSet()) { it.text("id") }
        // Samples mean a screen chose "Start over", which is not a wish to empty the household calendar.
        val removed = if (fresh || store.all()["events"] == null || doc.any { it.flag("sample") }) HashSet() else shown.keys.filterTo(HashSet()) { it !in here && there[it]?.json?.get("ro") == null && it in there }
        val whole = store.all()["evdel"]
        val series = (whole?.value as? JsonObject).orEmpty().filterValues { it == JsonPrimitive("all") }.keys
        /** The rest of each series that is being deleted. It is off the screens too, but nobody took those off one by one. */
        fun others(of: Collection<String>): Set<String> {
            val marks = of.filter { it in series }
            val keys = marks.mapNotNullTo(HashSet()) { there[it]?.item?.takeIf { i -> i.repeats }?.key() }
            return if (keys.isEmpty()) emptySet() else there.filterValues { it.item.key() in keys }.keys - marks.toSet()
        }
        removed -= others(removed)
        gone.keys.retainAll(removed)
        val done = HashSet<String>()
        if (removed.size > MOST_DELETES) {
            gone.clear()
            problem = "${removed.size} events disappeared from a screen at once. They were put back and nothing was deleted."
        } else for (r in removed) {
            val since = gone.getOrPut(r) { now() }
            if (now() - since < UNDO_MS) continue
            gone.remove(r); done += r
            val item = there.getValue(r).item
            attempt { port.delete(cal.id, item.row, if (item.repeats) Which(item.ruleAt!!, r in series) else null) }
        }

        // A mark can arrive a moment before its event is gone. One that stays without that was undone, or is old.
        marked.keys.retainAll((whole?.value as? JsonObject).orEmpty().keys)
        val stale = (whole?.value as? JsonObject).orEmpty().keys.filter { it in done || (it !in gone && now() - marked.getOrPut(it) { now() } > MARK_MS) }
        if (stale.isNotEmpty()) store.put("evdel", whole!!.rev, JsonObject((whole.value as JsonObject) - stale.toSet()))

        if (wrote || tags != (tagDoc?.value as? JsonObject).orEmpty()) there = read()
        val hidden = others(gone.keys)
        val value = JsonArray(there.filterKeys { it !in gone && it !in hidden }.values.map { it.json } + keep)
        if (JsonObject(tags) != (tagDoc?.value ?: JsonObject(emptyMap())) && store.put("eventTags", tagDoc?.rev ?: 0, JsonObject(tags)) !is PutResult.Saved) return false
        if (value != JsonArray(doc) && store.put("events", rev, value) !is PutResult.Saved) return false
        if (port.skipped > 0) problem = "${port.skipped} events could not be read and are not shown."
        val after = JsonObject(st - "fresh" + ("shown" to JsonObject((there - hidden).mapValues { it.value.json })))
        if (after != st) store.saveLocal(LOCAL, after)
        return true
    }

    /** What the screens get for each occurrence, in order. An event that spans days gives one piece a day. */
    private fun view(items: List<CalendarItem>, cal: CalendarInfo, tags: MutableMap<String, JsonElement>, first: LocalDate, last: LocalDate): Map<String, Entry> {
        val out = mutableListOf<Entry>(); val used = HashSet<String>()
        for (i in items.sortedWith(compareBy({ it.row }, { it.ruleAt ?: it.begin }))) {
            // The tag was given before the event had an id.
            if (i.uid != null) tags.remove("row:${i.row}")?.let { tags.putIfAbsent(i.uid, it) }
            val z = if (i.allDay) ZoneOffset.UTC else zone()
            val b = Instant.ofEpochMilli(i.begin).atZone(z); val x = Instant.ofEpochMilli(maxOf(i.begin, i.end)).atZone(z)
            val from = b.toLocalDate()
            val to = if (x.toLocalDate() > from && x.toLocalTime() == LocalTime.MIDNIGHT) x.toLocalDate().minusDays(1) else x.toLocalDate()
            val ro = when { !cal.writable -> "locked"; i.guests -> "guests"; i.repeats && (i.fixed || i.ruleAt == null) -> "repeat"; to > from -> "days"; else -> null }
            var d = maxOf(from, first)
            while (d <= to && d < last) {
                val s = if (d == from) b.hour * 60 + b.minute else 0
                val end = if (d < to || x.toLocalDate() > d) 1440 else x.hour * 60 + x.minute
                // The day that the rule gives stays the same when an occurrence is moved or the series gets another time.
                var id = if (!i.repeats && (ro == null || (ro == "guests" && to == from))) idOf(i.key()) else hash(i.key() + "|" + (if (i.repeats) Instant.ofEpochMilli(i.ruleAt ?: i.begin).atZone(z).toLocalDate() else 0) + "|" + (if (to > from) d else ""))
                while (!used.add(id)) id += "x"
                val t = tags[i.key()] as? JsonObject
                out += Entry(buildJsonObject {
                    put("id", id); put("day", d.toString()); put("s", s); put("e", if (end > s) end else minOf(1440, s + 30))
                    put("t", i.title); put("p", i.place); put("w", t?.get("w") ?: JsonPrimitive("all"))
                    // Every occurrence carries its own copy, so the ones nobody can edit get a short one.
                    i.notes.replace("\r\n", "\n").replace('\r', '\n').trim().take(if (ro == null && !i.repeats) LONG_NOTES else SHORT_NOTES).ifEmpty { null }?.let { put("n", it) }
                    t?.get("c")?.let { put("c", it) }; t?.get("out")?.let { put("out", it) }
                    put("cal", 1)
                    if (s == 0 && end == 1440 && (i.allDay || to > from)) put("all", 1)
                    if (ro != null) put("ro", ro) else if (i.repeats) put("rep", 1)
                }, i)
                d = d.plusDays(1)
            }
        }
        return out.sortedWith(compareBy({ it.json.text("day") }, { it.json.num("s") }, { it.json.text("id") })).associateBy { it.json.text("id") }
    }

    private fun tag(tags: MutableMap<String, JsonElement>, key: String, e: JsonObject) {
        val v = JsonObject(e.filter { (k, x) -> k in TAG && x != JsonNull && !(k == "w" && x == JsonPrimitive("all")) })
        if (v.isEmpty()) tags.remove(key) else tags[key] = v
    }

    private fun state(): JsonObject = store.local(LOCAL) ?: JsonObject(emptyMap())
    private fun events(): Pair<Long, List<JsonObject>> = store.all()["events"].let { d ->
        (d?.rev ?: 0L) to (d?.value as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    }

    private fun JsonObject.value(k: String) = this[k].takeIf { it != JsonNull }
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull == 1) } ?: false
    private fun JsonObject.day() = runCatching { LocalDate.parse(text("day")) }.getOrNull()
    private fun LocalDate.utc() = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun JsonObject.times(day: LocalDate): Pair<Long, Long> {
        fun at(m: Int) = day.plusDays(m / 1440L).atTime(m % 1440 / 60, m % 60).atZone(zone()).toInstant().toEpochMilli()
        val s = (num("s") ?: 0).coerceIn(0, 1439)
        return at(s) to at((num("e") ?: (s + 60)).coerceIn(s, 1440))
    }
    private fun CalendarItem.key() = uid ?: "row:$row"

    companion object {
        private const val LOCAL = "calendar"
        /** The number a server gives with a refusal. */
        private val CODE = Regex("\\b\\d{3}\\b")
        private const val BACK = 92L
        private const val AHEAD = 731L
        private const val MOST_DELETES = 5
        private const val LONG_NOTES = 4000
        private const val SHORT_NOTES = 500
        const val UNDO_MS = 20_000L
        private const val MARK_MS = 60_000L
        private const val SOON_MS = 3000L // several taps in a row are one
        private const val UNREACHED = "The calendar could not be reached. Changes are kept here and sent later."
        private const val OWN = "@household-hub"
        private val TAG = listOf("w", "c", "out")
        private val OWN_ID = Regex("[a-z0-9]{4,24}")
        private val OWN_UID = Regex("([a-z0-9]{4,24})\\.[a-z0-9]{12}$OWN")

        // Ids from outside are hashed, because anyone who sends an invitation chooses them.
        private fun hash(s: String) = "c" + MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it) }
        /** An event made on a screen keeps the id that screen gave it. */
        private fun idOf(uid: String) = OWN_UID.matchEntire(uid)?.groupValues?.get(1) ?: hash(uid)
    }
}
