package hub

import kotlinx.serialization.json.*

/** One reminder in the chosen list. [due] is "yyyy-MM-dd" or null. [app] is set when the Mac made it for one of our items. */
data class MacReminder(val ext: String, val t: String, val due: String?, val done: Boolean, val app: String? = null)

/** A change for the Mac to make. Only the fields in [set] are changed. */
data class ReminderChange(val op: String, val appId: String, val ext: String?, val set: JsonObject)

/**
 * Keeps one chosen Apple Reminders list and the app's list of the same name in step.
 *
 * The Mac sends the whole list each time and gets back what it should change. `seen` is what the Mac last sent, so a
 * difference in its list came from Apple, and a difference in the document is something a person did on a screen.
 * A change is offered again until the Mac's list shows it, so a lost answer loses nothing. `sent` tells our own
 * change coming back apart from one made in Apple.
 *
 * A delete waits 20 seconds for Undo. If more than five vanish from a screen at once, they are put back.
 */
class RemindersSync(private val store: Store, private val now: () -> Long = System::currentTimeMillis, private val changed: () -> Unit = {}) {
    @Synchronized fun status(): JsonObject = state().let { st ->
        buildJsonObject { for (k in listOf("name", "synced", "problem")) put(k, st[k] ?: JsonNull) }
    }

    /** Takes the old list off the screens first. Apple's copy is never touched. */
    @Synchronized fun choose(name: String) {
        if (state().text("name") == name) return
        forget()
        store.saveLocal(LOCAL, buildJsonObject { put("name", name) })
        val lists = store.all()["lists"]
        val names = (lists?.value as? JsonArray).orEmpty()
        if (JsonPrimitive(name) !in names) store.put("lists", lists?.rev ?: 0, JsonArray(names + JsonPrimitive(name)))
        changed()
    }

    /** Disconnects, and takes what came from Apple off the screens. */
    @Synchronized fun forget() {
        store.dropLocal(LOCAL)
        while (true) {
            val (rev, all) = todos()
            val left = all.filterNot { it.flag("mac") }
            if (left.size == all.size || store.put("todos", rev, JsonArray(left)) is PutResult.Saved) break
        }
        changed()
    }

    /** After a backup is put back, Apple's list decides. Old reminders in the backup are not sent to it. */
    @Synchronized fun startOver() {
        val name = state().text("name")
        if (name.isNotEmpty()) store.saveLocal(LOCAL, buildJsonObject { put("name", name) })
    }

    @Synchronized fun push(items: List<MacReminder>): List<ReminderChange> {
        repeat(5) { pass(items)?.let { return it } }
        return emptyList() // Screens keep saving. The Mac asks again soon.
    }

