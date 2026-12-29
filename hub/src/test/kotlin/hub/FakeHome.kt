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
class FakeGovee(val key: String = "test-key-1234567890", private val whites: Boolean = true) : AutoCloseable {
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
                x.requestURI.path.endsWith("/user/devices") -> 200 to if (whites) DEVICES else DEVICES.replace("\"instance\":\"colorTemperatureK\"", "\"instance\":\"other\"")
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

/** A stand-in Smart Life device that speaks version 3.3 or 3.4 and announces itself every half second. */
class FakeTuya(val ip: String, val id: String, val key: String, val version: String, start: Map<String, JsonElement>, loud: Boolean = true) : AutoCloseable {
    val dps = java.util.concurrent.ConcurrentHashMap(start)
    @Volatile var loud = loud
    @Volatile var silent = false
    /** How many connections were made. */
    val calls = java.util.concurrent.atomic.AtomicInteger()
    /** Something to say before the next answer, as when a person used the switch. */
    @Volatile var news: Map<String, JsonElement>? = null
    // The test before this one may still be letting go of the address.
    private val server = generateSequence { Thread.sleep(50); runCatching { ServerSocket(TUYA_PORT, 5, InetAddress.getByName(ip)) } }.take(100).firstNotNullOf { it.getOrNull() }
    private val modern = version == "3.4"
    private fun aes(lock: Boolean, k: ByteArray, b: ByteArray, pad: Boolean = true) = javax.crypto.Cipher.getInstance(if (pad) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding").apply { init(if (lock) 1 else 2, SecretKeySpec(k, "AES")) }.doFinal(b)
    private fun seal(k: ByteArray, b: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(b)

    init {
        Thread { runCatching { while (true) server.accept().use { s -> runCatching { talk(s) } } } }.apply { isDaemon = true; start() }
        Thread {
            val shared = java.security.MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".toByteArray())
            runCatching { DatagramSocket(0, InetAddress.getByName(ip)).use { u -> while (!server.isClosed) {
                val b = TuyaLan.pack55aa(0, 19, ByteArray(4) + aes(true, shared, """{"ip":"8.8.8.8","gwId":"$id","version":"$version"}""".toByteArray()), null)
                if (this.loud) u.send(DatagramPacket(b, b.size, InetAddress.getByName("127.0.0.1"), TUYA_EAR)); Thread.sleep(500)
            } } }
        }.apply { isDaemon = true; start() }
    }

    private fun talk(s: Socket) {
        calls.incrementAndGet()
        val real = key.toByteArray(); var k = real; var mine = ByteArray(0); val theirs = ByteArray(16) { it.toByte() }
        val input = java.io.DataInputStream(s.getInputStream())
        fun say(command: Int, body: String) = s.getOutputStream().write(TuyaLan.pack55aa(1, command, ByteArray(4) + if (body.isEmpty()) ByteArray(0) else aes(true, k, body.toByteArray()), k.takeIf { modern }))
        while (true) {
            input.readInt(); input.readInt(); val command = input.readInt(); val body = ByteArray(input.readInt()).also(input::readFully)
            if (silent) return
            var p = body.copyOf(body.size - if (modern) 36 else 8)
            if (modern) p = aes(false, k, p)
            if (command == 3) { mine = p; s.getOutputStream().write(TuyaLan.pack55aa(1, 4, ByteArray(4) + aes(true, real, theirs + seal(real, mine)), real)); continue }
            if (command == 5) { check(p.contentEquals(seal(real, theirs))); k = aes(true, real, ByteArray(16) { (mine[it].toInt() xor theirs[it].toInt()).toByte() }, false); continue }
            if (String(p.take(3).toByteArray()) == version) p = p.copyOfRange(15, p.size)
            // Like real ones, it answers a stranger too, locked with its own key.
            if (!modern) p = runCatching { aes(false, k, p) }.getOrNull() ?: run { say(command, "json obj data unvalid"); return }
            val q = Json.parseToJsonElement(String(p)).jsonObject
            news?.let { n -> news = null; dps += n; say(8, JsonObject(mapOf("dps" to JsonObject(n))).toString()) }
            if (command == 10 || command == 16) say(command, JsonObject(mapOf("dps" to JsonObject(dps.toMap()))).toString())
            else { dps += ((q["data"] ?: q).jsonObject["dps"]!!.jsonObject); say(command, "") }
        }
    }
    override fun close() = server.close()
}
const val TUYA_PORT = 16668
const val TUYA_EAR = 16667
fun testTuya(reach: List<String> = emptyList()) = TuyaLan(own = { listOf(InetAddress.getByName("127.0.0.1")) }, port = TUYA_PORT, ears = listOf(TUYA_EAR), atHome = { it.isLoopbackAddress }, everyone = { reach.map(InetAddress::getByName) }, patienceMs = 700)

/** A stand-in for Tuya's developer service. The first region knows the project but none of its devices, like a wrong choice of region. */
class FakeTuyaCloud(private val devices: List<FakeTuya>) : AutoCloseable {
    private val quiet: FakeTuyaCloud? = if (devices.isEmpty()) null else FakeTuyaCloud(emptyList())
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val h = x.requestHeaders; val path = x.requestURI.toString()
            val token = h.getFirst("access_token").orEmpty()
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest().joinToString("") { "%02x".format(it) }
            val want = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SECRET.toByteArray(), "HmacSHA256")) }.doFinal((ID + token + h.getFirst("t") + "GET\n$hash\n\n$path").toByteArray()).joinToString("") { "%02X".format(it) }
            fun one(id: String, name: String, key: String, more: String = "") = """{"id":"$id","name":"$name","local_key":"$key","category":"dj","product_id":"p-$id"$more}"""
            val out = when {
                h.getFirst("sign") != want -> """{"success":false,"code":1004,"msg":"sign invalid"}"""
                "/token" in path -> """{"success":true,"result":{"access_token":"tok"}}"""
                devices.isEmpty() -> """{"success":true,"result":{"devices":[],"has_more":false}}"""
                "associated-users" in path && "last_row_key" !in path -> """{"success":true,"result":{"has_more":true,"last_row_key":"next1","devices":[${devices.take(1).joinToString(",") { one(it.id, "Desk lamp", it.key) }}]}}"""
                "associated-users" in path -> """{"success":true,"result":{"has_more":false,"devices":[${(devices.drop(1).map { one(it.id, "Power strip", it.key) } + one("lock00001111", "Front door", "k".repeat(16), ""","category":"ms"""") + one("sub000001111", "Zigbee bulb", "k".repeat(16), ""","sub":true""")).joinToString(",")}]}}"""
                devices[0].id in path -> """{"success":true,"result":{"functions":[{"code":"switch_led","dp_id":20,"type":"Boolean","values":"{}"},{"code":"work_mode","dp_id":21,"type":"Enum","values":"{}"},{"code":"bright_value_v2","dp_id":22,"type":"Integer","values":"{\"min\":10,\"max\":1000}"},{"code":"temp_value_v2","dp_id":23,"type":"Integer","values":"{\"min\":0,\"max\":1000}"},{"code":"colour_data_v2","dp_id":24,"type":"Json","values":"{}"}]}}"""
                else -> """{"success":true,"result":{"functions":[{"code":"switch_1","dp_id":1,"type":"Boolean","values":"{}"},{"code":"switch_2","dp_id":2,"type":"Boolean","values":"{}"},{"code":"countdown_1","dp_id":9,"type":"Integer","values":"{}"}]}}"""
            }.toByteArray()
            x.sendResponseHeaders(200, out.size.toLong()); x.responseBody.use { it.write(out) }
        }
        start()
    }
    val roots: List<String> = quiet?.roots.orEmpty() + "http://127.0.0.1:${server.address.port}/"
    override fun close() { server.stop(0); quiet?.close() }
    companion object { const val ID = "testaccessid12345678"; const val SECRET = "0123456789abcdef0123456789abcdef" }
}
fun fakeSmartLife() = listOf(
    FakeTuya("127.0.4.1", "bulb00001111", "bulbkey-bulbkey-", "3.3", mapOf("20" to JsonPrimitive(false), "21" to JsonPrimitive("white"), "22" to JsonPrimitive(1000), "23" to JsonPrimitive(0), "24" to JsonPrimitive("000003e803e8"))),
    FakeTuya("127.0.4.2", "strip0001111", "stripkeystripkey", "3.4", mapOf("1" to JsonPrimitive(true), "2" to JsonPrimitive(false), "9" to JsonPrimitive(0)), loud = false))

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
    val smart = fakeSmartLife(); val tuya = FakeTuyaCloud(smart)
    val store = Store(File(args[0]))
    val hub = Hub(store, folder(File(args[1])), house = House(store, TestVault(), testWiz(lights.map { it.ip } + "127.0.1.99"), Govee(okhttp3.HttpUrl.Companion.run { g.url.toHttpUrl() }), TuyaCloud(tuya.roots.map { okhttp3.HttpUrl.Companion.run { it.toHttpUrl() } }), testTuya()))
    println("code: ${hub.pairing.newCode()}")
    // "silent 2" and "talk 2" on standard input take a light off the network and back.
    Thread { generateSequence(::readLine).forEach { l -> lights[l.substringAfter(' ').toInt() - 1].silent = l.startsWith("silent") } }.apply { isDaemon = true; start() }
    embeddedServer(CIO, port = args[2].toInt(), host = "127.0.0.1") { hub.install(this) }.start(wait = true)
}
