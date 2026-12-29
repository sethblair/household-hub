package hub

import kotlinx.serialization.json.*

/**
 * A recipe for a phone to pick up. The tablet shows a code for the phone's camera, and the code opens one plain page with that
 * recipe and nothing else. The address holds a one-off key. It is kept in memory only and ends after a day or a restart.
 */
class Pick(private val now: () -> Long = System::currentTimeMillis) {
    private class Page(val html: String, val until: Long)
    private val pages = LinkedHashMap<String, Page>()

    @Synchronized fun add(recipe: JsonObject): String {
        val key = randomToken(16)
        pages[key] = Page(html(recipe), now() + LIFETIME_MS)
        while (pages.size > MOST) pages.remove(pages.keys.first())
        return key
    }

    @Synchronized fun page(key: String?): String? {
        pages.values.removeAll { it.until <= now() }
        return pages[key]?.html
    }

    companion object {
        const val LIFETIME_MS = 24 * 60 * 60 * 1000L
        const val MOST = 20
        /** A recipe with its small picture. */
        const val MOST_SENT = 2 * 1024 * 1024
        private const val MOST_LINES = 200
        private val PICTURE = Regex("data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+")

        /** The recipe's own web page, if a code for a camera can hold it. */
        fun website(r: JsonObject): String? = r.word("url", 801).takeIf { it.length <= 800 && Regex("https://[^\\s<>\"]+").matches(it) }

        private fun JsonObject.word(k: String, most: Int) = ((this[k] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(most)
        private fun JsonObject.lines(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.take(2000)?.ifEmpty { null } }.take(MOST_LINES)
        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

        /** All of it is text from other websites, so nothing goes in without [esc] or a strict pattern. */
        fun html(r: JsonObject): String {
            val name = r.word("t", 200).ifEmpty { "Recipe" }; val about = r.word("about", 200); val url = website(r)
            val picture = (r["img"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("data:image/") && PICTURE.matches(it) }
            val need = r.lines("ing"); val steps = r.lines("steps")
            val source = Pick::class.java.getResourceAsStream("/pages/pick.html")!!.use { String(it.readBytes()) }
            val parts = mapOf(
                "name" to esc(name), "about" to esc(about),
                "picture" to (picture?.let { "<img src=\"$it\" alt=\"\">" } ?: ""),
                "need" to need.joinToString("") { "<li><label><input type=\"checkbox\"><span>${esc(it)}</span></label></li>" },
                "steps" to if (steps.isEmpty()) "" else "<h2>Method</h2><ol id=\"s\">${steps.joinToString("") { "<li>${esc(it)}</li>" }}</ol>",
                "source" to (url?.let { "<p>From <a id=\"w\" href=\"${esc(it)}\" rel=\"noopener noreferrer\">${esc(it.substringAfter("://").substringBefore('/').removePrefix("www."))}</a></p>" } ?: ""),
            )
            // In one go, so words in a recipe that look like a slot stay words.
            // Android refuses a "}" without a backslash. Java on a computer does not.
            return Regex("\\{\\{(\\w+)\\}\\}").replace(source) { parts.getValue(it.groupValues[1]) }
        }
    }
}
