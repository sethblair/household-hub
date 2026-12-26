package hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

/** Which of a Smart Life device's numbered values does what. One device can have several switches. */
@Serializable
data class TuyaPoints(
    val device: String, val switch: Int, val mode: Int? = null,
    val bright: Int? = null, val darkest: Int = 10, val brightest: Int = 1000,
    val warmth: Int? = null, val warmLow: Int = 0, val warmHigh: Int = 1000,
    val color: Int? = null, val wide: Boolean = true,
) {
    val all get() = listOfNotNull(switch, mode, bright, warmth, color)
    val can get() = listOfNotNull("b".takeIf { bright != null }, "k".takeIf { warmth != null }, "c".takeIf { color != null })

    private fun JsonPrimitive.number() = doubleOrNull
    private fun share(v: Double, low: Int, high: Int) = if (high == low) 1.0 else ((v - low) / (high - low)).coerceIn(0.0, 1.0)

    fun reading(v: Map<Int, JsonPrimitive>): Wiz.Reading {
        val hue = color?.takeIf { mode?.let(v::get)?.contentOrNull == "colour" }?.let(v::get)?.contentOrNull?.let(::hsv)
        val b = hue?.let { (it[2] * 100).roundToInt() } ?: bright?.let(v::get)?.number()?.let { (1 + 99 * share(it, darkest, brightest)).roundToInt() }
        val k = if (hue != null) null else warmth?.let(v::get)?.number()?.let { (WARM + (COOL - WARM) * share(it, warmLow, warmHigh)).roundToInt() }
        return Wiz.Reading(v[switch]?.booleanOrNull == true, b?.coerceIn(1, 100), k, hue?.let { rgb(it[0], it[1]) })
    }

    /** [nowB] and [nowC] are what the light shows now, as color and brightness are one value on these lights. */
    fun values(w: Wish, nowB: Int?, nowC: String?): Map<Int, JsonPrimitive> {
        if (w.on == false) return mapOf(switch to JsonPrimitive(false))
        val out = linkedMapOf(switch to JsonPrimitive(true))
        val c = w.c ?: nowC?.takeIf { it.isNotEmpty() && w.k == null }
        if (color != null && c != null && (w.c != null || w.b != null)) {
            mode?.let { out[it] = JsonPrimitive("colour") }
            out[color] = JsonPrimitive(packed(c, (w.b ?: nowB ?: 100) / 100.0))
            return out
        }
        if (w.k != null && warmth != null) {
            mode?.let { out[it] = JsonPrimitive("white") }
            out[warmth] = JsonPrimitive((warmLow + (warmHigh - warmLow) * share(w.k.toDouble(), WARM, COOL)).roundToInt())
        }
        if (w.b != null && bright != null) out[bright] = JsonPrimitive((darkest + (brightest - darkest) * (w.b - 1) / 99.0).roundToInt())
        return out
    }

    /** Older lights use red, green and blue in front of a short form, newer ones a long form alone. */
    private fun packed(hex: String, level: Double): String {
        val p = listOf(1, 3, 5).map { hex.substring(it, it + 2).toInt(16) / 255.0 }
        val max = p.max(); val span = max - p.min()
        val h = when { span == 0.0 -> 0.0; max == p[0] -> 60 * (((p[1] - p[2]) / span + 6) % 6); max == p[1] -> 60 * ((p[2] - p[0]) / span + 2); else -> 60 * ((p[0] - p[1]) / span + 4) }
        val s = if (max == 0.0) 0.0 else span / max
        if (wide) return "%04x%04x%04x".format(h.roundToInt() % 360, (s * 1000).roundToInt(), (level * 1000).roundToInt().coerceAtLeast(10))
        val full = rgb(h, s, level).drop(1)
        return full + "%04x%02x%02x".format(h.roundToInt() % 360, (s * 255).roundToInt(), (level * 255).roundToInt())
    }

    private fun hsv(t: String): List<Double>? = runCatching {
        if (t.length == 12) listOf(t.substring(0, 4).toInt(16).toDouble(), t.substring(4, 8).toInt(16) / 1000.0, t.substring(8, 12).toInt(16) / 1000.0)
        else if (t.length == 14) listOf(t.substring(6, 10).toInt(16).toDouble(), t.substring(10, 12).toInt(16) / 255.0, t.substring(12, 14).toInt(16) / 255.0)
        else null
    }.getOrNull()

    companion object {
        const val WARM = 2700
        const val COOL = 6500
        fun rgb(h: Double, s: Double, v: Double = 1.0): String {
            fun part(n: Int): Int { val k = (n + h / 60) % 6; return (255 * v * (1 - s * minOf(k, 4 - k, 1.0).coerceAtLeast(0.0))).roundToInt().coerceIn(0, 255) }
            return "#%02x%02x%02x".format(part(5), part(3), part(1))
        }
    }
}

