package hub

import kotlinx.serialization.json.*

/**
 * Screens put parts of the shared documents into their pages. Titles and other words are escaped there. This is a second
 * guard for the parts that go in as they are: ids, colors and the text of notes. It runs on everything a screen or a
 * backup brings, so one bad screen cannot run code on the others.
 */
object Clean {
    private const val LONGEST_NOTE = 1_000_000
    private const val DEEPEST = 40
    private val COLOR = Regex("#[0-9a-fA-F]{3,8}|[a-zA-Z]{1,20}")
    /** Pages expect a color where there was one, so a bad one is replaced and not left out. */
    private val GRAY = JsonPrimitive("#6b7280")
    /** Where `c` is a color. Elsewhere it can mean something else. */
    private val COLORED = setOf("events", "eventTags", "tags", "boards", "board")

    fun doc(key: String, value: JsonElement): JsonElement = shaped(key, walk(value, key in COLORED, key == "notes", 0) ?: JsonNull)

    /** One broken date or place can stop a whole page from drawing, on every screen. */
    private fun shaped(key: String, v: JsonElement): JsonElement {
        if (v !is JsonArray) return v
        fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        fun JsonObject.day(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.let { runCatching { java.time.LocalDate.parse(it.content) }.getOrNull() }
        return when (key) {
            "events" -> JsonArray(v.filter { e -> e is JsonObject && e.day("day") != null && listOf("s", "e").all { k -> e.number(k)?.let { it in 0.0..1440.0 } == true } })
            "todos" -> JsonArray(v.filterIsInstance<JsonObject>().map { r -> if (r["due"].let { it == null || it == JsonNull } || r.day("due") != null) r else JsonObject(r + ("due" to JsonNull)) })
            "places" -> JsonArray(v.filter { p -> p is JsonObject && (p.number("latitude") ?: p.number("la"))?.let { it in -90.0..90.0 } == true && (p.number("longitude") ?: p.number("lo"))?.let { it in -180.0..180.0 } == true })
            else -> v
        }
    }

    private fun walk(e: JsonElement, colored: Boolean, notes: Boolean, depth: Int): JsonElement? = when {
        depth > DEEPEST -> null
        e is JsonArray -> JsonArray(e.mapNotNull { walk(it, colored, notes, depth + 1) })
        e is JsonObject -> if (e["id"].let { it != null && !id(it) }) null else JsonObject(e.mapNotNull { (k, v) ->
            when {
                colored && k == "c" && v is JsonPrimitive && v != JsonNull && !(v.isString && COLOR.matches(v.content)) -> k to GRAY
                notes && k == "b" && v is JsonPrimitive && v.isString -> k to JsonPrimitive(Notes.clean(v.content, LONGEST_NOTE))
                else -> walk(v, colored, notes, depth + 1)?.let { k to it }
            }
        }.toMap())
        else -> e
    }

    /** Pages always write ids between double quotes. Some ids are names, so an apostrophe is fine. */
    private fun id(e: JsonElement) = e is JsonPrimitive && e.content.length <= 300 && e.content.none { it in "<>\"" || it.isISOControl() }
}
