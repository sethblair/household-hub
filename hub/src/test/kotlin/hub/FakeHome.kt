package hub

import com.sun.net.httpserver.HttpServer
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.serialization.json.*
import java.io.File
import java.net.*
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

const val TEST_PORT = 38999

/** A stand-in Wiz device on its own loopback address. With [key], it only takes signed changes, like newer ones. */
class FakeWiz(val ip: String, val mac: String, val module: String = "ESP01_SHRGB1C_31", val room: Int = 7, val key: ByteArray? = null, start: JsonObject = buildJsonObject { put("state", false); put("temp", 2700); put("dimming", 50) }) : AutoCloseable {
    @Volatile var pilot = start
    @Volatile var asked = 0
    @Volatile var silent = false
    /** Ignores this many messages first, like a sleeping light. */
    @Volatile var sleepy = 0
    /** Questions this light never answers. */
    @Volatile var deaf = setOf<String>()
    private val socket = DatagramSocket(TEST_PORT, InetAddress.getByName(ip))
    private val thread = Thread { runCatching { while (true) step() } }.apply { isDaemon = true; start() }

    private fun step() {
        val p = DatagramPacket(ByteArray(4096), 4096); socket.receive(p); asked++
        if (silent || sleepy-- > 0) return
        val q = Json.parseToJsonElement(String(p.data, 0, p.length)).jsonObject
        val method = q["method"]!!.jsonPrimitive.content
        if (method in deaf) return
        val params = q["params"] as? JsonObject ?: JsonObject(emptyMap())
        fun error(code: Int) = buildJsonObject { putJsonObject("error") { put("code", code) } }
        val answer = when (method) {
            "registration" -> buildJsonObject { putJsonObject("result") { put("mac", mac); put("success", true) } }
            "getPilot" -> buildJsonObject { put("result", JsonObject(pilot + ("mac" to JsonPrimitive(mac)) + ("rssi" to JsonPrimitive(-60)))) }
            "getSystemConfig" -> buildJsonObject { putJsonObject("result") { put("mac", mac); put("moduleName", module); put("roomId", room); put("homeId", 1) } }
            "getModelConfig" -> buildJsonObject { putJsonObject("result") { putJsonArray("cctRange") { add(2200); add(2700); add(6500); add(6500) } } }
            "setPilot" -> when {
                key != null && "sigTs" !in params -> error(-32602)
                key != null && (q["hmac"]?.jsonPrimitive?.content != seal(params) || abs(System.currentTimeMillis() / 1000 - params["sigTs"]!!.jsonPrimitive.long) > 30) -> error(-32605)
                else -> { apply(params); buildJsonObject { putJsonObject("result") { put("success", true) } } }
            }
            else -> error(-32601)
        }
        val out = JsonObject(mapOf("method" to JsonPrimitive(method), "env" to JsonPrimitive("pro")) + answer).toString().toByteArray()
        socket.send(DatagramPacket(out, out.size, p.socketAddress))
    }
    private fun apply(p: JsonObject) {
        var now: Map<String, JsonElement> = pilot
        if ("temp" in p) now = now - setOf("r", "g", "b", "w", "c")
        if ("r" in p) now = now - "temp"
        pilot = JsonObject(now + (p - "sigTs"))
    }
    private fun seal(p: JsonObject) = Base64.getEncoder().encodeToString(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(p.toString().toByteArray()))
    override fun close() { socket.close(); thread.interrupt() }
}

