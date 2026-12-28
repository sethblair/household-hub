package hub

import kotlinx.serialization.json.*

/**
 * What each screen keeps for itself, such as its theme, rail and home layout. The screen has its own copy, but a browser
 * can lose that in a power cut, so the hub keeps one too. Screens get only their own, or copy another's when someone asks.
 */
class Looks(private val store: Store) {
    private fun all() = store.local(FILE) ?: JsonObject(emptyMap())

    /** Cleaned on the way out as well, because an older version may have saved something bad. */
    fun of(device: String): JsonObject = (all()[device] as? JsonObject)?.let { o -> JsonObject(o + ("values" to clean(o["values"]!!.jsonObject))) } ?: buildJsonObject { put("rev", 0) }
    private fun clean(values: JsonObject) = JsonObject(values.filterKeys { it in OWN }.mapValues { (k, v) -> Clean.doc(k, v) }.filterValues { it != JsonNull })
    fun has(device: String) = device in all()

    /** Returns the new revision, by which a screen knows whether its own copy or this one is newer. */
    @Synchronized fun save(device: String, values: JsonObject, pages: JsonObject): Long {
        val rev = (of(device)["rev"]!!.jsonPrimitive.long) + 1
        // The weather pages read these from the browser as text, so they stay text.
        val texts = pages.filter { (k, v) -> k in PAGES && v is JsonPrimitive && v.isString && v.content.length <= 20_000 }
        val here = store.devices().mapTo(HashSet()) { it.id }
        store.saveLocal(FILE, JsonObject(all().filterKeys { it in here } + (device to buildJsonObject {
            put("rev", rev); put("values", clean(values)); put("pages", JsonObject(texts))
        })))
        return rev
    }

    /** False when there is nothing to copy. */
    fun copy(from: String, to: String): Boolean {
        val o = all()[from] as? JsonObject ?: return false
        save(to, o["values"]!!.jsonObject, o["pages"]!!.jsonObject)
        return true
    }

    companion object {
        private const val FILE = "looks"
        /** The same names as in start.js. */
        val OWN = setOf("saver", "theme", "motion", "vol", "hview", "home", "briefGone", "snd", "screen", "sound", "rail", "aps", "bcur")
        val PAGES = setOf("wx-early", "wx-lines", "wx-gone", "wx-pollen")
    }
}
