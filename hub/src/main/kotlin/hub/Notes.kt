package hub

import kotlinx.serialization.json.*

/**
 * One note from the chosen folder. [html] is Apple's own markup, without the title. [plain] is set when writing the note
 * back loses nothing. [app] is set when the Mac made it for one of our notes.
 */
data class MacNote(val id: String, val title: String, val html: String, val at: Long, val plain: Boolean = false, val app: String? = null)

/** A note for the Mac to write. An update counts only while Apple's copy still has the time [at]. */
data class NoteChange(val op: String, val appId: String, val ext: String?, val title: String, val html: String, val at: Long)

object Notes {
    private val PLAIN = setOf("p", "div", "br", "b", "strong", "i", "em", "u", "s", "h1", "h2", "h3", "ul", "ol", "li", "blockquote")
    private val HIDDEN = setOf("script", "style", "title")
    const val LONGEST = 100_000

    /**
     * A shared folder holds other people's text, and screens show it as HTML. Every "<" that is not one of the plain
     * tags, written out again here without its attributes, becomes ordinary text. So nothing that is left can run.
     *
     * It only ever moves forward, so no text can make it slow.
     */
    fun clean(html: String, longest: Int = LONGEST): String {
        val s = html.take(longest)
        val out = StringBuilder()
        fun words(from: Int, to: Int) { for (i in from until to) when (s[i]) { '<' -> out.append("&lt;"); '>' -> out.append("&gt;"); else -> out.append(s[i]) } }
        var at = 0
        while (true) {
            val open = s.indexOf('<', at)
            if (open < 0) { words(at, s.length); break }
            words(at, open)
            if (s.startsWith("<!--", open)) { at = s.indexOf("-->", open + 4).let { if (it < 0) s.length else it + 3 }; continue }
            val first = if (s.getOrNull(open + 1) == '/') open + 2 else open + 1
            if (s.getOrNull(first)?.let(::letter) != true) { words(open, open + 1); at = open + 1; continue }
            var end = first
            while (end < s.length && (letter(s[end]) || s[end] in '0'..'9')) end++
            val tag = s.substring(first, end).lowercase()
            // A tag that never ends takes the rest with it, as it does in a browser.
            while (end < s.length && s[end] != '>') end = if (s[end] == '"' || s[end] == '\'') s.indexOf(s[end], end + 1).let { if (it < 0) s.length else it + 1 } else end + 1
            if (end >= s.length) break
            at = end + 1
            if (tag in PLAIN) out.append(if (first == open + 2) "</" else "<").append(tag).append('>')
            else if (tag in HIDDEN && first == open + 1) at = s.indexOf("</$tag", at, ignoreCase = true).let { if (it < 0) s.length else it }
        }
        return out.toString()
    }

    private fun letter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    /** The letters of a note and nothing else. Apple's app writes the same words in its own markup and spacing. */
    fun words(title: String, html: String): String {
        val s = title.replace("&", "&amp;").replace("<", "&lt;") + clean(html)
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '<') { i = s.indexOf('>', i).let { if (it < 0) s.length else it + 1 }; continue }
            val name = if (s[i] == '&') ENTITIES.keys.firstOrNull { s.startsWith(it, i) } else null
            if (name != null) { out.append(ENTITIES[name]); i += name.length } else out.append(s[i++])
        }
        return out.filterNot { it.isWhitespace() || it == '\u00a0' }.toString()
    }

    private val ENTITIES = mapOf("&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&nbsp;" to " ", "&amp;" to "&")
}

/**
 * Keeps one chosen Apple Notes folder and the app's notes in step, as far as Apple's scripting can do it safely.
 *
 * Until someone allows it on the Mac, notes only come from Apple. After that, a note written on a screen is made in the
 * folder, and a change on a screen is written back, but only to a plain note. Others
 * hold things that scripting would lose, such as checklists, tables and pictures, so screens only show them (`ro`).
 * Nothing is ever deleted in Apple's app: a note removed on a screen comes back.
 *
 * The Mac sends the whole folder each time. `seen` is what Apple had, and `base` is what the screens had when the two
 * last agreed. An empty folder counts only when it stays empty for a while, because Notes may still be loading. `sent` holds what was offered since, by its words, to know our own change when it comes back. If both
 * sides changed, Apple's version stays in place and the screen's becomes a note of its own.
 */
class NotesSync(private val store: Store, private val now: () -> Long = System::currentTimeMillis, private val changed: () -> Unit = {}) {
    @Synchronized fun choose(folder: String) {
        if (state().text("folder") == folder) return
        forget()
        store.saveLocal(LOCAL, buildJsonObject { put("folder", folder) })
    }

