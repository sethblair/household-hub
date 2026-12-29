package hub

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.net.InetAddress
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class HouseTest {
    private val dir: File = createTempDirectory("house").toFile()
    private val open = mutableListOf<AutoCloseable>()
    private val hexKey = "00112233445566778899aabbccddeeff"
    private val key = hexKey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private var time = 1_000_000L
    @AfterTest fun clean() { open.forEach { it.close() }; dir.deleteRecursively() }

    private fun light(n: Int, module: String = "ESP01_SHRGB1C_31", room: Int = 7, key: ByteArray? = null) = FakeWiz("127.0.0.$n", "a8bb500600%02d".format(n), module, room, key).also { open += it }
    private fun house(vararg l: FakeWiz, govee: FakeGovee? = null) = House(Store(dir), TestVault(), testWiz(l.map { it.ip }), Govee((govee?.url ?: "http://127.0.0.1:9/").toHttpUrl())) { time }
    private fun House.look(): List<JsonObject> { time += 5000; return status()["devices"]!!.jsonArray.map { it.jsonObject } }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun `finds lights and plugs, once each`() {
        val h = house(light(11), light(12, "ESP56_SHTW3_01"), light(13, "ESP06_SHDW1_01", 8), light(14, "ESP10_SOCKET_06", 8))
        assertEquals(4, h.findWiz()); assertEquals(0, h.findWiz())
        val d = h.look()
        assertEquals(listOf("b,k,c", "b,k", "b", ""), d.map { it["can"]!!.jsonArray.joinToString(",") { c -> c.jsonPrimitive.content } })
        assertEquals(listOf("light", "light", "light", "plug"), d.map { it.s("kind") })
        assertEquals(listOf("Wiz room 1", "Wiz room 1", "Wiz room 2", "Wiz room 2"), d.map { it.s("room") })
        assertFalse("127.0.0" in d.toString(), "addresses stay in the hub")
        assertEquals(4, house().look().size, "kept after a restart")
    }

    @Test fun `changes reach the light and come back`() {
        val l = light(21); val h = house(l); h.findWiz(); val id = h.look()[0].s("id")
        h.set(id, Wish(null, 30, null, "#ff3b30"))
        assertEquals("true", l.pilot.s("state")); assertEquals("30", l.pilot.s("dimming")); assertFalse("temp" in l.pilot)
        assertEquals(listOf("1", "30", "#ff0000"), h.look()[0].let { listOf(it.s("on"), it.s("b"), it.s("c")) })
        h.set(id, Wish(null, null, 9000, null))
        assertEquals("6500", l.pilot.s("temp"), "kept within what the light can do")
        assertEquals("", h.look()[0].s("c"))
        h.set(id, Wish(false, null, null, null)); assertEquals("0", h.look()[0].s("on"))
        h.set(id, Wish(true, 1, null, null)); assertEquals("10", l.pilot.s("dimming"))
        // Someone uses the Wiz app.
        l.pilot = buildJsonObject { put("state", false); put("dimming", 80); put("temp", 4000) }
        assertEquals(listOf("0", "80", "4000"), h.look()[0].let { listOf(it.s("on"), it.s("b"), it.s("k")) })
    }

    @Test fun `newer lights need the signing key`() {
        val l = light(31, key = key); val h = house(l); h.findWiz(); val id = h.look()[0].s("id")
        val e = assertFailsWith<House.Problem> { h.set(id, Wish(true, null, null, null)) }
        assertEquals("key", e.code); assertEquals("false", l.pilot.s("state"))
        assertFailsWith<House.Problem> { h.setKey("Wiz", "nope") }
        h.setKey("Wiz", "ff".repeat(16)); assertTrue("did not accept" in assertFailsWith<House.Problem> { h.set(id, Wish(true, null, null, null)) }.message!!)
        h.setKey("Wiz", hexKey); h.set(id, Wish(true, 40, null, null)); assertEquals("40", l.pilot.s("dimming"))
        assertFalse(dir.walk().filter { it.isFile }.any { hexKey in it.readText() }, "the key is locked on disk")
    }

    @Test fun `a silent light shows as not responding and comes back`() {
        val l = light(41); val h = house(l); h.findWiz(); val id = h.look()[0].s("id")
        l.silent = true; repeat(3) { h.look() }
        assertEquals("1", h.look()[0].s("off")); assertFailsWith<House.Problem> { h.set(id, Wish(true, null, null, null)) }
        l.silent = false; assertEquals("0", h.look()[0].s("off"))
    }

    @Test fun `a light with a new address is found again`() {
        val old = light(51); val moved = FakeWiz("127.0.0.52", "a8bb50060051").also { open += it; it.silent = true }
        val h = house(old, moved); h.findWiz(); val id = h.look()[0].s("id")
        old.silent = true; moved.silent = false; time += 200_000
        repeat(3) { h.look() }; assertEquals("1", h.look()[0].s("off"))
        val end = System.nanoTime() + 10_000_000_000
        while (h.look()[0].s("off") != "0" && System.nanoTime() < end) Thread.sleep(100)
        assertEquals("0", h.look()[0].s("off")); h.set(id, Wish(true, null, null, null)); assertEquals("true", moved.pilot.s("state"))
    }

    @Test fun `a light is still found when the Wi-Fi comes back late`() {
        val old = light(51); val moved = FakeWiz("127.0.0.52", "a8bb50060051").also { open += it; it.silent = true }
        val h = house(old, moved); h.findWiz(); old.silent = true; time += 200_000
        repeat(6) { h.look() }; Thread.sleep(2500); moved.silent = false // the first search found nothing
        val end = System.nanoTime() + 15_000_000_000
        while (h.look()[0].s("off") != "0" && System.nanoTime() < end) { time += 60_000; Thread.sleep(100) }
        assertEquals("0", h.look()[0].s("off"))
    }

    @Test fun `a search covers the whole network, nearest first`() {
        fun around(a: String, p: Int) = Wiz.around(InetAddress.getByName(a), p).map { it.hostAddress }
        val wide = around("192.168.21.20", 22)
        assertEquals(1021, wide.size); assertTrue(wide.containsAll(listOf("192.168.20.1", "192.168.22.77", "192.168.23.254")))
        assertTrue(wide.take(255).all { it.startsWith("192.168.21.") }); assertFalse("192.168.21.20" in wide || "192.168.24.1" in wide || "192.168.19.255" in wide || "192.168.23.255" in wide)
        assertEquals(253, around("192.168.1.9", 24).size); assertEquals(1021, around("10.0.200.9", 16).size)
    }

    @Test fun `a wide search still hears every light`() {
        val near = light(81); val far = FakeWiz("127.0.3.200", "a8bb50060082").also { open += it }
        val w = Wiz(TEST_PORT, atHome = { it.isLoopbackAddress }, targets = { Wiz.around(InetAddress.getByName("127.0.0.5"), 22) })
        assertEquals(setOf(near.mac, far.mac), w.find().keys)
    }

    @Test fun `lights that are slow, or answer only one question, are found`() {
        val slow = light(91).also { it.sleepy = 4 }; val mute = light(92).also { it.deaf = setOf("registration", "getSystemConfig") }; val old = light(93).also { it.deaf = setOf("getPilot") }
        val h = house(slow, mute, old); assertEquals(3, h.findWiz())
        assertEquals(listOf("b,k,c", "b,k", "b,k,c"), h.look().map { it["can"]!!.jsonArray.joinToString(",") { c -> c.jsonPrimitive.content } })
        mute.deaf = emptySet(); h.edit(h.look()[1].s("id"), "Lamp", null, null); assertEquals(0, h.findWiz())
        assertEquals(3, h.look()[1]["can"]!!.jsonArray.size, "known better after the next search"); assertEquals("Lamp", h.look()[1].s("name"))
    }

    @Test fun `a typed address`() {
        val l = light(95); val h = house()
        assertEquals(1, h.findWiz(" ${l.ip} ")); assertEquals(0, h.findWiz(l.ip)); assertEquals(1, h.look().size)
        for (bad in listOf("", "light.example.com", "8.8.8.8", "192.168.4", "1.2.3.999")) assertFailsWith<House.Problem>(bad) { h.findWiz(bad) }
    }

    @Test fun `only home addresses are ever contacted`() {
        val l = light(61)
        val w = Wiz(TEST_PORT)
        assertNull(w.traits(InetAddress.getByName(l.ip))); assertTrue(w.read(mapOf(l.mac to InetAddress.getByName(l.ip)), waitMs = 200).isEmpty()); assertEquals(0, l.asked)
    }

    @Test fun `names, rooms and favorites`() {
        val h = house(light(71)); h.findWiz(); val id = h.look()[0].s("id")
        h.edit(id, " Reading lamp\n", "Den", true)
        assertEquals(listOf("Reading lamp", "Den", "1"), h.look()[0].let { listOf(it.s("name"), it.s("room"), it.s("fav")) })
        assertFailsWith<House.Problem> { h.edit(id, "  ", null, null) }
        h.forget(id); assertTrue(h.look().isEmpty()); assertFailsWith<House.Problem> { h.set(id, Wish(true, null, null, null)) }
    }

    @Test fun `govee devices, changes and limits`() {
        val g = FakeGovee().also { open += it }; val h = house(govee = g)
        assertTrue("did not accept" in assertFailsWith<House.Problem> { h.setKey("Govee", "wrong-key-1234567890") }.message!!)
        assertTrue(h.look().isEmpty())
        h.setKey("Govee", g.key)
        val d = h.look(); assertEquals(listOf("Lyra lamp", "Coffee plug"), d.map { it.s("name") })
        assertEquals(listOf("1", "40", "#2f6bff"), d[0].let { listOf(it.s("on"), it.s("b"), it.s("c")) })
        val reads = g.reads; repeat(5) { h.look() }; assertEquals(reads, g.reads, "not read again within a minute")
        h.set(d[0].s("id"), Wish(null, 70, 3000, null)); assertEquals(listOf("colorTemperatureK" to 3000, "brightness" to 70), g.sent.toList())
        h.set(d[1].s("id"), Wish(false, 50, null, null)); assertEquals("powerSwitch" to 0, g.sent.last())
        assertFalse(h.status().toString().let { g.key in it || "AA:BB" in it }); assertFalse(dir.walk().filter { it.isFile }.any { g.key in it.readText() })
        g.busy = true; assertTrue("fewer" in assertFailsWith<House.Problem> { h.set(d[0].s("id"), Wish(true, null, null, null)) }.message!!); g.busy = false
        h.edit(d[0].s("id"), "Corner", "Den", null); h.loadGovee(); assertEquals("Corner", h.look()[0].s("name"))
        h.dropKey("Govee"); assertTrue(h.look().isEmpty())
    }

    @Test fun `every color is pure on every brand`() {
        val points = TuyaPoints("d", 20, 21, 22, 10, 1000, 23, 0, 1000, 24)
        assertEquals(8, Tint.PALE.size)
        for (c in Tint.PALE.values) {
            val w = Wiz.params(null, null, null, c)
            assertEquals(listOf("0", "0"), listOf(w.s("w"), w.s("c")), c); assertEquals("0", listOf("r", "g", "b").minOf { w.s(it).toInt() }.toString(), c)
            assertEquals("03e8", points.values(Wish(null, null, null, c), 100, null)[24]!!.content.substring(4, 8), c)
        }
        // A routine saved with the old, softer red.
        val g = FakeGovee().also { open += it }; val h = house(govee = g); h.setKey("Govee", g.key); h.set(h.look()[0].s("id"), Wish(null, null, null, "#ff3b30"))
        assertEquals("colorRgb" to 0xff0000, g.sent.last())
    }

    @Test fun `whites on a light that only has colors`() {
        val g = FakeGovee(whites = false).also { open += it }; val h = house(govee = g); h.setKey("Govee", g.key)
        val d = h.look()[0]; val id = d.s("id"); assertEquals("""["b","c","k"]""", d["can"].toString()); assertEquals("#2f6bff", d.s("c"))
        for (k in listOf(2700, 6500)) {
            h.set(id, Wish(null, null, k, null)); assertEquals("colorRgb" to Tint.white(k).drop(1).toInt(16), g.sent.last())
            time += 100_000; assertEquals(listOf("", "$k"), h.look()[0].let { listOf(it.s("c"), it.s("k")) }, "read back as a white")
        }
        h.set(id, Wish(null, null, null, "#0000ff")); time += 100_000; assertEquals("#0000ff", h.look()[0].s("c"))
        // A Smart Life light keeps its white when it is dimmed.
        val only = TuyaPoints("d", 20, 21, 22, color = 24)
        val v = only.values(Wish(null, 50, null, null), 100, Tint.white(2700)); assertEquals("colour", v[21]!!.content); assertEquals("01f4", v[24]!!.content.takeLast(4))
    }
}
