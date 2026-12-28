package hub

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class TuyaTest {
    private val dir: File = createTempDirectory("tuya").toFile()
    private val smart = fakeSmartLife()
    private val cloud = FakeTuyaCloud(smart)
    private var time = 1_000_000L
    private val house = House(Store(dir), TestVault(), testWiz(emptyList()), cloud = TuyaCloud(cloud.roots.map { it.toHttpUrl() }), tuya = testTuya()) { time }
    @AfterTest fun clean() { cloud.close(); smart.forEach { it.close() }; dir.deleteRecursively() }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun look() = house.status()["devices"]!!.jsonArray.map { it.jsonObject }
    private fun until(what: String, f: (List<JsonObject>) -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!f(look())) { if (System.nanoTime() > end) fail(what + ": " + look()); time += 7000; Thread.sleep(50) } }

    @Test fun `from Tuya's list to working lights`() {
        assertTrue("sign invalid" in assertFailsWith<House.Problem> { house.setTuya(FakeTuyaCloud.ID, "f".repeat(32)) }.message!!)
        assertFailsWith<House.Problem> { house.setTuya("nope", "nope") }
        val r = house.setTuya(FakeTuyaCloud.ID, FakeTuyaCloud.SECRET)
        assertEquals(listOf("3", "1", "1", "1"), listOf("devices", "lost", "behindHub", "leftOut").map { r.s(it) })
        assertEquals(listOf("Desk lamp", "Power strip 1", "Power strip 2"), look().map { it.s("name") })
        assertEquals(listOf("light", "plug", "plug"), look().map { it.s("kind") })
        val secrets = smart.map { it.key } + FakeTuyaCloud.SECRET
        assertFalse(dir.walk().filter { it.isFile }.any { f -> secrets.any { it in f.readText() } }, "keys are locked, the secret is not kept")
        house.status().toString().let { t -> assertFalse(secrets.any { it in t } || "127.0" in t) }

        until("read") { it[0].s("off") == "0" && it[0].s("b") == "100" }
        val lamp = look()[0].s("id")
        house.set(lamp, Wish(null, 50, 4600, null)); assertEquals(listOf("true", "white", "500", "500"), listOf("20", "21", "22", "23").map { smart[0].dps[it]!!.jsonPrimitive.content.let { v -> if (v == "500" || v == "505") "500" else v } })
        house.set(lamp, Wish(null, null, null, "#ff0000")); assertEquals("colour", smart[0].dps["21"]!!.jsonPrimitive.content); assertEquals("000003e801f4", smart[0].dps["24"]!!.jsonPrimitive.content)
        house.set(lamp, Wish(null, 80, null, null)); assertEquals("000003e80320", smart[0].dps["24"]!!.jsonPrimitive.content, "dimming keeps the color")
        until("color") { it[0].s("c") == "#ff0000" && it[0].s("b") == "80" }

        val plug = look()[2].s("id")
        assertTrue("found" in assertFailsWith<House.Problem> { house.set(plug, Wish(true, null, null, null)) }.message!!); assertEquals("1", look()[2].s("lost"))
        for (bad in listOf("8.8.8.8", "127.0.4.1", "")) assertFailsWith<House.Problem>(bad) { house.placeTuya(plug, bad) }
        house.placeTuya(plug, smart[1].ip); house.set(plug, Wish(true, null, null, null)); assertEquals("true", smart[1].dps["2"]!!.jsonPrimitive.content)
        until("both halves") { d -> d.drop(1).all { it.s("on") == "1" && it.s("off") == "0" } }

        // One connection serves many questions, and a part of the news isn't taken for all of it.
        val before = smart.map { it.calls.get() }
        repeat(5) { time += 7000; look(); Thread.sleep(150) }
        assertTrue(smart.zip(before).all { (d, n) -> d.calls.get() - n <= 1 }, "connections are kept")
        smart[0].news = mapOf("22" to JsonPrimitive(300)); smart[1].news = mapOf("9" to JsonPrimitive(5))
        time += 7000; look(); Thread.sleep(400); assertEquals(listOf("1", "1", "1"), look().map { it.s("on") })

        smart[0].silent = true; until("gone") { it[0].s("off") == "1" }; smart[0].silent = false; until("back") { it[0].s("off") == "0" }
        house.edit(lamp, "Reading lamp", "Den", null); house.setTuya(FakeTuyaCloud.ID, FakeTuyaCloud.SECRET); assertEquals("Reading lamp", look()[0].s("name"))
        house.dropKey("Smart Life"); assertTrue(look().isEmpty()); assertNull(Store(dir).local("key-Smart Life"))
    }

    @Test fun `a router that passes no announcements on`() {
        smart.forEach { it.loud = false }; Thread.sleep(600)
        val stranger = FakeTuya("127.0.4.3", "neighbor0001", "neighborneighbor", "3.4", emptyMap(), loud = false)
        try {
            val lan = testTuya((1..9).map { "127.0.4.$it" } + "8.8.8.8")
            // The strip comes first, so the lamp's own answer has to be told apart by its key.
            val found = lan.search(linkedMapOf(smart[1].id to smart[1], smart[0].id to smart[0], "gone00001111" to null).mapValues { (_, d) -> TuyaLan.Wanted((d?.key ?: "x".repeat(16)).toByteArray(), listOf(1)) })
            assertEquals(1, found.strangers)
            assertEquals(mapOf(smart[0].id to "127.0.4.1 3.3", smart[1].id to "127.0.4.2 3.4"), found.found.mapValues { "${it.value.at.hostAddress} ${it.value.version}" })
            val h = House(Store(dir), TestVault(), testWiz(emptyList()), cloud = TuyaCloud(cloud.roots.map { it.toHttpUrl() }), tuya = lan) { time }
            assertEquals("0", h.setTuya(FakeTuyaCloud.ID, FakeTuyaCloud.SECRET).s("lost"))
        } finally { stranger.close() }
    }

    /** The newest devices only speak when asked, and answer to the address inside the question. */
    @Test fun `a device that has to be asked`() {
        smart.forEach { it.loud = false }; Thread.sleep(600)
        val asked = java.net.DatagramSocket(null).apply { reuseAddress = true; bind(java.net.InetSocketAddress("127.0.4.7", TUYA_EAR)) }
        Thread { runCatching { while (true) {
            val p = java.net.DatagramPacket(ByteArray(4096), 4096).also(asked::receive)
            val q = TuyaLan.announcement(p.data.copyOf(p.length))!!
            val a = TuyaLan.pack55aa(0, 35, """{"gwId":"asked0001111","version":"3.5"}""".toByteArray(), null)
            asked.send(java.net.DatagramPacket(a, a.size, java.net.InetAddress.getByName(q.s("ip")), TUYA_EAR))
        } } }.apply { isDaemon = true; start() }
        try { assertEquals("127.0.4.7", testTuya(listOf("127.0.4.7")).find(setOf("asked0001111"), 5000)["asked0001111"]?.at?.hostAddress) } finally { asked.close() }
    }

    @Test fun `on another Wi-Fi`() {
        house.setTuya(FakeTuyaCloud.ID, FakeTuyaCloud.SECRET); assertEquals("0", house.status().s("away"))
        assertEquals("1", House(Store(dir), TestVault(), testWiz(emptyList()), tuya = testTuya(), nearby = { false }) { time }.status().s("away"))
    }

    /** Made with TinyTuya, so both sides of a mistake can't agree with each other. */
    @Test fun `messages match another implementation`() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        val key = "0123456789abcdef".toByteArray()
        assertEquals("000055aa000000070000000a0000000d68656c6c6ffe2f7c610000aa55", hex(TuyaLan.pack55aa(7, 10, "hello".toByteArray(), null)))
        assertEquals("000055aa000000070000000a0000002968656c6c6f67e97ddbb3f85632c0bf59bdc41f43e125f9e5bb4011bd6989ac2c7e1cb5c7c30000aa55", hex(TuyaLan.pack55aa(7, 10, "hello".toByteArray(), key)))
        assertEquals("00006699000000000007000000100000001e303132333435363738396162193f5ead70b2bc762f11903b87d38ed9510a00009966", hex(TuyaLan.pack6699(7, 16, "{}".toByteArray(), key, "0123456789ab".toByteArray())))
    }

    @Test fun `older lights and dimmers`() {
        fun spec(vararg s: Triple<String, Int, String>) = s.map { (c, d, v) -> buildJsonObject { put("code", c); put("dp_id", d); put("values", v) } }
        val old = TuyaCloud.parts("d", "Old", spec(Triple("switch_led", 1, "{}"), Triple("work_mode", 2, "{}"), Triple("bright_value", 3, """{"min":25,"max":255}"""), Triple("colour_data", 5, "{}"))).single().points
        assertEquals("00ff00" + "0078ffff", old.values(Wish(null, null, null, "#00ff00"), 100, null)[5]!!.content)
        assertEquals("#00ff00", old.reading(mapOf(1 to JsonPrimitive(true), 2 to JsonPrimitive("colour"), 5 to JsonPrimitive("007f000078ff80"))).color)
        assertEquals(listOf(25, 255), listOf(1, 100).map { old.values(Wish(null, it, null, null), null, null)[3]!!.int })
        val two = TuyaCloud.parts("d", "Dimmer", spec(Triple("switch_led_1", 1, "{}"), Triple("bright_value_1", 2, """{"min":10,"max":1000}"""), Triple("switch_led_2", 7, "{}"), Triple("bright_value_2", 8, """{"min":10,"max":1000}""")))
        assertEquals(listOf(1 to 2, 7 to 8), two.map { it.points.switch to it.points.bright }); assertEquals(listOf("b"), two[0].points.can)
        assertTrue(TuyaCloud.parts("d", "Sensor", spec(Triple("va_temperature", 1, "{}"))).isEmpty())
    }
}
