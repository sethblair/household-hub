package hub

import io.nayuki.qrcodegen.QrCode
import kotlinx.serialization.json.*

/**
 * Recipe links shared from a phone. The phone's share button opens one address that holds its own key, followed by the link.
 * That key can add a recipe link and nothing else: it reads no household data and does not work as a paired screen.
 */
object Share {
    const val KIND = "share"
    /** Links waiting for a screen to turn them into recipes. */
    const val DOC = "mealin"
    /** Enough for a busy evening, and a stuck phone cannot fill the hub. */
    const val MOST = 20
    private const val LONGEST = 2000
    private val START = Regex("https?://", RegexOption.IGNORE_CASE)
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

    /** Null when it is already waiting or already a recipe. */
    fun add(waiting: List<JsonElement>, recipes: JsonElement?, url: String, title: String, id: String = randomToken(8)): JsonArray? {
        fun has(l: List<JsonElement>, k: String) = l.any { ((it as? JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull == url }
        if (has(waiting, "u") || has((recipes as? JsonArray).orEmpty(), "url")) return null
        return JsonArray(waiting + buildJsonObject { put("id", id); put("u", url); put("t", title) })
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
