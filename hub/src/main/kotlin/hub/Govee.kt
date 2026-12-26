package hub

import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Govee's public developer service, https://developer.govee.com. The key goes there and nowhere else. */
class Govee(private val root: HttpUrl = "https://openapi.api.govee.com/".toHttpUrl()) {
    class KeyRefused : IOException("Govee did not accept the key.")
    class Busy : IOException("Govee asked for fewer requests. Try again in a minute.")

    data class Thing(val sku: String, val device: String, val name: String, val kind: String, val can: List<String>, val warmest: Int, val coolest: Int)
    data class Reading(val online: Boolean, val on: Boolean, val brightness: Int?, val kelvin: Int?, val color: String?)

    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()

    fun things(key: String): List<Thing> = (call(key, "router/api/v1/user/devices", null)["data"] as? JsonArray).orEmpty().mapNotNull { e ->
        val d = e as? JsonObject ?: return@mapNotNull null
        val caps = (d["capabilities"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associateBy { it.text("instance").orEmpty() }
        val sku = d.text("sku") ?: return@mapNotNull null
        val id = d.text("device") ?: return@mapNotNull null
        // Without an on and off switch there is nothing to control, such as a thermometer.
        if ("powerSwitch" !in caps) return@mapNotNull null
        val light = d.text("type").orEmpty().let { it.endsWith(".light") || it.isEmpty() && "brightness" in caps }
        val warmth = ((caps["colorTemperatureK"]?.get("parameters") as? JsonObject)?.get("range") as? JsonObject)
        val can = if (!light) emptyList() else listOfNotNull("b".takeIf { "brightness" in caps }, "k".takeIf { "colorTemperatureK" in caps }, "c".takeIf { "colorRgb" in caps })
        Thing(sku, id, d.text("deviceName")?.take(60)?.ifBlank { null } ?: "Govee $sku", if (light) "light" else "plug", can, warmth?.number("min") ?: 2000, warmth?.number("max") ?: 9000)
    }

    fun read(key: String, sku: String, device: String): Reading {
        val payload = call(key, "router/api/v1/device/state", buildJsonObject { put("sku", sku); put("device", device) })["payload"] as? JsonObject
        val now = (payload?.get("capabilities") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .associate { it.text("instance").orEmpty() to ((it["state"] as? JsonObject)?.get("value") as? JsonPrimitive) }
        // Govee gives 0 for the one of color and warmth that is not in use.
        val rgb = now["colorRgb"]?.intOrNull?.takeIf { it in 1..0xffffff }
        val kelvin = now["colorTemperatureK"]?.intOrNull?.takeIf { it > 0 }
        return Reading(now["online"]?.booleanOrNull ?: true, now["powerSwitch"]?.intOrNull == 1, now["brightness"]?.intOrNull?.coerceIn(1, 100), kelvin, if (kelvin == null) rgb?.let { "#%06x".format(it) } else null)
    }

    fun set(key: String, sku: String, device: String, on: Boolean?, brightness: Int?, kelvin: Int?, color: String?) {
        fun send(type: String, instance: String, value: Int) = call(key, "router/api/v1/device/control", buildJsonObject {
            put("sku", sku); put("device", device)
            putJsonObject("capability") { put("type", "devices.capabilities.$type"); put("instance", instance); put("value", value) }
        })
        if (on == false) { send("on_off", "powerSwitch", 0); return }
        if (on == true) send("on_off", "powerSwitch", 1)
        if (color != null) send("color_setting", "colorRgb", color.drop(1).toInt(16)) else kelvin?.let { send("color_setting", "colorTemperatureK", it) }
        brightness?.let { send("range", "brightness", it) }
    }

    private fun call(key: String, path: String, payload: JsonObject?): JsonObject {
        val r = Request.Builder().url(root.resolve(path)!!).header("Govee-API-Key", key)
        if (payload != null) r.post(buildJsonObject { put("requestId", UUID.randomUUID().toString()); put("payload", payload) }.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(r.build()).execute().use { a ->
            if (a.code == 401 || a.code == 403) throw KeyRefused()
            if (a.code == 429) throw Busy()
            val source = a.body!!.source()
            if (a.code != 200 || source.request(MAX + 1L)) throw IOException("Govee gave an unexpected answer.")
            val body = runCatching { Json.parseToJsonElement(source.readUtf8()) as JsonObject }.getOrElse { throw IOException("Govee gave an unexpected answer.") }
            when (body.number("code")) {
                200, null -> return body
                401, 403 -> throw KeyRefused()
                429 -> throw Busy()
                else -> throw IOException("Govee refused that change.")
            }
        }
    }

    private companion object {
        const val MAX = 4 * 1024 * 1024
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
        fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
    }
}
