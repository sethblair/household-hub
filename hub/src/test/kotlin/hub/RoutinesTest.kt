package hub

import kotlinx.serialization.json.*
import java.io.File
import java.time.*
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.test.*

class RoutinesTest {
    private val dir: File = createTempDirectory("routines").toFile()
    private val lights = mutableListOf<FakeWiz>()
    private val zone = ZoneId.of("America/New_York")
    private var time = at("2026-06-22T21:00") // a Monday
    @AfterTest fun clean() { lights.forEach { it.close() }; dir.deleteRecursively() }

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun light(n: Int) = FakeWiz("127.0.5.$n", "a8bb500700%02d".format(n)).also { lights += it }
    private val store by lazy { Store(dir) }
    private val house by lazy { House(store, TestVault(), testWiz(lights.map { it.ip })) { System.currentTimeMillis() }.also { it.findWiz() } }
    private fun routines() = Routines(store, house, { time }, { zone }, 50)
    private fun body(name: String, at: String, time: String = "", days: List<Int> = (1..7).toList(), shift: Int = 0, steps: List<JsonObject> = house.names().keys.map { step(it) }) = buildJsonObject {
        put("name", name); put("at", at); put("time", time); put("shift", shift); put("days", JsonArray(days.map(::JsonPrimitive))); put("steps", JsonArray(steps))
    }
    private fun step(dev: String, on: Boolean = true, b: Int? = null, c: String? = null, k: Int? = null) = buildJsonObject { put("dev", dev); put("on", on); put("b", b); put("c", c); put("k", k) }
    private fun Routines.one() = status()["routines"]!!.jsonArray[0].jsonObject

    @Test fun `the sun matches published times`() {
        fun near(day: String, la: Double, lo: Double, z: String, rise: Boolean, want: String) {
            val got = Sun.at(LocalDate.parse(day), la, lo, rise)!!
            val ref = LocalDateTime.parse("${day}T$want").atZone(ZoneId.of(z)).toInstant().toEpochMilli()
            assertTrue(abs(got - ref) <= 120_000, "$z $day $rise: ${Instant.ofEpochMilli(got).atZone(ZoneId.of(z))}")
        }
        near("2026-06-21", 40.7128, -74.0060, "America/New_York", false, "20:31")
        near("2026-06-21", 40.7128, -74.0060, "America/New_York", true, "05:25")
        near("2026-12-21", 51.5074, -0.1278, "Europe/London", true, "08:04")
        near("2026-12-21", 51.5074, -0.1278, "Europe/London", false, "15:53")
        assertNull(Sun.at(LocalDate.parse("2026-06-21"), 69.65, 18.96, false), "no sunset in Tromsø in June")
        // The answer belongs to the day that was asked for, on both sides of the date line.
        for ((z, lo) in listOf("Pacific/Auckland" to 174.76, "Pacific/Honolulu" to -157.86)) for (rise in listOf(true, false))
            assertEquals(LocalDate.parse("2026-03-10"), Instant.ofEpochMilli(Sun.at(LocalDate.parse("2026-03-10"), if (lo > 0) -36.85 else 21.3, lo, rise)!!).atZone(ZoneId.of(z)).toLocalDate())
    }

    @Test fun `runs once at its time, on its days`() {
        light(1); val r = routines(); val id = r.save(null, body("Goodnight", "time", "22:30", listOf(1, 3)))
        assertEquals(emptyList(), r.tick()); time = at("2026-06-22T22:29"); assertEquals(emptyList(), r.tick())
        time = at("2026-06-22T22:30"); assertEquals(listOf(id), r.tick()); assertEquals(emptyList(), r.tick())
        time += 60_000; assertEquals(emptyList(), routines().tick(), "not again after a restart")
        time = at("2026-06-23T22:30"); assertEquals(emptyList(), r.tick(), "not on Tuesday")
        assertEquals(at("2026-06-24T22:30"), r.one()["next"]!!.jsonPrimitive.long)
        time = at("2026-06-24T22:38"); assertEquals(listOf(id), routines().tick(), "a little late, after an app update")
        time = at("2026-06-29T23:00"); assertEquals(emptyList(), r.tick(), "too late to be wanted")
    }

