package hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.Month
import kotlin.math.*

/**
 * Five days of US tree, grass and weed pollen from Kleenex's public pollen page.
 * A web page may not read that site itself, so the hub reads it for the screens. It is not an official
 * service and can change without notice, so anything unexpected counts as "not available", never as "low".
 */
class Pollen(
    private val now: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
    private val fetch: (String) -> String = ::download,
) {
    private class Kept(val at: Long, val value: JsonObject?)

    private val kept = LinkedHashMap<String, Kept>()
    private val lock = Mutex()

    /** Null when the site has nothing for this place. The place name is all that is sent. */
    suspend fun at(name: String, lat: Double, lon: Double): JsonObject? = lock.withLock {
        val key = "$name|${(lat * 10).roundToInt()}|${(lon * 10).roundToInt()}"
        kept[key]?.let { if (now() - it.at < if (it.value != null) KEEP_MS else RETRY_MS) return@withLock it.value }
        val value = withContext(Dispatchers.IO) {
            runCatching { read(fetch(SOURCE + URLEncoder.encode(name, "UTF-8")), lat, lon) }.getOrNull()
        }
        kept.remove(key)
        kept[key] = Kept(now(), value)
        while (kept.size > 20) kept.remove(kept.keys.first())
        value
    }

    private fun read(html: String, lat: Double, lon: Double): JsonObject? {
        fun hidden(id: String) = Regex("id=\"$id\"[^>]*value=\"([^\"]*)\"").find(html)?.groupValues?.get(1)
        val la = hidden("pollenlat")?.toDoubleOrNull() ?: return null
        val lo = hidden("pollenlng")?.toDoubleOrNull() ?: return null
        // The site looks places up by name, so make sure it found the right town.
        if (km(lat, lon, la, lo) > 60) return null
        val days = html.split("class=\"date-heading\">").drop(1).map { day(it) ?: return null }
        if (days.isEmpty()) return null
        return buildJsonObject { put("at", now()); put("days", JsonArray(days)) }
    }

    private fun day(part: String): JsonObject? {
        val (month, number) = Regex("\\|\\s*\\w+ (\\w+) (\\d{1,2})\\s*<").find(part)?.destructured ?: return null
        val m = Month.values().firstOrNull { it.name.equals(month, ignoreCase = true) } ?: return null
        // The page leaves out the year. Take the one that lands closest to today.
        val date = (-1..1).mapNotNull { runCatching { LocalDate.of(today().year + it, m, number.toInt()) }.getOrNull() }
            .minByOrNull { abs(it.toEpochDay() - today().toEpochDay()) } ?: return null
        val kinds = listOf("tree" to "TreesRiskData", "grass" to "GrassRiskData", "weed" to "WeedsRiskData").map { (k, id) ->
            val level = LEVELS.indexOf(Regex("data-id=\"$id\"[^>]*value=\"([^\"]*)\"").find(part)?.groupValues?.get(1))
            if (level < 0) return null
            k to buildJsonObject {
                put("level", level)
                Regex("$k-ppm\">\\s*(\\d+)").find(part)?.let { put("ppm", it.groupValues[1].toInt()) }
                Regex("$k-type\">\\s*([A-Za-z/ ,-]{1,80}?)\\s*<").find(part)?.let { put("from", it.groupValues[1]) }
            }
        }
        return buildJsonObject { put("date", date.toString()); kinds.forEach { (k, v) -> put(k, v) } }
    }

    companion object {
        private const val SOURCE = "https://www.kleenex.com/api/sitecore/Pollen/GetPollenContentNACity?city="
        private const val KEEP_MS = 3 * 3600_000L
        private const val RETRY_MS = 10 * 60_000L
        private const val MAX_PAGE = 512 * 1024
        private val LEVELS = listOf("low", "moderate", "high", "very-high")

        private fun km(a: Double, b: Double, c: Double, d: Double): Double {
            val x = Math.toRadians(d - b) * cos(Math.toRadians((a + c) / 2))
            return 6371 * hypot(x, Math.toRadians(c - a))
        }

        private fun download(url: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000
                c.readTimeout = 12000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "HouseholdHub/0.1")
                check(c.responseCode == 200)
                return c.inputStream.use { s ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); check(out.size() <= MAX_PAGE) }
                    out.toString("UTF-8")
                }
            } finally { c.disconnect() }
        }
    }
}