    /** Null when a screen saved something meanwhile. */
    private fun pass(items: List<MacReminder>): List<ReminderChange>? {
        val st = state()
        val name = st.text("name").ifEmpty { return emptyList() }
        val links = (st["links"] as? JsonObject).orEmpty().mapValues { it.value.jsonObject }
        val mac = items.associateBy { it.ext }
        val (rev, all) = todos()
        val real = all.filterNot { it.flag("sample") }
        val here = real.filter { it.text("l") == name }.associateBy { it.text("id") }
        // Moved to another list on a screen: it is an ordinary item of ours from now on.
        val others = real.filter { it.text("l") != name }.map { JsonObject(it - "mac") }

        val pair = LinkedHashMap<String, MacReminder>()
        for ((id, l) in links) mac[l.text("ext")]?.let { pair[id] = it }
        val taken = pair.values.mapTo(HashSet()) { it.ext }
        val loose = items.filter { it.ext !in taken }.toMutableList()
        // Includes linked items whose Apple id is gone, because Apple can hand out new ids.
        val free = here.keys.filter { it !in pair }.toMutableList()
        fun match(test: (MacReminder, String) -> Boolean) = loose.toList().forEach { m ->
            free.firstOrNull { test(m, it) }?.let { pair[it] = m; free -= it; loose -= m }
        }
        match { m, id -> m.app == id }
        match { m, id -> here.getValue(id).let { it.text("t") == m.t && it.due() == m.due && it.flag("done") == m.done } }

        val vanished = links.keys.filterTo(HashSet()) { it in pair && it !in here }
        val putBack = vanished.size > MOST_DELETES
        val out = mutableListOf<ReminderChange>()
        val result = LinkedHashMap<String, JsonObject>()
        val next = LinkedHashMap<String, JsonObject>()

        for ((id, m) in pair) {
            val link = links[id]
            val app = here[id]
            val theirs = fields(m)
            if (app == null && !putBack) {
                val since = link?.long("gone") ?: now()
                next[id] = JsonObject(link.orEmpty() + ("gone" to JsonPrimitive(since)))
                if (now() - since >= UNDO_MS) out += ReminderChange("delete", id, m.ext, JsonObject(emptyMap()))
                continue
            }
            val item = app ?: buildJsonObject { put("id", id); put("l", name); put("w", link?.get("w") ?: JsonPrimitive("all")) }
            val ours = if (app == null) theirs else mapOf("t" to JsonPrimitive(app.text("t")), "due" to (app.due()?.let(::JsonPrimitive) ?: JsonNull), "done" to bit(app.flag("done")))
            val seen = link?.get("seen") as? JsonObject ?: JsonObject(theirs)
            val sent = (link?.get("sent") as? JsonObject).orEmpty()
            val value = theirs.mapValues { (k, v) -> if (v != seen[k] && v != sent[k]) v else ours.getValue(k) }
            val set = value.filter { (k, v) -> v != theirs[k] }
            if (set.isNotEmpty()) out += ReminderChange("update", id, m.ext, JsonObject(set))
            result[id] = shown(item, value)
            next[id] = buildJsonObject {
                put("ext", m.ext); put("seen", JsonObject(theirs)); put("sent", JsonObject(set)); put("w", item["w"] ?: JsonPrimitive("all"))
            }
        }
        for (m in loose) {
            val id = "r" + randomToken(6)
            result[id] = shown(buildJsonObject { put("id", id); put("l", name); put("w", "all") }, fields(m))
            next[id] = buildJsonObject { put("ext", m.ext); put("seen", JsonObject(fields(m))); put("w", "all") }
        }
        for (id in free) {
            val a = here.getValue(id)
            // It came from Apple once and is not there now, such as an old one from a backup.
            if (a.flag("mac")) continue
            result[id] = a
            out += ReminderChange("create", id, null, buildJsonObject { put("t", a.text("t")); put("due", a.due()?.let(::JsonPrimitive) ?: JsonNull); put("done", bit(a.flag("done"))) })
        }

        // Keep the order the screens had. New ones go last.
        val order = here.keys.filter { it in result } + result.keys.filter { it !in here }
        val value = JsonArray(others + order.map(result::getValue))
        if (value != JsonArray(all)) {
            if (store.put("todos", rev, value) !is PutResult.Saved) return null
            changed()
        }
        store.saveLocal(LOCAL, buildJsonObject {
            put("name", name); put("synced", now()); put("links", JsonObject(next))
            if (putBack) put("problem", "${vanished.size} reminders disappeared from a screen at once. They were put back and nothing was deleted.")
        })
        return out
    }

    private fun fields(m: MacReminder): Map<String, JsonElement> = mapOf("t" to JsonPrimitive(m.t), "due" to (m.due?.let(::JsonPrimitive) ?: JsonNull), "done" to bit(m.done))

    private fun shown(item: JsonObject, value: Map<String, JsonElement>): JsonObject {
        val finished = value["done"] == bit(true) && !item.flag("done")
        return JsonObject(item + value + ("mac" to JsonPrimitive(1)) + if (finished) mapOf("at" to JsonPrimitive(now())) else emptyMap())
    }

    private fun state() = store.local(LOCAL) ?: JsonObject(emptyMap())
    private fun todos(): Pair<Long, List<JsonObject>> = store.all()["todos"].let { d -> (d?.rev ?: 0L) to (d?.value as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
    private fun bit(b: Boolean) = JsonPrimitive(if (b) 1 else 0)
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.due() = text("due").ifEmpty { null }
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull == 1) } ?: false

    companion object {
        private const val LOCAL = "reminders"
        private const val MOST_DELETES = 5
        const val UNDO_MS = 20_000L
    }
}