    @Test fun `saving or turning on never runs a time that has passed`() {
        light(2); time = at("2026-06-22T22:32"); val r = routines()
        val id = r.save(null, body("Late", "time", "22:30")); assertEquals(emptyList(), r.tick())
        r.enable(id, false); time = at("2026-06-23T22:30"); assertEquals(emptyList(), r.tick()); assertEquals(JsonNull, r.one()["next"])
        time += 60_000; r.enable(id, true); assertEquals(emptyList(), r.tick())
        time = at("2026-06-24T22:30"); assertEquals(listOf(id), r.tick())
    }

    @Test fun `sunset follows the home town`() {
        light(3); val r = routines()
        assertTrue("weather" in assertFailsWith<House.Problem> { r.save(null, body("Porch", "sunset")) }.message!!)
        store.put("place", 0, buildJsonObject { put("n", "New York"); put("la", 40.7128); put("lo", -74.0060) })
        time = at("2026-06-22T19:00"); val id = r.save(null, body("Porch", "sunset", shift = -30))
        assertTrue(abs(r.one()["next"]!!.jsonPrimitive.long - at("2026-06-22T20:01")) < 120_000)
        time = at("2026-06-22T19:55"); assertEquals(emptyList(), r.tick()); time = at("2026-06-22T20:04"); assertEquals(listOf(id), r.tick())
    }

    @Test fun `every device gets its own change, and a silent one is reported`() {
        val a = light(4); val b = light(5); val c = light(6); val r = routines(); val (x, y, z) = house.names().keys.toList()
        a.pilot = buildJsonObject { put("state", true) }
        val id = r.save(null, body("Movie", "tap", steps = listOf(step(x, false, 40), step(y, true, 30, "#7a3cff"), step(z, true, 60, k = 2700))))
        c.silent = true
        val got = r.run(id)
        assertEquals("false", a.pilot["state"]!!.jsonPrimitive.content); assertFalse("dimming" in a.pilot, "off sends nothing else")
        assertEquals("30", b.pilot["dimming"]!!.jsonPrimitive.content); assertEquals("true", b.pilot["state"]!!.jsonPrimitive.content); assertTrue("r" in b.pilot)
        assertEquals("2", got["done"]!!.jsonPrimitive.content); assertEquals(listOf("Wiz light 3 did not respond."), got["missed"]!!.jsonArray.map { it.jsonPrimitive.content })
        c.silent = false; assertEquals(0, r.run(id)["missed"]!!.jsonArray.size); assertEquals("60", c.pilot["dimming"]!!.jsonPrimitive.content)
        assertEquals(0, r.one()["missed"]!!.jsonArray.size)
        house.forget(z); assertTrue("no longer connected" in r.run(id)["missed"].toString())
        r.save(id, body("Movie", "tap", steps = listOf(step(y), step(z)))); assertEquals(2, r.one()["steps"]!!.jsonArray.size, "kept until a person removes it")
    }

    @Test fun `refuses what makes no sense`() {
        light(7); val r = routines()
        for (b in listOf(body(" ", "tap"), body("A", "noon"), body("A", "time", "24:00"), body("A", "time", ""), body("A", "time", "08:00", listOf(9)), body("A", "tap", steps = emptyList()), body("A", "tap", steps = listOf(step("nobody"))), body("A", "tap", steps = listOf(step(house.names().keys.first(), c = "red")))))
            assertFailsWith<House.Problem>(b.toString()) { r.save(null, b) }
        assertFailsWith<House.Problem> { r.run("gone") }
        val id = r.save(null, body("Kept", "time", "07:15")); assertEquals("Kept", routines().one()["name"]!!.jsonPrimitive.content)
        r.delete(id); assertEquals(0, routines().status()["routines"]!!.jsonArray.size)
    }
}
