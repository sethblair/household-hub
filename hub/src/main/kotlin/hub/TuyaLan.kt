package hub

import kotlinx.serialization.json.*
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Smart Life (Tuya) devices take encrypted messages on the home Wi-Fi, each with a key of its own.
 * The message formats follow TinyTuya (MIT), https://github.com/jasonacox/tinytuya.
 */
class TuyaLan(
    private val port: Int = 6668,
    /** Where devices announce themselves: plain, locked, and in answer to an app. */
    private val ears: List<Int> = listOf(6666, 6667, 7000),
    private val atHome: (InetAddress) -> Boolean = { it is Inet4Address && it.isSiteLocalAddress },
    private val everyone: () -> List<InetAddress> = Wiz::everywhereAtHome,
    /** This tablet's own addresses. A device sends its answer to the address in the question. */
    private val own: () -> List<InetAddress> = Wiz::ownAddresses,
    /** Android drops messages sent to everyone unless it is asked not to. Closed again when the search ends. */
    private val listening: () -> AutoCloseable = { AutoCloseable { } },
    private val patienceMs: Int = 3000,
) {
    data class Place(val at: InetAddress, val version: String)
    /** The device answered, but not to this key or not to this change. */
    class Refused(message: String) : IOException(message)

    /** Listens for devices announcing themselves, which most do every few seconds. Ends early once all of [wanted] are heard. */
    fun find(wanted: Set<String>, waitMs: Long = 15_000): Map<String, Place> = listening().use {
        val heard = java.util.concurrent.ConcurrentHashMap<String, Place>()
        val end = System.nanoTime() + waitMs * 1_000_000
        fun open() = System.nanoTime() < end && !heard.keys.containsAll(wanted)
        val sockets = ears.mapNotNull { p -> runCatching { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; soTimeout = 250; bind(InetSocketAddress(p)) } }.getOrNull() }
        try {
            val threads = sockets.map { s ->
                Thread {
                    val buffer = ByteArray(4096)
                    while (open()) try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        s.receive(packet)
                        if (!atHome(packet.address)) continue
                        val said = announcement(packet.data.copyOf(packet.length)) ?: continue
                        val id = said.text("gwId") ?: said.text("devId") ?: continue
                        // The address it really came from, not the one it claims.
                        if (id in wanted) heard[id] = Place(packet.address, said.text("version")?.takeIf { it in VERSIONS } ?: "3.3")
                    } catch (_: SocketTimeoutException) { } catch (_: IOException) { break }
                }.apply { isDaemon = true; start() }
            }
            // The newest ones only speak when asked. Their answer goes to the last of the ports.
            val asking = sockets.lastOrNull()
            val questions = own().map { hello(it) }
            if (asking != null) for (round in 1..3) {
                for (group in everyone().chunked(64)) {
                    if (!open()) break
                    for (to in group) for (b in questions) runCatching { asking.send(DatagramPacket(b, b.size, InetSocketAddress(to, ears.last()))) }
                    Thread.sleep(minOf(250L, waitMs / 10))
                }
            }
            threads.forEach { it.join(waitMs + 1000) }
        } finally { sockets.forEach { it.close() } }
        heard
    }

    /** A device to look for: its key and the numbers of its values. */
    class Wanted(val key: ByteArray, val points: Collection<Int>)

    /** [strangers] is how many devices answered but took none of the keys. */
    class Sweep(val found: Map<String, Place>, val strangers: Int)

    /** Keys that a device did not take. Some stop answering after many wrong ones, so each is tried at most once an hour. */
    private val wrong = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** For routers that don't pass announcements on: tries every home address, and each key where a Smart Life device answers. */
    fun search(wanted: Map<String, Wanted>, known: Set<InetAddress> = emptySet(), limitMs: Long = 100_000): Sweep {
        val end = System.nanoTime() + limitMs * 1_000_000
        val found = java.util.concurrent.ConcurrentHashMap<String, Place>()
        fun open() = System.nanoTime() < end && found.size < wanted.size
        wanted.keys.forEach(::free)
        val here = answering(everyone().filter { atHome(it) && it !in known })
        if (here.isEmpty()) return Sweep(found, 0)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(here.size, 16)) { r -> Thread(r).apply { isDaemon = true } }
        here.forEach { to -> pool.execute { if (open()) runCatching { whose(to, wanted.filterKeys { !found.containsKey(it) }, ::open)?.let { (id, place) -> found[id] = place } } } }
        pool.shutdown(); pool.awaitTermination(limitMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        return Sweep(found.toMap(), here.size - found.size)
    }

    /** The addresses where something takes a connection. Sleeping devices can need several seconds, so all are tried side by side. */
    private fun answering(all: List<InetAddress>): List<InetAddress> = Selector.open().use { sel ->
        val here = mutableListOf<InetAddress>()
        fun collect(ms: Long) {
            val until = System.nanoTime() + ms * 1_000_000
            while (true) {
                val left = (until - System.nanoTime()) / 1_000_000
                if (left <= 0) return
                sel.select(left)
                val ready = sel.selectedKeys().toList(); sel.selectedKeys().clear()
                for (k in ready) { if (runCatching { (k.channel() as SocketChannel).finishConnect() }.getOrDefault(false)) here += k.attachment() as InetAddress; k.channel().close() }
            }
        }
        try {
            for (group in all.chunked(64)) {
                for (to in group) {
                    val c = SocketChannel.open()
                    try { c.configureBlocking(false); if (c.connect(InetSocketAddress(to, port))) { here += to; c.close() } else c.register(sel, SelectionKey.OP_CONNECT, to) } catch (_: IOException) { c.close() }
                }
                collect(250)
            }
            collect(CONNECT_MS)
        } finally { sel.keys().toList().forEach { it.channel().close() } }
        here
    }

    private fun whose(at: InetAddress, wanted: Map<String, Wanted>, open: () -> Boolean): Pair<String, Place>? {
        Thread.sleep(500) // most take one connection at a time, so the last one has to be over
        fun speaks(id: String, w: Wanted, version: String): Pair<String, Place>? {
            val place = Place(at, version); val name = "${at.hostAddress} $id $version"
            if (System.currentTimeMillis() - (wrong[name] ?: 0) < FORGET_MS) return null
            repeat(3) {
                try { readOnce(place, id, w.key, w.points, QUICK_MS); return id to place }
                catch (_: java.net.ConnectException) { Thread.sleep(1000) } catch (_: IOException) { wrong[name] = System.currentTimeMillis(); return null }
            }
            return null
        }
        // Up to version 3.3 a device answers a stranger too, locked with its own key. That tells whose it is at once.
        val (id, w) = wanted.entries.firstOrNull() ?: return null
        val answer = runCatching { Link(Place(at, "3.3"), w.key, QUICK_MS).use { it.ask(id); it.locked() } }.getOrNull()
        if (answer != null) return wanted.entries.firstOrNull { (_, x) -> runCatching { String(ecb(false, x.key, answer)) }.getOrNull()?.let { it.startsWith("{") || "unvalid" in it } == true }
            ?.let { (id, x) -> Thread.sleep(500); speaks(id, x, "3.3") }
        for (versions in listOf(listOf("3.4", "3.5"), listOf("3.3"))) for ((id, w) in wanted) for (version in versions) {
            if (!open()) return null
            Thread.sleep(200)
            speaks(id, w, version)?.let { return it }
        }
        return null
    }

    /** Tries an address that a person typed. Returns the version that the device speaks with this key, or null. */
    fun at(typed: String, id: String, key: ByteArray, points: Collection<Int>): Place? {
        val parts = typed.trim().split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        if (parts.size != 4) return null
        val at = InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() })
        if (!atHome(at)) return null
        free(id)
        return listOf("3.3", "3.4", "3.5", "3.1").firstOrNull { v -> runCatching { readOnce(Place(at, v), id, key, points) }.isSuccess }?.let { Place(at, it) }
    }

    /** One device's connection. Some devices stop answering after a few thousand new ones, so it stays open while it is in use. */
    private inner class Line(var place: Place? = null, var key: ByteArray? = null, var link: Link? = null, var usedAt: Long = 0) {
        fun hangUp() { link?.close(); link = null }
    }
    private val lines = java.util.concurrent.ConcurrentHashMap<String, Line>()
    private var closer: Thread? = null

    private fun <T> talk(place: Place, id: String, key: ByteArray, say: (Link) -> T): T {
        val line = lines.getOrPut(id) { Line() }
        synchronized(line) {
            if (line.place != place || !key.contentEquals(line.key)) line.hangUp()
            line.place = place; line.key = key
            val kept = line.link
            try {
                if (kept != null) try { kept.again(); return say(kept) } catch (e: Refused) { throw e } catch (_: IOException) { line.hangUp() } // it had ended, so try a new one
                return say(Link(place, key).also { line.link = it })
            } catch (e: Exception) { line.hangUp(); throw e } finally { line.usedAt = System.nanoTime(); closeUnused() }
        }
    }

    /** Devices end a silent connection after about 30 seconds. Ending it here first is cleaner. */
    @Synchronized private fun closeUnused() {
        if (closer != null) return
        closer = Thread {
            while (true) {
                Thread.sleep(5000)
                lines.values.forEach { l -> synchronized(l) { if (System.nanoTime() - l.usedAt > KEEP_MS * 1_000_000) l.hangUp() } }
            }
        }.apply { isDaemon = true; name = "smart-life-lines"; start() }
    }

    /** Ends the kept connection, for a device that is about to be asked in another way. */
    private fun free(id: String) { lines[id]?.let { synchronized(it) { it.hangUp() } } }

    /** The device's present values by number. */
    fun read(place: Place, id: String, key: ByteArray, points: Collection<Int>): Map<Int, JsonPrimitive> = talk(place, id, key) { values(it, place, id, points) }

    /** The same over a connection of its own, for finding out whether this is the right device. */
    private fun readOnce(place: Place, id: String, key: ByteArray, points: Collection<Int>, waitMs: Int = patienceMs) = Link(place, key, waitMs).use { values(it, place, id, points) }

    private fun values(l: Link, place: Place, id: String, points: Collection<Int>): Map<Int, JsonPrimitive> {
        val t = System.currentTimeMillis() / 1000
        fun list() { l.byName = true; l.send(CONTROL_NEW, buildJsonObject { put("devId", id); put("uid", id); put("t", t.toString()); putJsonObject("dps") { points.forEach { put(it.toString(), JsonNull) } } }) }
        when { l.modern -> l.send(QUERY_NEW, JsonObject(emptyMap())); place.version == "3.2" || l.byName -> list(); else -> l.ask(id) }
        val told = HashMap<Int, JsonPrimitive>()
        while (true) {
            val frame = try { l.receive() } catch (e: SocketTimeoutException) { if (told.isEmpty()) throw e else return told }
            // Some older ones only answer when each value is named.
            if (!l.byName && !l.modern && "data unvalid" in frame.text) { list(); continue }
            val said = frame.json ?: if (frame.text.isEmpty() || frame.command == HEARTBEAT) continue else throw Refused("the device gave an unreadable answer")
            val dps = said["dps"] ?: (said["data"] as? JsonObject)?.get("dps") ?: continue
            told += (dps as JsonObject).mapNotNull { (k, v) -> k.toIntOrNull()?.let { n -> (v as? JsonPrimitive)?.let { n to it } } }
            // On an open connection a device also tells what changed by itself. That is only a part, so the full answer is still to come.
            if (frame.command != STATUS || l.byName) return told
        }
    }

    fun set(place: Place, id: String, key: ByteArray, values: Map<Int, JsonPrimitive>): Unit = talk(place, id, key) { l ->
        l.skip()
        val dps = JsonObject(values.mapKeys { it.key.toString() })
        val t = System.currentTimeMillis() / 1000
        if (l.modern) l.send(CONTROL_NEW, buildJsonObject { put("protocol", 5); put("t", t); putJsonObject("data") { put("dps", dps) } })
        else l.send(CONTROL, buildJsonObject { put("devId", id); put("uid", id); put("t", t.toString()); put("dps", dps) })
        while (true) {
            val frame = l.receive()
            if (frame.command == HEARTBEAT) continue
            if (frame.code != 0 || "data unvalid" in frame.text) throw Refused("the device refused the change")
            if (frame.command == CONTROL || frame.command == CONTROL_NEW || frame.command == STATUS) return@talk
        }
    }

    private class Frame(val command: Int, val code: Int, val text: String) {
        val json by lazy { runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() }
    }

    /** One conversation with a device. Most accept only one at a time. */
    private inner class Link(private val place: Place, private val key: ByteArray, private val waitMs: Int = patienceMs) : AutoCloseable {
        val modern = place.version == "3.4" || place.version == "3.5"
        private val newest = place.version == "3.5"
        private val head = place.version.toByteArray() + ByteArray(12)
        private val socket = Socket()
        private val input: DataInputStream
        private var end = System.nanoTime() + waitMs * 2_000_000L
        /** This device only tells values that are asked for by number. */
        var byName = false
        private var session = key
        private var count = 1

        init {
            if (!atHome(place.at) || key.size != 16) throw IOException("not a home device")
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(place.at, port), maxOf(waitMs, 3000))
                socket.soTimeout = waitMs
                input = DataInputStream(socket.getInputStream().buffered())
                if (modern) agree()
            } catch (e: Exception) { socket.close(); throw e }
        }

        /** Newer devices use a fresh key for each conversation, made from a number from each side. */
        private fun agree() {
            val mine = ByteArray(16).also(SecureRandom()::nextBytes)
            write(3, mine)
            val (command, raw) = readRaw()
            val body = if (newest) (if (raw.size >= 52) raw.copyOfRange(4, raw.size) else raw) else ecb(false, key, codeless(raw).second)
            if (command != 4 || body.size < 48 || !MessageDigest.isEqual(hmac(key, mine), body.copyOfRange(16, 48))) throw Refused("the device did not accept its key")
            val theirs = body.copyOf(16)
            write(5, hmac(key, theirs))
            val both = ByteArray(16) { (mine[it].toInt() xor theirs[it].toInt()).toByte() }
            session = if (newest) gcm(true, key, mine.copyOf(12), both, null).copyOf(16) else ecb(true, key, both, pad = false)
        }

        /** Gives a kept connection its time back. */
        fun again() { end = System.nanoTime() + waitMs * 2_000_000L }

        /** Passes over what the device said while nobody was asking. */
        fun skip() { while (input.available() > 0) receive() }

        fun ask(id: String) = send(QUERY, buildJsonObject { put("gwId", id); put("devId", id); put("uid", id); put("t", (System.currentTimeMillis() / 1000).toString()) })

        /** The first answer that says something, still locked. */
        fun locked(): ByteArray {
            while (true) {
                val body = codeless(readRaw().second).second
                val inside = if (body.size >= 15 && body[0] == '3'.code.toByte() && body[1] == '.'.code.toByte()) body.copyOfRange(15, body.size) else body
                if (inside.isNotEmpty()) return inside
            }
        }

        fun send(command: Int, body: JsonObject) {
            val plain = body.toString().toByteArray()
            val headed = command == CONTROL || command == CONTROL_NEW
            write(command, when {
                modern -> if (headed) head + plain else plain
                place.version == "3.1" -> if (command != CONTROL) plain else Base64.getEncoder().encode(ecb(true, key, plain)).let { data ->
                    val sum = MessageDigest.getInstance("MD5").digest("data=".toByteArray() + data + "||lpv=3.1||".toByteArray() + key).joinToString("") { "%02x".format(it) }
                    "3.1".toByteArray() + sum.substring(8, 24).toByteArray() + data
                }
                else -> ecb(true, key, plain).let { if (headed) head + it else it }
            })
        }

        private fun write(command: Int, body: ByteArray) {
            val out = when {
                newest -> pack6699(count, command, body, session)
                modern -> pack55aa(count, command, ecb(true, session, body), session)
                else -> pack55aa(count, command, body, null)
            }
            count++
            socket.getOutputStream().apply { write(out); flush() }
        }

        private fun readRaw(): Pair<Int, ByteArray> {
            if (System.nanoTime() > end) throw SocketTimeoutException("no useful answer")
            val prefix = input.readInt()
            if (prefix == 0x6699) {
                val rest = ByteArray(14).also(input::readFully)
                val b = ByteBuffer.wrap(rest); b.short; b.int
                val command = b.int; val size = b.int
                if (size !in 28..MAX) throw IOException("odd length")
                val body = ByteArray(size + 4).also(input::readFully)
                return command to gcm(false, session, body.copyOf(12), body.copyOfRange(12, size), rest)
            }
            if (prefix != 0x55aa) throw IOException("not a Tuya device")
            val number = input.readInt(); val command = input.readInt(); val size = input.readInt()
            val tail = if (modern) 36 else 8
            if (size !in tail..MAX) throw IOException("odd length")
            val body = ByteArray(size).also(input::readFully)
            val inside = body.copyOf(size - tail)
            if (modern) {
                val signed = ByteBuffer.allocate(16 + inside.size).putInt(prefix).putInt(number).putInt(command).putInt(size).put(inside).array()
                if (!MessageDigest.isEqual(hmac(session, signed), body.copyOfRange(size - 36, size - 4))) throw Refused("the device did not accept its key")
            }
            return command to inside
        }

        fun receive(): Frame {
            val (command, raw) = readRaw()
            var (code, body) = if (newest) (if (raw.size >= 4 && raw[0].toInt() == 0 && raw[1].toInt() == 0 && raw[2].toInt() == 0) codeless(raw) else 0 to raw) else codeless(raw)
            if (body.isEmpty()) return Frame(command, code, "")
            if (place.version == "3.4") body = ecb(false, session, body)
            val named = body.size >= 3 && body.copyOf(3).contentEquals(place.version.toByteArray())
            body = when {
                place.version == "3.1" -> if (named) ecb(false, key, Base64.getDecoder().decode(body.copyOfRange(19, body.size))) else body
                modern -> if (named) body.copyOfRange(15, body.size) else body
                else -> (if (named) body.copyOfRange(15, body.size) else body).let { b -> if (b.size % 16 == 0) ecb(false, key, b) else b }
            }
            return Frame(command, code, String(body).trimEnd('\u0000'))
        }

        override fun close() = socket.close()
    }

    companion object {
        val VERSIONS = setOf("3.1", "3.2", "3.3", "3.4", "3.5")
        private const val CONTROL = 7
        private const val STATUS = 8
        private const val HEARTBEAT = 9
        private const val QUERY = 10
        private const val CONTROL_NEW = 13
        private const val QUERY_NEW = 16
        private const val ASK_EVERYONE = 37
        private const val MAX = 8192
        /** For trying many keys one after another. */
        private const val QUICK_MS = 2000
        private const val CONNECT_MS = 5000L
        private const val KEEP_MS = 20_000L
        private const val FORGET_MS = 3_600_000L
        /** The same for every device. It only covers announcements, which hold no secrets. */
        private val shared = MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".toByteArray())
        private fun hello(from: InetAddress) = pack6699(0, ASK_EVERYONE, """{"from":"app","ip":"${from.hostAddress}"}""".toByteArray(), shared)
        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

        private fun ecb(lock: Boolean, key: ByteArray, data: ByteArray, pad: Boolean = true): ByteArray = try {
            Cipher.getInstance(if (pad) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding").apply { init(if (lock) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(data)
        } catch (e: java.security.GeneralSecurityException) { throw Refused("the device did not accept its key") }

        private fun gcm(lock: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray, about: ByteArray?): ByteArray = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(if (lock) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); about?.let(::updateAAD) }.doFinal(data)
        } catch (e: java.security.GeneralSecurityException) { throw Refused("the device did not accept its key") }

        private fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

        /** Answers may start with a result number, 0 when all went well. */
        private fun codeless(b: ByteArray): Pair<Int, ByteArray> = if (b.size >= 4 && b[0].toInt() == 0 && b[1].toInt() == 0 && b[2].toInt() == 0) (b[3].toInt() and 255) to b.copyOfRange(4, b.size) else 0 to b

        fun pack55aa(count: Int, command: Int, body: ByteArray, key: ByteArray?): ByteArray {
            val start = ByteBuffer.allocate(16 + body.size).putInt(0x55aa).putInt(count).putInt(command).putInt(body.size + if (key == null) 8 else 36).put(body).array()
            val seal = if (key == null) ByteBuffer.allocate(4).putInt(CRC32().apply { update(start) }.value.toInt()).array() else hmac(key, start)
            return start + seal + byteArrayOf(0, 0, 0xaa.toByte(), 0x55)
        }

        fun pack6699(count: Int, command: Int, body: ByteArray, key: ByteArray, iv: ByteArray = ByteArray(12).also(SecureRandom()::nextBytes)): ByteArray {
            val about = ByteBuffer.allocate(14).putShort(0).putInt(count).putInt(command).putInt(body.size + 28).array()
            return byteArrayOf(0, 0, 0x66, 0x99.toByte()) + about + iv + gcm(true, key, iv, body, about) + byteArrayOf(0, 0, 0x99.toByte(), 0x66)
        }

        /** What a device says about itself to everyone, or null when it is something else. */
        fun announcement(b: ByteArray): JsonObject? = runCatching {
            val body = when {
                b.size < 24 -> return null
                ByteBuffer.wrap(b).int == 0x6699 -> gcm(false, shared, b.copyOfRange(18, 30), b.copyOfRange(30, b.size - 4), b.copyOfRange(4, 18)).let { codeless(it).second }
                ByteBuffer.wrap(b).int == 0x55aa -> codeless(b.copyOfRange(16, b.size - 8)).second.let { if (it.firstOrNull() == '{'.code.toByte()) it else ecb(false, shared, it) }
                else -> ecb(false, shared, b)
            }
            Json.parseToJsonElement(String(body).trimEnd('\u0000')) as JsonObject
        }.getOrNull()
    }
}