/** Tuya's developer service, asked once for the list of devices and the key of each. Access details go there and nowhere else. */
class TuyaCloud(private val roots: List<HttpUrl> = REGIONS.map { "https://$it/".toHttpUrl() }, private val now: () -> Long = System::currentTimeMillis) {
    /** Tuya's own words, for a person to act on. */
    class Said(message: String) : IOException(message)

    data class Part(val name: String, val kind: String, val points: TuyaPoints)
    data class Thing(val id: String, val key: String, val parts: List<Part>)
    data class Answer(val things: List<Thing>, val behindHub: Int, val leftOut: Int)

    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()

    /** A project lives in one of Tuya's regions and nothing says which, so each is asked until one knows the devices. */
    fun things(id: String, secret: String): Answer {
        var said: IOException? = null
        var empty = false
        for (root in roots) try {
            val token = (call(root, id, secret, null, "/v1.0/token?grant_type=1")["result"] as? JsonObject)?.text("access_token") ?: continue
            val list = devices(root, id, secret, token)
            if (list.isEmpty()) { empty = true; continue }
            return sort(root, id, secret, token, list)
        } catch (e: IOException) { if (said !is Said || e is Said && "sign invalid" !in e.message!! && "clientId" !in e.message!!) said = e }
        if (empty) throw Said("The project has no devices yet. In Tuya, link your Smart Life app to it, then try again.")
        throw said ?: IOException("no answer")
    }

