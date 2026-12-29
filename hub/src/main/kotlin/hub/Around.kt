package hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.time.*
import java.util.concurrent.ConcurrentHashMap

/**
 * What is on nearby. The household lists the pages to read; none are built in, so the code says nothing about where
 * anyone lives. It reads calendar feeds, and the school closings list that some local news sites have. That list is an
 * ordinary web page and can change without notice, so anything unexpected is an error that the screens show, never an
 * empty list.
 */
class Around(
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val fetch: (String) -> String = { String(Recipes.get(it, MAX_PAGE, "text/calendar,text/html;q=0.9").bytes, Charsets.UTF_8) },
) {
    private class Kept(val lock: Mutex = Mutex()) { @Volatile var tried = 0L; @Volatile var failed = false; @Volatile var good: JsonObject? = null }

    private val kept = ConcurrentHashMap<String, Kept>()

    /** The last good answer, marked `old` when the page cannot be read right now. Null when there never was one. */
    suspend fun read(url: String): JsonObject? {
        if (kept.size > MOST_PAGES) kept.clear()
        val k = kept.computeIfAbsent(url) { Kept() }
        return k.lock.withLock {
            val wait = if (k.failed) RETRY_MS else if (k.good?.get("kind")?.jsonPrimitive?.content == "closings") CLOSINGS_MS else EVENTS_MS
            if (k.tried == 0L || now() - k.tried >= wait) {
                val fresh = withContext(Dispatchers.IO) { runCatching { load(url) }.getOrNull() }
                k.tried = now(); k.failed = fresh == null
                if (fresh != null) k.good = fresh
            }
            k.good?.let { if (k.failed) JsonObject(it + ("old" to JsonPrimitive(true))) else it }
        }
    }

    private fun load(url: String): JsonObject {
        val page = address(url)
        val text = fetch(page)
        val today = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        // Working out a large calendar takes a lot of memory, so that happens one at a time. Downloads still run side by side.
        return when {
            text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("BEGIN:VCALENDAR") -> answer("events", synchronized(kept) { feed(text, today) }, name = NAME.find(text)?.groupValues?.get(1)?.replace("\\", "")?.let(::plain))
            "article-content--wrap closings" in text -> answer("closings", closings(text), Regex("Update (\\d[\\d/]{5,9} [\\d:]{4,8} [AP]M)").find(text)?.groupValues?.get(1))
            else -> error("nothing to read there")
        }
    }

    private fun answer(kind: String, items: List<JsonObject>, listed: String? = null, name: String? = null) = buildJsonObject {
        put("kind", kind); put("at", now()); name?.ifBlank { null }?.let { put("name", it) }; listed?.let { put("listed", it) }; put("items", JsonArray(items.take(MOST_ITEMS)))
    }

    private fun feed(text: String, today: LocalDate): List<JsonObject> {
        val z = zone(); val from = today.atStartOfDay(z).toInstant().toEpochMilli(); val to = today.plusDays(DAYS).atStartOfDay(z).toInstant().toEpochMilli()
        val read = Ics.items(text, 0, from, to, z, MOST_STEPS)
        check(!read.over) { "a calendar that asks for too much" }
        val more = Ics.about(text)
        return read.items.sortedBy { it.begin }.mapNotNull { e ->
            if (e.title.isBlank()) return@mapNotNull null
            // Nothing nearby lasts longer than a year, and a made-up length can be past what a screen can count to.
            val stop = minOf(e.end, e.begin + LONGEST_MS)
            if (stop < from && e.begin < from && !e.allDay) return@mapNotNull null
            // A day is told in UTC. It must not have ended before today started here.
            val day = if (e.allDay) Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate() else null
            val last = if (e.allDay) Instant.ofEpochMilli(stop).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1) else null
            if (last != null && last < today) return@mapNotNull null
            val x = more[e.uid]
            item(plain(e.title), plain(e.place), plain(e.notes), x?.categories.orEmpty(), x?.url, day, last, e.begin, stop)
        }
    }

    private fun closings(html: String): List<JsonObject> = html.split("class=\"listing__org\">").drop(1).mapNotNull { e ->
        val name = plain(e.substringBefore("</")).ifBlank { null } ?: return@mapNotNull null
        buildJsonObject { put("t", name.take(200)); put("n", between(e, "class=\"listing__notice\">", "</")?.let(::plain).orEmpty().take(300)) }
    }

    companion object {
        private const val MAX_PAGE = 4 * 1024 * 1024
        private const val EVENTS_MS = 2 * 3600_000L
        private const val CLOSINGS_MS = 10 * 60_000L
        private const val RETRY_MS = 10 * 60_000L
        private const val MOST_PAGES = 60
        private const val MOST_ITEMS = 800
        private const val MOST_STEPS = 500_000L
        private const val DAYS = 60L
        /** What a feed calls itself. */
        private val NAME = Regex("^X-WR-CALNAME[^:\\r\\n]{0,80}:([^\\r\\n]{1,200})", RegexOption.MULTILINE)
        private const val LONGEST_MS = 366 * 24 * 3600_000L

        /** People paste the page they look at. Where that page has a feed at a known place, use the feed. */
        fun address(url: String): String {
            val u = if (url.startsWith("webcal://", ignoreCase = true)) "https://" + url.drop(9) else url
            val host = between(u, "https://", "/") ?: return u
            val cid = Regex("[?&]cid=(\\d{1,9})").find(u)?.groupValues?.get(1)
            return if (host.endsWith(".libcal.com") && cid != null) "https://$host/ical_subscribe.php?src=p&cid=$cid" else u
        }

        private fun item(title: String, place: String, notes: String, category: String, url: String?, day: LocalDate?, last: LocalDate?, begin: Long, end: Long) = buildJsonObject {
            put("t", title.take(200)); put("p", place.take(200)); put("n", notes.take(1500)); put("c", category.take(120))
            url?.takeIf { it.startsWith("https://") && it.length <= 500 }?.let { put("u", it) }
            if (day != null) { put("day", day.toString()); put("last", (last ?: day).toString()) } else { put("s", begin); put("e", end) }
        }

        private fun between(s: String, a: String, b: String): String? {
            val i = s.indexOf(a).takeIf { it >= 0 } ?: return null
            return s.indexOf(b, i + a.length).takeIf { it >= 0 }?.let { s.substring(i + a.length, it) }
        }

        private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "ndash" to "–", "mdash" to "—")

        /** Words only: tags out, entities read, spaces tidied. Screens still escape the result. */
        fun plain(s: String): String {
            val out = StringBuilder(); var i = 0; var closes = true
            while (i < s.length) {
                val c = s[i]
                if (c == '<' && closes && i + 1 < s.length && (s[i + 1].isLetter() || s[i + 1] == '/')) {
                    val end = s.indexOf('>', i)
                    if (end >= 0) { out.append(if (s.startsWith("<br", i, true) || s.startsWith("</p", i, true)) '\n' else ' '); i = end + 1; continue }
                    closes = false
                }
                if (c == '&') {
                    val end = (i + 2..minOf(i + 9, s.length - 1)).firstOrNull { s[it] == ';' } ?: -1
                    val name = if (end > 0) s.substring(i + 1, end) else ""
                    val code = if (name.startsWith("#x", true)) name.drop(2).toIntOrNull(16) else if (name.startsWith("#")) name.drop(1).toIntOrNull() else null
                    val said = NAMED[name] ?: code?.takeIf { it in 32..0xFFFF && !it.toChar().isSurrogate() }?.toChar()?.toString()
                    if (said != null) { out.append(said); i = end + 1; continue }
                }
                out.append(if (c.isISOControl() && c != '\n' || c == '\u00A0') ' ' else c); i++
            }
            return out.split('\n').joinToString("\n") { l -> l.split(' ').filter { it.isNotEmpty() }.joinToString(" ") }.split('\n')
                .fold(mutableListOf<String>()) { l, x -> if (x.isNotEmpty() || l.lastOrNull()?.isNotEmpty() == true) l += x; l }.joinToString("\n").trim()
        }
    }
}
