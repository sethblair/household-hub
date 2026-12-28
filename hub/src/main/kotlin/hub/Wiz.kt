package hub

import kotlinx.serialization.json.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

/**
 * Wiz lights and plugs answer small JSON messages on the home Wi-Fi, without an account.
 * Newer ones only take changes that are signed with the key of the household's Wiz home,
 * unless "Allow all controls" is on in the Wiz app.
 * The message formats follow pywizlight (MIT), https://github.com/sbidy/pywizlight.
 */
class Wiz(
    private val port: Int = 38899,
    /** Only addresses inside the home are ever written to. */
    private val atHome: (InetAddress) -> Boolean = { it is Inet4Address && it.isSiteLocalAddress },
    private val targets: () -> List<InetAddress> = ::everywhereAtHome,
    private val now: () -> Long = System::currentTimeMillis,
    /** How long to wait for one device. A search takes at least twice this. */
    private val patienceMs: Long = 4000,
) {
    class Refused(val needsKey: Boolean, val badKey: Boolean) : Exception("the device refused the change")

    /** What one device can do. */
    data class Traits(val kind: String, val can: List<String>, val warmest: Int, val coolest: Int, val dimmest: Int, val room: String?, val sure: Boolean = true)
    data class Reading(val on: Boolean, val brightness: Int?, val kelvin: Int?, val color: String?)

    /** Finds devices: address by hardware id. Asks the whole network, and each address too, as some routers drop broadcasts. */
    fun find(): Map<String, InetAddress> {
        val everyone = targets()
        // Real lights can miss the first tries, because they sleep between messages.
        val waitMs = maxOf(patienceMs * 2, (everyone.size / AT_ONCE + 1) * PAUSE_MS * ROUNDS + patienceMs / 2)
        val hello = """{"method":"registration","params":{"phoneMac":"AAAAAAAAAAAA","register":false,"phoneIp":"1.2.3.4","id":"1"}}"""
        val seen = HashMap<String, InetAddress>()
        // Both questions are answered with the hardware id. Some lights only answer one of them.
        exchange(everyone.associateWith { listOf(HOW_ARE_YOU, hello) }, setOf("getPilot", "registration"), waitMs, everyone = true) { from, reply ->
            reply.result?.text("mac")?.lowercase()?.takeIf(MAC::matches)?.let { seen[it] = from }
        }
        return seen
    }

    /** The hardware id of the Wiz device at an address that a person typed, or null. Only a plain home address is tried. */
    fun at(typed: String): Pair<String, InetAddress>? {
        val parts = typed.trim().split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        if (parts.size != 4) return null
        val address = InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() })
        return ask(address, "getPilot", waitMs = patienceMs * 2)?.result?.text("mac")?.lowercase()?.takeIf(MAC::matches)?.let { it to address }
    }

    fun traits(at: InetAddress): Traits? {
        val c = ask(at, "getSystemConfig")?.result ?: return guess(at)
        val module = c.text("moduleName").orEmpty().substringAfter('_').substringBefore('_')
        val range = listOf("getModelConfig" to "cctRange", "getUserConfig" to "extRange").firstNotNullOfOrNull { (ask, key) ->
            ((ask(at, ask)?.result?.get(key)) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.roundToInt() }?.takeIf { it.isNotEmpty() }
        }
        val room = c["roomId"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it != "0" }
        val can = when {
            "SOCKET" in module -> emptyList()
            "RGB" in module -> listOf("b", "k", "c")
            "TW" in module -> listOf("b", "k")
            else -> listOf("b")
        }
        return Traits(if ("SOCKET" in module) "plug" else "light", can, range?.min() ?: 2700, range?.max() ?: 6500, 10, room)
    }

    /** For a device that answers but does not say what it is: what its present state shows. Asked again at the next search. */
    private fun guess(at: InetAddress): Traits? {
        val r = ask(at, "getPilot")?.result ?: return null
        val can = listOfNotNull("b".takeIf { "dimming" in r }, "k".takeIf { "temp" in r || "r" in r }, "c".takeIf { "r" in r })
        return Traits(if (can.isEmpty()) "plug" else "light", can, 2700, 6500, 10, null, sure = false)
    }

    /** Reads many devices at once. A device that is missing from the answer did not reply. [patient] are the ones worth waiting for. */
    fun read(all: Map<String, InetAddress>, patient: Set<String> = all.keys, waitMs: Long = 1300): Map<String, Reading> {
        val out = HashMap<String, Reading>()
        val need = patient.toMutableSet()
        // The silent ones still get a moment, so one that has power again is noticed.
        val grace = System.nanoTime() + if (patient.containsAll(all.keys)) 0 else GRACE_MS * 1_000_000
        exchange(all.values.distinct().associateWith { listOf(HOW_ARE_YOU) }, setOf("getPilot"), waitMs, done = { need.isEmpty() && System.nanoTime() >= grace }) { from, reply ->
            val r = reply.result ?: return@exchange
            // The hardware id is checked, because an address can be handed to another device.
            val mac = r.text("mac")?.lowercase() ?: return@exchange
            if (all[mac] == from) { out[mac] = reading(r); need -= mac }
        }
        return out
    }

    /** Returns false when the device did not answer. Throws [Refused] when it said no. */
    fun set(at: InetAddress, params: JsonObject, key: ByteArray?): Boolean {
        fun send(signed: Boolean): Pair<Boolean, Int?> {
            val reply = ask(at, "setPilot", params, key.takeIf { signed }) ?: return false to null
            return true to (reply["error"] as? JsonObject)?.let { (it["code"] as? JsonPrimitive)?.intOrNull ?: 0 }
        }
        val first = send(false)
        if (!first.first) return false
        if (first.second == null) return true
        if (key == null) throw Refused(needsKey = first.second == NOT_SIGNED, badKey = false)
        val second = send(true)
        if (!second.first) return false
        if (second.second != null) throw Refused(needsKey = false, badKey = second.second == WRONG_KEY)
        return true
    }

    private fun ask(at: InetAddress, method: String, params: JsonObject = JsonObject(emptyMap()), key: ByteArray? = null, waitMs: Long = patienceMs): JsonObject? {
        var got: JsonObject? = null
        exchange(mapOf(at to listOf(message(method, params, key))), setOf(method), waitMs, done = { got != null }) { _, r -> got = r }
        return got
    }

    private fun message(method: String, params: JsonObject, key: ByteArray?): String {
        if (key == null) return buildJsonObject { put("method", method); put("params", params) }.toString()
        val stamped = JsonObject(params + ("sigTs" to JsonPrimitive(now() / 1000)))
        val seal = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(stamped.toString().toByteArray())
        return buildJsonObject { put("method", method); put("env", "pro"); put("params", stamped); put("hmac", Base64.getEncoder().encodeToString(seal)) }.toString()
    }

    /** Sends each message, repeats it to those that stay silent, and passes on replies until the time is up or [done]. */
    private fun exchange(messages: Map<InetAddress, List<String>>, methods: Set<String>, waitMs: Long, everyone: Boolean = false, done: () -> Boolean = { false }, got: (InetAddress, JsonObject) -> Unit) {
        if (messages.isEmpty() || !everyone && messages.keys.any { !atHome(it) }) return
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val start = System.nanoTime()
            fun passed() = (System.nanoTime() - start) / 1_000_000
            val answered = HashSet<InetAddress>()
            val buffer = ByteArray(4096)
            val queue = ArrayDeque<InetAddress>()
            var round = 0; var roundAt = 0L; var sendAt = 0L
            while (passed() < waitMs && !done()) {
                if (queue.isEmpty() && round < ROUNDS && passed() >= roundAt) {
                    queue += messages.keys.filter { it !in answered }
                    round++; roundAt = passed() + waitMs / 4
                }
                // A few at a time, so a wide search does not flood the tablet or the router.
                if (queue.isNotEmpty() && passed() >= sendAt) {
                    repeat(minOf(AT_ONCE, queue.size)) {
                        val to = queue.removeFirst()
                        for (text in messages.getValue(to)) {
                            val bytes = text.toByteArray()
                            runCatching { socket.send(DatagramPacket(bytes, bytes.size, InetSocketAddress(to, port))) }
                        }
                    }
                    sendAt = passed() + PAUSE_MS
                }
                val next = if (queue.isNotEmpty()) sendAt else if (round < ROUNDS) roundAt else waitMs
                val until = minOf(waitMs, next) - passed()
                if (until <= 0) continue
                socket.soTimeout = until.toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                if (packet.port != port || !atHome(packet.address) || !everyone && packet.address !in messages) continue
                val reply = runCatching { Json.parseToJsonElement(String(packet.data, 0, packet.length)) as JsonObject }.getOrNull() ?: continue
                if (reply.text("method") !in methods) continue
                answered += packet.address
                got(packet.address, reply)
            }
        }
    }

    companion object {
        private const val HOW_ARE_YOU = """{"method":"getPilot","params":{}}"""
        private const val ROUNDS = 3
        private const val AT_ONCE = 64
        private const val PAUSE_MS = 250L
        private const val GRACE_MS = 300L
        private const val NOT_SIGNED = -32602
        private const val WRONG_KEY = -32605
        private val MAC = Regex("[0-9a-f]{12}")
        private val JsonObject.result get() = this["result"] as? JsonObject
        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull?.roundToInt()

        fun reading(r: JsonObject): Reading {
            val rgb = listOf("r", "g", "b").map { r.number(it) ?: 0 }
            // A color is mixed from the color lights plus some white.
            val white = ((r.number("w") ?: 0) + (r.number("c") ?: 0)) * 2
            val color = if (rgb.any { it > 0 }) rgb.joinToString("", "#") { "%02x".format((it + white).coerceIn(0, 255)) } else null
            return Reading(r.text("state") == "true", r.number("dimming")?.coerceIn(1, 100), r.number("temp"), color)
        }

        fun params(on: Boolean?, brightness: Int?, kelvin: Int?, color: String?): JsonObject = buildJsonObject {
            if (on == false) { put("state", false); return@buildJsonObject }
            put("state", true)
            brightness?.let { put("dimming", it) }
            if (color != null) {
                val v = listOf(1, 3, 5).map { color.substring(it, it + 2).toInt(16) }
                val white = v.min()
                listOf("r", "g", "b").forEachIndexed { i, k -> put(k, v[i] - white) }
                put("w", white / 2); put("c", 0)
            } else kelvin?.let { put("temp", it) }
        }

        private fun home() = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }
            .filter { val a = it.address; a is Inet4Address && a.isSiteLocalAddress && it.broadcast != null }

        private fun number(a: InetAddress) = a.address.fold(0L) { n, b -> n * 256 + (b.toInt() and 255) }
        private fun address(n: Long) = InetAddress.getByAddress(ByteArray(4) { (n shr (24 - 8 * it)).toByte() })

        /** Every address on the network that [own] is part of. Some routers, eero among them, use four blocks of 256 instead of one. On still wider networks, only the nearest four. */
        fun around(own: InetAddress, prefix: Int): List<InetAddress> {
            val size = 1L shl (32 - prefix.coerceIn(22, 30))
            val me = number(own); val first = me / size * size
            // Its own block of 256 first, where a device is most likely to be.
            return (first + 1..first + size - 2).filter { it != me }.sortedBy { it / 256 != me / 256 }.map(::address)
        }

        /** The network's shared address and every single address on it. */
        /** Whether an address is on the network that this device is on now. */
        fun nearby(a: InetAddress): Boolean = a.isLoopbackAddress || runCatching { home().any { n -> (32 - n.networkPrefixLength).let { number(a) shr it == number(n.address) shr it } } }.getOrDefault(true)

        /** This device's own addresses at home. */
        fun ownAddresses(): List<InetAddress> = runCatching { home().map { it.address } }.getOrDefault(emptyList())

        fun everywhereAtHome(): List<InetAddress> = runCatching {
            val nets = home()
            (nets.map { it.broadcast } + InetAddress.getByName("255.255.255.255") + nets.flatMap { around(it.address, it.networkPrefixLength.toInt()) }).distinct()
        }.getOrDefault(emptyList())

        /** What a search covers, in words, to show when it finds nothing. */
        fun covered(): String = runCatching {
            home().joinToString(" and ") { n -> around(n.address, n.networkPrefixLength.toInt()).plus(n.address).map(::number).let { "${address(it.min()).hostAddress} to ${address(it.max()).hostAddress}" } }
        }.getOrDefault("")
    }
}
