package hub

import kotlinx.serialization.json.*

/** One note from the chosen folder. [html] is Apple's own markup. */
data class MacNote(val id: String, val title: String, val html: String, val at: Long)

/**
 * Notes from one chosen folder, shown but not changed: writing them back would lose checklists, tables and pictures.
 * The Mac sends the whole folder each time, and a note that left the folder leaves the screens too.
 */
object Notes {
    private val PLAIN = setOf("p", "div", "br", "b", "strong", "i", "em", "u", "s", "h1", "h2", "h3", "ul", "ol", "li", "blockquote")
    private val HIDDEN = setOf("script", "style", "title")
    private const val MOST = 300
    private const val LONGEST = 100_000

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

    /** Swaps everything that came from the Mac for [items]. Notes written on a screen stay. */
    fun merge(existing: List<JsonElement>, items: List<MacNote>): JsonArray =
        JsonArray(existing.filterNot { fromMac(it) } + items.sortedByDescending { it.at }.take(MOST).map { n ->
            buildJsonObject {
                put("id", "m" + sha256(n.id).take(16)); put("t", n.title.take(200)); put("b", clean(n.html)); put("at", n.at); put("mac", 1); put("ro", 1)
            }
        })

    private fun fromMac(e: JsonElement) = (e as? JsonObject)?.get("mac") == JsonPrimitive(1)
}