    private fun devices(root: HttpUrl, id: String, secret: String, token: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var after = ""
        for (page in 1..20) {
            val r = call(root, id, secret, token, "/v1.0/iot-01/associated-users/devices?" + (if (after.isEmpty()) "" else "last_row_key=$after&") + "size=50")["result"] as? JsonObject ?: break
            out += (r["devices"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            after = r.text("last_row_key")?.takeIf { it.matches(Regex("[A-Za-z0-9_=+/.-]+")) } ?: break
            if (r.text("has_more") != "true") break
        }
        return out.distinctBy { it.text("id") }
    }

    private fun sort(root: HttpUrl, id: String, secret: String, token: String, list: List<JsonObject>): Answer {
        val known = HashMap<String, List<JsonObject>>()
        var hub = 0; var left = 0
        val things = list.mapNotNull { d ->
            val device = d.text("id")?.takeIf { it.matches(Regex("[A-Za-z0-9]{8,40}")) } ?: return@mapNotNull null
            val key = d.text("local_key").orEmpty()
            if (d.text("sub") == "true") { hub++; return@mapNotNull null }
            if (d.text("category") in APART || key.length != 16) { left++; return@mapNotNull null }
            // Devices of one model all work the same way.
            val spec = known.getOrPut(d.text("product_id") ?: device) {
                val r = call(root, id, secret, token, "/v1.1/devices/$device/specifications")["result"] as? JsonObject
                listOf("functions", "status").flatMap { (r?.get(it) as? JsonArray).orEmpty() }.mapNotNull { it as? JsonObject }
            }
            val parts = parts(device, d.text("name")?.trim()?.take(36)?.ifEmpty { null } ?: "Smart Life device", spec)
            if (parts.isEmpty()) { left++; null } else Thing(device, key, parts)
        }
        return Answer(things, hub, left)
    }

    private fun call(root: HttpUrl, id: String, secret: String, token: String?, path: String): JsonObject {
        val t = now().toString()
        val text = id + token.orEmpty() + t + "GET\n" + EMPTY + "\n\n" + path
        val sign = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }.doFinal(text.toByteArray()).joinToString("") { "%02X".format(it) }
        val r = Request.Builder().url(root.resolve(path)!!).header("client_id", id).header("sign", sign).header("t", t).header("sign_method", "HMAC-SHA256")
        if (token != null) r.header("access_token", token)
        http.newCall(r.build()).execute().use { a ->
            val source = a.body!!.source()
            if (a.code != 200 || source.request(MAX + 1L)) throw IOException("Tuya gave an unexpected answer.")
            val body = runCatching { Json.parseToJsonElement(source.readUtf8()) as JsonObject }.getOrElse { throw IOException("Tuya gave an unexpected answer.") }
            if (body.text("success") != "true") throw Said(body.text("msg")?.filterNot { it.isISOControl() }?.take(200)?.ifBlank { null } ?: "Tuya refused.")
            return body
        }
    }

    companion object {
        private val REGIONS = listOf("openapi.tuyaus.com", "openapi-ueaz.tuyaus.com", "openapi.tuyaeu.com", "openapi-weaz.tuyaeu.com", "openapi.tuyain.com", "openapi-sg.iotbing.com")
        private val EMPTY = MessageDigest.getInstance("SHA-256").digest(ByteArray(0)).joinToString("") { "%02x".format(it) }
        private const val MAX = 4 * 1024 * 1024
        /** Locks, garage doors, alarms, heaters, ovens and water valves stay off a screen that anyone can touch. */
        private val APART = setOf("ms", "jtmspro", "jtmsbh", "mk", "videolock", "photolock", "ckmkzq", "mal", "qn", "rs", "wk", "wkf", "kt", "ktkzq", "sfkzq", "ggq", "mb", "dr", "cl", "clkg", "sp", "kqzg", "cwwsq")
        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

        fun parts(device: String, name: String, spec: List<JsonObject>): List<Part> {
            val by = spec.mapNotNull { s -> s.text("code")?.let { c -> s.text("dp_id")?.toIntOrNull()?.let { c to it } } }.toMap()
            fun range(code: String?): Pair<Int, Int>? = spec.firstOrNull { it.text("code") == code }?.text("values")?.let { v ->
                runCatching { (Json.parseToJsonElement(v) as JsonObject).let { it.text("min")!!.toDouble().toInt() to it.text("max")!!.toDouble().toInt() } }.getOrNull()
            }
            fun first(vararg codes: String) = codes.firstOrNull { it in by }
            val lights = by.keys.filter { it.matches(Regex("switch_led(_\\d)?")) }.sorted().map { code ->
                val n = code.removePrefix("switch_led")
                val b = first("bright_value$n", "bright_value_v2$n", "bright_value_v2").takeIf { n.isEmpty() || it?.endsWith(n) == true }
                val k = if (n.isEmpty()) first("temp_value_v2", "temp_value") else null
                val c = if (n.isEmpty()) first("colour_data_v2", "colour_data") else null
                val (low, high) = range(b) ?: (10 to 1000)
                val (warm, cool) = range(k) ?: (0 to 1000)
                TuyaPoints(device, by.getValue(code), if (n.isEmpty()) by["work_mode"] else null, b?.let(by::getValue), low, high, k?.let(by::getValue), warm, cool, c?.let(by::getValue), c == "colour_data_v2" || (c?.let(by::getValue) ?: 24) >= 20)
            }
            val switches = by.keys.filter { it.matches(Regex("switch(_\\d|_usb\\d)?")) }.sorted().map { TuyaPoints(device, by.getValue(it)) }
            val found = lights.map { "light" to it } + switches.map { "plug" to it }
            return found.distinctBy { it.second.switch }.mapIndexed { i, (kind, p) -> Part(if (found.size > 1) "$name ${i + 1}" else name, kind, p) }
        }
    }
}