/** A stand-in for Govee's service with a lamp, a plug and a thermometer. */
class FakeGovee(val key: String = "test-key-1234567890") : AutoCloseable {
    val sent = CopyOnWriteArrayList<Pair<String, Int>>()
    @Volatile var reads = 0
    @Volatile var busy = false
    val now = java.util.concurrent.ConcurrentHashMap(mapOf("powerSwitch" to 1, "brightness" to 40, "colorRgb" to 0x2f6bff, "colorTemperatureK" to 0))
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val body = x.requestBody.readBytes().decodeToString()
            val (code, text) = when {
                x.requestHeaders.getFirst("Govee-API-Key") != key -> 401 to """{"code":401,"message":"no"}"""
                busy -> 429 to "{}"
                x.requestURI.path.endsWith("/user/devices") -> 200 to DEVICES
                else -> {
                    val payload = Json.parseToJsonElement(body).jsonObject["payload"]!!.jsonObject
                    if (x.requestURI.path.endsWith("/state")) {
                        reads++
                        200 to """{"code":200,"msg":"success","payload":{"capabilities":[{"type":"devices.capabilities.online","instance":"online","state":{"value":true}},${now.entries.joinToString(",") { """{"type":"x","instance":"${it.key}","state":{"value":${it.value}}}""" }}]}}"""
                    } else {
                        val c = payload["capability"]!!.jsonObject; val i = c["instance"]!!.jsonPrimitive.content; val v = c["value"]!!.jsonPrimitive.int
                        sent += i to v; now[i] = v
                        if (i == "colorRgb") now["colorTemperatureK"] = 0
                        200 to """{"code":200,"message":"success"}"""
                    }
                }
            }
            val b = text.toByteArray(); x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) }
        }
        start()
    }
    val url get() = "http://127.0.0.1:${server.address.port}/"
    override fun close() = server.stop(0)

    private companion object {
        const val DEVICES = """{"code":200,"message":"success","data":[
          {"sku":"H6072","device":"AA:BB:CC:DD:EE:FF:00:11","deviceName":"Lyra lamp","type":"devices.types.light","capabilities":[{"type":"devices.capabilities.on_off","instance":"powerSwitch"},{"type":"devices.capabilities.range","instance":"brightness"},{"type":"devices.capabilities.color_setting","instance":"colorRgb"},{"type":"devices.capabilities.color_setting","instance":"colorTemperatureK","parameters":{"range":{"min":2200,"max":6500,"precision":1}}}]},
          {"sku":"H5083","device":"11:22:33:44:55:66:77:88","deviceName":"Coffee plug","type":"devices.types.socket","capabilities":[{"type":"devices.capabilities.on_off","instance":"powerSwitch"}]},
          {"sku":"H5179","device":"99:88:77:66:55:44:33:22","deviceName":"Attic thermometer","type":"devices.types.thermometer","capabilities":[{"type":"devices.capabilities.property","instance":"sensorTemperature"}]}]}"""
    }
}

/** Not a real lock. For tests only. */
class TestVault : Vault {
    override fun lock(plain: ByteArray) = plain.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
    override fun unlock(locked: ByteArray) = lock(locked)
}

fun testWiz(ips: List<String>) = Wiz(TEST_PORT, atHome = { it.isLoopbackAddress }, targets = { ips.map(InetAddress::getByName) }, patienceMs = 1000)

/** A hub with stand-in devices, for trying the House screen in a browser. Usage: [data folder] [web folder] [port] */
fun main(args: Array<String>) {
    val signer = "00112233445566778899aabbccddeeff".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val lights = (1..5).map { FakeWiz("127.0.1.$it", "a8bb5006030$it", listOf("ESP01_SHRGB1C_31", "ESP56_SHTW3_01", "ESP06_SHDW1_01", "ESP10_SOCKET_06", "ESP25_SHORGB_01")[it - 1], if (it < 3) 7 else 8, if (it == 5) signer else null) }
    val g = FakeGovee()
    val store = Store(File(args[0]))
    val hub = Hub(store, folder(File(args[1])), house = House(store, TestVault(), testWiz(lights.map { it.ip } + "127.0.1.99"), Govee(okhttp3.HttpUrl.Companion.run { g.url.toHttpUrl() })))
    println("code: ${hub.pairing.newCode()}")
    // "silent 2" and "talk 2" on standard input take a light off the network and back.
    Thread { generateSequence(::readLine).forEach { l -> lights[l.substringAfter(' ').toInt() - 1].silent = l.startsWith("silent") } }.apply { isDaemon = true; start() }
    embeddedServer(CIO, port = args[2].toInt(), host = "127.0.0.1") { hub.install(this) }.start(wait = true)
}
