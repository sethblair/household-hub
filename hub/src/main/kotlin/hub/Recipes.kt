package hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Reads the recipe from a web page someone chose. Most recipe sites describe theirs in schema.org data for
 * search engines, and only that part is used. A web page may not read another site itself, so the hub does.
 * Only public https addresses are contacted, never anything on the home network.
 */
class Recipes(private val fetch: (String, Int) -> Page = ::download) {
    class Page(val type: String, val bytes: ByteArray)

    /** Null when the page has no recipe. Throws when the page cannot be read. Without [picture] it is quicker. */
    suspend fun read(url: String, picture: Boolean = true): JsonObject? = withContext(Dispatchers.IO) {
        val found = recipe(String(fetch(url, MAX_PAGE).bytes, Charsets.UTF_8)) ?: return@withContext null
        val kept = found.filterKeys { it in FIELDS && it != "image" }
        val image = if (!picture) null else imageUrl(found["image"])?.let { runCatching { picture(URI(url).resolve(it).toString()) }.getOrNull() }
        JsonObject(if (image == null) kept else kept + ("image" to JsonPrimitive(image)))
    }

    private fun recipe(html: String): JsonObject? = scripts(html).firstNotNullOfOrNull { text ->
        runCatching { LOOSE.parseToJsonElement(text.trim()) }.getOrNull()?.let { find(it, 0) }
    }

    /** Only ever moves forward, so a hostile page cannot make it slow. */
    private fun scripts(html: String): Sequence<String> = sequence {
        var at = 0
        while (true) {
            val open = html.indexOf("<script", at, ignoreCase = true).takeIf { it >= 0 } ?: break
            val start = html.indexOf('>', open).takeIf { it >= 0 } ?: break
            val end = html.indexOf("</script", start, ignoreCase = true).takeIf { it >= 0 } ?: break
            if (html.substring(open, minOf(start, open + 2000)).contains("application/ld+json", ignoreCase = true)) yield(html.substring(start + 1, end))
            at = end
        }
    }

    private fun find(e: JsonElement, depth: Int): JsonObject? = when {
        depth > 6 -> null
        e is JsonArray -> e.firstNotNullOfOrNull { find(it, depth + 1) }
        e is JsonObject -> if (isRecipe(e["@type"])) e else listOf("@graph", "mainEntity", "mainEntityOfPage").firstNotNullOfOrNull { k -> e[k]?.let { find(it, depth + 1) } }
        else -> null
    }

    private fun isRecipe(t: JsonElement?): Boolean = when (t) {
        is JsonPrimitive -> t.content.substringAfterLast('/') == "Recipe"
        is JsonArray -> t.any(::isRecipe)
        else -> false
    }

    private fun imageUrl(e: JsonElement?): String? = when (e) {
        is JsonPrimitive -> e.contentOrNull
        is JsonArray -> e.firstOrNull()?.let(::imageUrl)
        is JsonObject -> imageUrl(e["url"])
        else -> null
    }

    private fun picture(url: String): String? {
        val p = fetch(url, MAX_PICTURE)
        val type = p.type.substringBefore(';').trim().lowercase()
        return if (type in PICTURES) "data:$type;base64," + Base64.getEncoder().encodeToString(p.bytes) else null
    }

    companion object {
        private const val MAX_PAGE = 6 * 1024 * 1024
        /** For one page with all its redirects. A phone waits a minute for its answer, and that can take several pages. */
        private const val LONGEST_MS = 15_000L
        private const val MAX_PICTURE = 6 * 1024 * 1024
        private val PICTURES = setOf("image/jpeg", "image/png", "image/webp")
        private val FIELDS = setOf("name", "image", "recipeIngredient", "ingredients", "recipeInstructions", "recipeYield", "totalTime", "prepTime", "cookTime", "recipeCuisine")
        private val LOOSE = Json { isLenient = true }

        /** An https address on the usual port, whose every address is out on the public internet. */
        fun allowed(url: String, lookup: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): Boolean {
            val u = runCatching { URI(url) }.getOrNull() ?: return false
            val host = u.host ?: return false
            if (!u.scheme.equals("https", ignoreCase = true) || u.userInfo != null || u.port !in setOf(-1, 443)) return false
            val all = runCatching { lookup(host) }.getOrNull() ?: return false
            return all.isNotEmpty() && all.all(::isPublic)
        }

        /** Whether this device can find a website at all. When it cannot, the link is not to blame. */
        fun found(url: String, lookup: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }) =
            runCatching { lookup(URI(url).host).isNotEmpty() }.getOrDefault(false)

        private fun isPublic(a: InetAddress): Boolean {
            if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            val b = a.address.map { it.toInt() and 0xff }
            return if (b.size == 4) !(b[0] == 0 || b[0] == 100 && b[1] in 64..127 || b[0] == 192 && b[1] == 0 && b[2] == 0 || b[0] == 198 && b[1] in 18..19 || b[0] >= 240)
            // Global unicast only, without the 6to4 and Teredo ranges, which can wrap a private address.
            else b[0] and 0xe0 == 0x20 && !(b[0] == 0x20 && b[1] == 0x02) && !(b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0)
        }

        // The address is looked up once and only a public answer is used, so a name cannot change where it points after the check.
        private val http by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(LONGEST_MS, TimeUnit.MILLISECONDS)
                .dns(object : Dns {
                    override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname).also { if (it.isEmpty() || !it.all(::isPublic)) throw java.net.UnknownHostException("not a public address") }
                }).build()
        }

        private fun download(url: String, max: Int) = get(url, max, "text/html,image/jpeg,image/png,image/webp;q=0.9")

        /** Reads one public page or file. Also used for local events. */
        internal fun get(start: String, max: Int, accept: String): Page {
            var url = start.toHttpUrl()
            val end = System.nanoTime() + LONGEST_MS * 1_000_000
            repeat(6) {
                // Each stop on the way is checked, so a public page cannot send the hub to a private one.
                require(allowed(url.toString())) { "address not allowed" }
                val left = (end - System.nanoTime()) / 1_000_000
                check(left > 0) { "too slow" }
                val call = http.newCall(Request.Builder().url(url).header("User-Agent", "HouseholdHub/0.1").header("Accept", accept).build())
                call.timeout().timeout(left, TimeUnit.MILLISECONDS)
                call.execute().use { r ->
                    if (r.code in setOf(301, 302, 303, 307, 308)) {
                        url = r.header("Location")?.let(url::resolve) ?: error("redirect to nowhere")
                        return@repeat
                    }
                    check(r.code == 200) { "status ${r.code}" }
                    val source = r.body!!.source()
                    check(!source.request(max + 1L)) { "too big" }
                    return Page(r.header("Content-Type").orEmpty(), source.readByteArray())
                }
            }
            error("too many redirects")
        }
    }
}