    /** Takes what came from Apple off the screens. A change that Apple does not have yet stays, as a note of our own. */
    @Synchronized fun forget() {
        val links = links()
        while (true) {
            val (rev, all) = notes()
            val left = all.mapNotNull { n -> if (!n.flag("mac")) n else if (edited(n, links[n.text("id")])) own(n) else null }
            if (left == all || store.put("notes", rev, JsonArray(left)) is PutResult.Saved) break
        }
        store.dropLocal(LOCAL)
        changed()
    }

    /** After a backup is put back, Apple's folder decides. */
    @Synchronized fun startOver() {
        val folder = state().text("folder")
        if (folder.isNotEmpty()) store.saveLocal(LOCAL, buildJsonObject { put("folder", folder); put("ask", 1) })
    }

    /** Whether the Mac should send the folder now instead of at its usual time. */
    @Synchronized fun waiting(): Boolean {
        val st = state()
        if (st.text("folder").isEmpty()) return false
        val links = links()
        if (st.flag("ask") || st.long("empty")?.let { now() - it >= EMPTY_MS } == true) return true
        return st.flag("write") && notes().second.any { n -> settled(n) && fits(n) && if (n.flag("mac")) edited(n, links[n.text("id")]) else ours(n) }
    }

    /** [write] is set once someone on the Mac has agreed that notes from the screens go into the folder. */
    @Synchronized fun push(items: List<MacNote>, write: Boolean = false): List<NoteChange> {
        val st = state()
        if (items.isEmpty() && links().values.any { it.text("ext").isNotEmpty() }) {
            val since = st.long("empty") ?: now()
            if (now() - since < EMPTY_MS) { store.saveLocal(LOCAL, JsonObject(st + ("empty" to JsonPrimitive(since)))); return emptyList() }
        }
        repeat(5) { pass(items.distinctBy { it.id }.sortedByDescending { it.at }.take(MOST), write)?.let { return it } }
        return emptyList() // Screens keep saving. The Mac asks again soon.
    }

    /** Null when a screen saved something meanwhile. */
    private fun pass(items: List<MacNote>, write: Boolean): List<NoteChange>? {
        val st = state()
        if (st.text("folder").isEmpty()) return emptyList()
        val links = links()
        val (rev, all) = notes()
        val here = all.associateBy { it.text("id") }

        // Which of our notes each of Apple's is: by its id, by the mark the Mac gave it, or by the same words.
        val byExt = links.filterValues { it.text("ext").isNotEmpty() }.entries.associate { it.value.text("ext") to it.key }
        val pair = HashMap<String, String>()
        val taken = HashSet<String>()
        fun match(find: (MacNote) -> String?) = items.forEach { m -> if (m.id !in pair) find(m)?.let { if (taken.add(it)) pair[m.id] = it } }
        match { byExt[it.id] }
        match { m -> m.app?.takeIf { it in here && links[it]?.text("ext") == "" } }
        match { m -> made(m.id).takeIf { it in here } }
        val free = here.values.filter { it.text("id") !in taken && !it.flag("sample") }.associateBy({ Notes.words(it.text("t"), it.text("b")) }, { it.text("id") })
        match { m -> Notes.words(m.title, m.html).ifEmpty { null }?.let(free::get) }

        val out = mutableListOf<NoteChange>()
        val result = LinkedHashMap<String, JsonObject>()
        val next = LinkedHashMap<String, JsonObject>()
        val copies = mutableListOf<JsonObject>()
        for (m in items) {
            val id = pair[m.id] ?: made(m.id)
            val app = here[id]
            val title = m.title.take(LONGEST_TITLE)
            val html = Notes.clean(m.html)
            val theirs = print(title, html)
            val plain = write && m.plain && m.title.length <= LONGEST_TITLE && m.html.length <= Notes.LONGEST
            fun linked(seen: String, base: String, sent: JsonObject? = null) { next[id] = buildJsonObject { put("ext", m.id); put("seen", seen); put("base", base); if (sent != null) put("sent", sent) } }
            fun take() {
                result[id] = marked(JsonObject(app.orEmpty() + mapOf("id" to JsonPrimitive(id), "t" to JsonPrimitive(title), "b" to JsonPrimitive(html), "at" to JsonPrimitive(m.at))), plain)
                linked(theirs, theirs)
            }
            if (app == null) { take(); continue }
            val mine = print(app)
            val link = links[id]
            val sent = link?.get("sent") as? JsonObject
            val words = Notes.words(m.title, m.html)
            val back = sent?.get(sha256(words))?.jsonPrimitive?.content
            var base = link?.text("base")?.ifEmpty { null } ?: mine
            var appleChanged = link?.text("seen") != theirs
            if (appleChanged && back != null) { base = back; appleChanged = false }
            val screenChanged = mine != base
            when {
                !screenChanged && !appleChanged -> { result[id] = marked(app, plain); linked(theirs, base) }
                !screenChanged || words == Notes.words(app.text("t"), app.text("b")) -> take()
                // Wait until the person has stopped typing.
                !settled(app) -> { result[id] = marked(app, plain); next[id] = JsonObject(link.orEmpty() + ("ext" to JsonPrimitive(m.id)) + if (back != null) mapOf("seen" to JsonPrimitive(theirs), "base" to JsonPrimitive(back)) else emptyMap()) }
                !appleChanged && plain && !fits(app) -> { result[id] = marked(app, true); linked(theirs, base) }
                appleChanged || !plain -> { copies += JsonObject(own(app) + mapOf("id" to JsonPrimitive("n" + randomToken(6)), "t" to JsonPrimitive(app.text("t").take(LONGEST_TITLE - COPY.length) + COPY))); take() }
                else -> {
                    result[id] = marked(app, true)
                    linked(theirs, base, offered(if (back == null) sent else null, app, mine))
                    out += NoteChange("update", id, m.id, app.text("t"), Notes.clean(app.text("b")), m.at)
                }
            }
        }
        for ((id, n) in here) {
            if (id in result) continue
            val link = links[id]
            if (n.flag("mac")) {
                // It left the folder. Only a change that Apple never got is worth keeping.
                if (!edited(n, link)) continue
                result[id] = if (settled(n)) own(n) else { next[id] = link!!; n }
                continue
            }
            result[id] = n
            if (link != null) next[id] = link
            if (!write || !ours(n) || !settled(n) || !fits(n) || out.size >= MOST_NEW) continue
            next[id] = buildJsonObject { put("ext", ""); put("sent", offered(link?.get("sent") as? JsonObject, n, print(n))) }
            out += NoteChange("create", id, null, n.text("t"), Notes.clean(n.text("b")), 0)
        }

        // Keep the order the screens had. New ones go last.
        val value = JsonArray(here.keys.mapNotNull(result::get) + result.filterKeys { it !in here }.values + copies)
        if (value != JsonArray(all)) {
            if (store.put("notes", rev, value) !is PutResult.Saved) return null
            changed()
        }
        val kept = buildJsonObject { put("folder", st.text("folder")); if (write) put("write", 1); put("links", JsonObject(next)) }
        if (kept != st) store.saveLocal(LOCAL, kept)
        return out
    }

