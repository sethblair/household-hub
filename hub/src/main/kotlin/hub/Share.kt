package hub

import io.nayuki.qrcodegen.QrCode
import kotlinx.serialization.json.*

/**
 * What a phone shares: a recipe's web page, a calendar for Around town, or a list of such calendars. The phone's share button
 * opens one address that holds its own key, followed by the link or list. That key can add these and nothing else: it reads no
 * household data and does not work as a paired screen.
 */
object Share {
    const val KIND = "share"
    /** Links waiting for a screen to turn them into recipes. */
    const val DOC = "mealin"
    /** Enough for a busy evening, and a stuck phone cannot fill the hub. */
    const val MOST = 20
    /** Where Around town keeps its sources, see around.js. */
    const val SOURCES = "around"
    const val MOST_SOURCES = 40
    /** One share. The hub reads every calendar before it adds it, so a list cannot be endless. */
    const val MOST_LINES = 12
    /** Encoded, as it arrives. */
    const val MOST_SENT = 6000
    private const val LONGEST = 2000
    private val START = Regex("(https?|webcal)://", RegexOption.IGNORE_CASE)
    private val WHOLE = Regex("(https?|webcal)://[^\\s<>\"|]+", RegexOption.IGNORE_CASE)
    private val END = Regex("%20|%0A|%0D|[\\s+<>\"]", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^<>]{0,200}>")

    /**
     * The link in what the phone sent. A phone puts it at the end as it is, so its own "&" and "?" belong to it. Some apps
     * share words around the link, and some phones encode all of it.
     */
    fun link(sent: String): String? {
        val s = if (START.containsMatchIn(sent)) sent else runCatching { java.net.URLDecoder.decode(sent, "UTF-8") }.getOrNull() ?: return null
        val from = s.substring(START.find(s)?.range?.first ?: return null)
        val url = from.substring(0, END.find(from)?.range?.first ?: from.length).substringBefore('#')
        return ("https://" + url.substringAfter("://")).takeIf { it.length in 12..LONGEST }
    }

    /** One line of a shared list. [name] and [words] are empty when only a link came. */
    data class Line(val url: String, val name: String = "", val words: String = "")

    /**
     * Everything in what the phone sent. A line can be "Name | link | words to watch for", as on the Sources panel, or any words
     * with a link in them. One plain link gives one line. [key] is the button's own, in case that was sent too.
     */
    fun lines(sent: String, key: String = ""): List<Line> {
        if (sent.length > MOST_SENT) return emptyList()
        // Out of its wrapping the rest is plain text. It is encoded again, so that a list is still read as a list.
        if (key.isNotEmpty() && key in sent) return lines(java.net.URLEncoder.encode(without(key, sent), "UTF-8").replace("+", "%20"))
        // Not encoded: a link as it is, so every "%" and "&" in it is its own.
        if (START.containsMatchIn(sent)) return listOfNotNull(link(sent)?.let { Line(it) })
        val text = decoded(sent) ?: return emptyList()
        return text.lines().flatMap { line ->
            val parts = line.split('|').map { it.trim() }
            val at = parts.indexOfFirst { WHOLE.matches(it) }
            if (at >= 0 && parts.size > 1) listOfNotNull(tidy(parts[at])?.let { Line(it, if (at > 0) short(parts[0], 40) else "", short(parts.drop(at + 1).filter { w -> w.isNotEmpty() }.joinToString(", "), 200)) })
            else WHOLE.findAll(line).mapNotNull { m -> tidy(m.value)?.let { Line(it) } }.toList()
        }.distinctBy { it.url }
    }

    /**
     * The button's own address can end up in what it sends, when it is pasted into the wrong step of the shortcut. It is taken out
     * wherever it is and however often it was encoded, and what is left is what was shared. Blank when that is nothing.
     */
    private fun without(key: String, sent: String): String {
        val own = Regex("(https?://[^/\\s]{1,200})?/send/" + Regex.escape(key) + "((\\?|%3F)link(=|%3D)?)?", RegexOption.IGNORE_CASE)
        var text = sent
        repeat(4) {
            text = own.replace(text, " ")
            if (START.containsMatchIn(text) || text.isBlank()) return text.trim()
            text = decoded(text) ?: return ""
        }
        return ""
    }

    // A "+" is a plus here. Only forms use it for a space.
    private fun decoded(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrNull()

    private fun tidy(url: String) = ("https://" + url.substringAfter("://").substringBefore('#')).takeIf { it.length in 12..LONGEST }
    private fun short(s: String, most: Int) = s.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(most).trim()

    /** Null when that calendar is already there. Two addresses that lead to the same feed are one calendar. */
    fun source(have: List<JsonElement>, x: Line, called: String, id: String = randomToken(8)): JsonArray? {
        if (have.any { e -> ((e as? JsonObject)?.get("u") as? JsonPrimitive)?.contentOrNull?.let(Around::address) == Around.address(x.url) }) return null
        return JsonArray(have + buildJsonObject { put("id", id); put("n", called); put("u", x.url); if (x.words.isNotEmpty()) put("w", x.words) })
    }

    /** What to call a calendar: the name in the list, else its own, else its website. */
    fun called(x: Line, own: String?) = x.name.ifEmpty { short(own.orEmpty(), 40) }.ifEmpty { x.url.substringAfter("://").substringBefore('/').removePrefix("www.").take(40) }

    /**
     * Null when it is already waiting. One that is already a recipe goes in too, so the tablet opens it. [at] is when it was
     * sent, so that a tablet that was off for a while does not open an old one.
     */
    fun add(waiting: List<JsonElement>, url: String, title: String, at: Long, id: String = randomToken(8)): JsonArray? {
        if (waiting.any { ((it as? JsonObject)?.get("u") as? JsonPrimitive)?.contentOrNull == url }) return null
        return JsonArray(waiting + buildJsonObject { put("id", id); put("u", url); put("t", title); put("at", at) })
    }

    /** The name as plain words, for the message on the phone. */
    fun title(e: JsonElement?): String = (e as? JsonPrimitive)?.contentOrNull.orEmpty().take(1000).replace(TAG, "")
        .replace("&#39;", "'").replace("&#039;", "'").replace("&rsquo;", "’").replace("&quot;", "\"").replace("&amp;", "&").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Recipe" }

    /** Dark squares as one drawing path, and how many squares there are on each side. */
    fun qr(text: String): Pair<Int, String> {
        val q = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
        return q.size to buildString { for (y in 0 until q.size) for (x in 0 until q.size) if (q.getModule(x, y)) append("M$x ${y}h1v1h-1z") }
    }
}