    private fun offered(before: JsonObject?, n: JsonObject, print: String) =
        JsonObject((before.orEmpty() - sha256(Notes.words(n.text("t"), n.text("b")))).entries.toList().takeLast(9).associate { it.toPair() } + (sha256(Notes.words(n.text("t"), n.text("b"))) to JsonPrimitive(print)))

    private fun edited(n: JsonObject, link: JsonObject?) = link != null && link.text("base").isNotEmpty() && print(n) != link.text("base")

    /** A note someone here wrote, with something in it. */
    private fun ours(n: JsonObject) = !n.flag("sample") && Notes.words(n.text("t"), n.text("b")).let { it.isNotEmpty() && sha256(it).take(12) !in SAMPLES }

    /** A clock that is far ahead must not hold a note back for good. */
    private fun settled(n: JsonObject) = ((n["at"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0).let { now() - it >= PAUSE_MS || it - now() > AHEAD_MS }

    /** A longer note stays on the screens. Apple would get, and send back, only a part of it. */
    private fun fits(n: JsonObject) = n.text("b").length <= LONGEST_SENT

    private fun made(ext: String) = "m" + sha256(ext).take(16)
    private fun print(n: JsonObject) = print(n.text("t"), Notes.clean(n.text("b")))
    private fun print(t: String, b: String) = sha256("$t\n$b")
    private fun own(n: JsonObject) = JsonObject(n - "mac" - "ro")
    private fun marked(n: JsonObject, plain: Boolean) = JsonObject(n - "ro" - "sample" + ("mac" to JsonPrimitive(1)) + if (plain) emptyMap() else mapOf("ro" to JsonPrimitive(1)))
    private fun state() = store.local(LOCAL) ?: JsonObject(emptyMap())
    private fun links() = (state()["links"] as? JsonObject).orEmpty().mapValues { it.value.jsonObject }
    private fun notes(): Pair<Long, List<JsonObject>> = store.all()["notes"].let { d -> (d?.rev ?: 0L) to (d?.value as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull == 1) } ?: false

    companion object {
        private const val LOCAL = "notes"
        private const val MOST = 300
        private const val MOST_NEW = 50
        private const val LONGEST_TITLE = 200
        private const val LONGEST_SENT = Notes.LONGEST / 2
        private const val COPY = " (from the tablet)"
        const val PAUSE_MS = 15_000L
        const val EMPTY_MS = 300_000L
        private const val AHEAD_MS = 300_000L
        /** The four notes an app starts with, before 0.29 marked them. They are not the household's. */
        private val SAMPLES = setOf("0917cc7e3d7c", "fec2ba72707d", "788987007b2d", "c0fdece6205e")
    }
}
