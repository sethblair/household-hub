package hub

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.client.HttpClient
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class HubTest {
    private val dir: File = createTempDirectory("hub").toFile()
    @AfterTest fun clean() { dir.deleteRecursively() }

    @Test fun `only this device and the private network get in`() {
        listOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "100.64.0.1", "100.127.255.254", "fd7a:115c:a1e0::1").forEach { assertTrue(Network.allowed(it), it) }
        listOf("192.168.1.20", "10.0.0.2", "100.63.0.1", "100.128.0.1", "8.8.8.8", "fd7a:115c:a1e1::1", "example.com", "", "cafe").forEach { assertFalse(Network.allowed(it), it) }
    }

    @Test fun `a website cannot use its own name for the hub`() {
        listOf("localhost:8420", "127.0.0.1:8420", "tablet:8420", "tablet.tail1234.ts.net", "100.90.1.2:8420", "[::1]:8420", "[fd7a:115c:a1e0::1]").forEach { assertTrue(Network.allowedHost(it), it) }
        listOf("evil.example", "evil.example:8420", "192.168.1.5:8420", "", "ts.net.evil.example").forEach { assertFalse(Network.allowedHost(it), it) }
    }

    @Test fun `codes work once, expire, and stop after five misses`() {
        var t = 0L
        val p = Pairing(Store(dir)) { t }
        val c = p.newCode()
        val (_, token) = assertNotNull(p.redeem(c.chunked(4).joinToString(" "), "Laptop"))
        assertEquals("Laptop", p.deviceFor(token)?.name)
        assertNull(p.redeem(c, "Again"))
        val old = p.newCode(); t += Pairing.LIFETIME_MS + 1
        assertNull(p.redeem(old, "Late"))
        val guessed = p.newCode()
        repeat(5) { assertNull(p.redeem("1", "Guess")) }
        assertNull(p.redeem(guessed, "Guess"))
        assertFalse(token in File(dir, "devices.json").readText())
    }

    @Test fun `stale writes are refused and data survives a restart`() {
        val s = Store(dir)
        assertIs<PutResult.Saved>(s.put("events", 0, JsonPrimitive("a")))
        assertIs<PutResult.Conflict>(s.put("events", 0, JsonPrimitive("b")))
        assertIs<PutResult.Saved>(s.put("events", 1, JsonPrimitive("c")))
        assertEquals(Doc(2, JsonPrimitive("c")), Store(dir).all()["events"])
        assertFailsWith<IllegalArgumentException> { s.put("../x", 0, JsonNull) }
    }

    @Test fun `a damaged file does not stop the hub, and is kept aside`() {
        Store(dir).run { put("events", 0, JsonPrimitive("a")); put("notes", 0, JsonPrimitive("b")); saveLocal("house", JsonObject(emptyMap())) }
        File(dir, "docs/events.json").writeText("{\"rev\":1,\"val"); File(dir, "house.local.json").writeText("")
        val s = Store(dir); assertEquals(setOf("notes"), s.all().keys); assertNull(s.local("house")); assertTrue(File(dir, "docs/events.json.damaged").exists())
    }

    @Test fun `the tablet's own screen stays one device with its settings`() {
        val p = Pairing(Store(dir)); val a = assertNotNull(p.own(null, "This tablet")); val id = p.deviceFor(a)!!.id
        assertNull(p.own(a, "This tablet")); val s = Store(dir); val q = Pairing(s); val b = assertNotNull(q.own("lost", "This tablet"))
        assertEquals(id, q.deviceFor(b)?.id); assertNull(q.deviceFor(a)); assertEquals(1, s.devices().size)
        s.removeDevice(id); assertNotNull(q.own(b, "This tablet")); assertEquals(1, s.devices().size)
    }

    @Test fun `each screen's settings are kept, copied only when asked, and go with the screen`() {
        val s = Store(dir); val p = Pairing(s); val a = p.trust("Wall").first.id; val b = p.trust("Phone").first.id; val l = Looks(s)
        fun of(d: String) = Looks(Store(dir)).of(d)
        val values = Json.parseToJsonElement("""{"theme":"dark","rail":["home","notes"],"events":[1]}""") as JsonObject
        assertEquals(1, l.save(a, values, buildJsonObject { put("wx-early", "true"); put("other", "x") }))
        assertEquals(setOf("theme", "rail"), of(a)["values"]!!.jsonObject.keys); assertEquals(setOf("wx-early"), of(a)["pages"]!!.jsonObject.keys)
        assertEquals("0", of(b)["rev"].toString()); assertFalse(l.copy("nobody", b)); assertTrue(l.copy(a, b)); assertEquals(of(a)["values"], of(b)["values"])
        s.removeDevice(a); l.save(b, values, JsonObject(emptyMap())); assertFalse(l.has(a)); assertFalse("looks" in s.all())
    }

    @Test fun `a home layout keeps only sizes and places that fit`() {
        fun home(s: String) = Clean.doc("home", Json.parseToJsonElement(s)).toString()
        val good = """[{"k":"calendar","w":4,"h":6,"l":{"x":2,"y":0,"w":4,"h":6},"p":{"x":0,"y":0,"w":6,"h":6},"m":{"x":0,"y":3,"w":2,"h":6}},{"k":"timer","w":1,"h":1}]"""
        assertEquals(good, home(good))
        val plain = """{"k":"notes","w":2,"h":2}"""
        for (w in listOf("0", "7", "1e9", "2.5", "\"2\"", "\"<img src=x>\"", "null", "[]")) {
            assertEquals("[]", home("""[{"k":"notes","w":$w,"h":2}]"""), w)
            assertEquals("[$plain]", home("""[{"k":"notes","w":2,"h":2,"l":{"x":0,"y":0,"w":$w,"h":2}}]"""), w)
        }
        for (h in listOf("0", "25", "1e9", "\"2\"")) { assertEquals("[]", home("""[{"k":"notes","w":2,"h":$h}]"""), h); assertEquals("[$plain]", home("""[{"k":"notes","w":2,"h":2,"p":{"x":0,"y":0,"w":2,"h":$h}}]"""), h) }
        for (at in listOf("\"x\":-1,\"y\":0", "\"x\":5,\"y\":0", "\"x\":0,\"y\":-1", "\"x\":0,\"y\":201", "\"x\":\"0\",\"y\":0", "\"y\":0")) assertEquals("[$plain]", home("""[{"k":"notes","w":2,"h":2,"l":{$at,"w":2,"h":2}}]"""), at)
        assertEquals("[$plain]", home("""[{"k":"notes","w":2,"h":2,"m":{"x":1,"y":0,"w":2,"h":2}}]"""))
        assertEquals("[$plain]", home("""[$plain,$plain,{"k":"<b>","w":1,"h":1},{"k":"constructor","w":1,"h":1},{"k":4,"w":1,"h":1},{"w":1,"h":1},7]""")); assertEquals("null", home("\"x\"")); assertEquals("null", home("{}"))
        assertEquals("""["home","notes"]""", Clean.doc("rail", Json.parseToJsonElement("""["home",4,"a b","notes","home",{}]""")).toString()); assertEquals(JsonNull, Clean.doc("rail", JsonPrimitive("x")))
        assertEquals("""["notes"]""", Clean.doc("aps", Json.parseToJsonElement("""["notes","<b>",{}]""")).toString())
        assertEquals("""{"kind":"photos","every":30}""", Clean.doc("saver", Json.parseToJsonElement("""{"kind":"photos","every":30,"after":0,"x":{}}""")).toString()); assertEquals("{}", Clean.doc("saver", Json.parseToJsonElement("""{"every":0}""")).toString())
    }

    @Test fun `bad settings saved by an older version are not handed out`() {
        val s = Store(dir); s.saveLocal("looks", Json.parseToJsonElement("""{"a":{"rev":3,"values":{"theme":"dark","rail":"x","home":[{"k":"calendar","w":1000000000,"h":2},{"k":"notes","w":2,"h":2}]},"pages":{}}}""") as JsonObject)
        val b = Pairing(s).trust("Phone").first.id; val want = """{"theme":"dark","home":[{"k":"notes","w":2,"h":2}]}"""
        val l = Looks(s); assertEquals(want, l.of("a")["values"].toString()); assertEquals("3", l.of("a")["rev"].toString()); l.copy("a", b); assertEquals(want, Looks(Store(dir)).of(b)["values"].toString())
    }

    @Test fun `backups open only with the right password`() {
        val docs = mapOf("notes" to JsonPrimitive("private words"))
        val f = Backup.seal(docs, "long enough password")
        assertFalse("private words" in String(f, Charsets.ISO_8859_1))
        assertEquals(docs, Backup.open(f, "long enough password")?.toMap())
        assertNull(Backup.open(f, "wrong password here"))
        assertNull(Backup.open(f.also { it[f.size - 1] = (it[f.size - 1] + 1).toByte() }, "long enough password"))
        assertNull(Backup.open(ByteArray(10), "x"))
    }

    private class Ctx(val client: HttpClient)

    // Runs the real server on a free port, so address checks see real addresses.
    private fun hub(recipes: Recipes = Recipes(), around: Around = Around(), block: suspend Ctx.(Hub) -> Unit) = runBlocking {
        val web = File(dir, "web").apply { mkdirs() }
        File(web, "index.html").writeText("<script src=\"data.js\"></script><script>boot()</script>")
        File(dir, "secret.txt").writeText("secret")
        val h = Hub(Store(File(dir, "data")), folder(web), recipes = recipes, around = around)
        val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") { h.install(this) }.start()
        val port = server.engine.resolvedConnectors().first().port
        val client = HttpClient(io.ktor.client.engine.cio.CIO) {
            followRedirects = false
            install(io.ktor.client.plugins.DefaultRequest) { url("http://127.0.0.1:$port/") }
        }
        try { client.use { Ctx(it).block(h) } } finally { server.stop(0, 0) }
    }
    private fun HttpRequestBuilder.json(s: String) { header("X-Hub", "1"); setBody(s) }
    private suspend fun Ctx.pair(h: Hub): String {
        val r = client.post("/api/pair") { json("""{"code":"${h.pairing.newCode()}","name":"T"}""") }
        assertEquals(HttpStatusCode.OK, r.status)
        val set = r.headers["Set-Cookie"]!!
        assertTrue("HttpOnly" in set && "SameSite=Strict" in set, set)
        return set.substringBefore(';')
    }

    @Test fun `nothing is readable before pairing`() = hub {
        val c = client
        assertEquals(HttpStatusCode.Unauthorized, c.get("/api/docs").status)
        assertEquals(HttpStatusCode.Unauthorized, c.get("/api/changes").status)
        assertEquals("/pair", c.get("/").headers["Location"])
        assertEquals("/pair", c.get("/_hub/sync.js").headers["Location"])
        assertEquals(HttpStatusCode.Unauthorized, c.post("/api/pair/code") { json("{}") }.status)
        assertEquals(HttpStatusCode.Forbidden, c.get("/pair") { header("Host", "evil.example") }.status)
        assertEquals(HttpStatusCode.OK, c.get("/pair").status)
    }

    @Test fun `a paired screen reads, writes and can be removed`() = hub { h ->
        val ck = pair(h)
        suspend fun put(rev: Int, v: String, marked: Boolean = true) = client.put("/api/docs/fav") { header("Cookie", ck); if (marked) header("X-Hub", "1"); setBody("""{"rev":$rev,"value":$v}""") }
        assertEquals(HttpStatusCode.Forbidden, put(0, "[]", marked = false).status)
        assertEquals(HttpStatusCode.OK, put(0, "[1]").status)
        val clash = put(0, "[2]")
        assertEquals(HttpStatusCode.Conflict, clash.status)
        assertEquals("""{"rev":1,"value":[1]}""", clash.bodyAsText())
        assertTrue("/_hub/start.js" in client.get("/") { header("Cookie", ck) }.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.get("/..%2Fsecret.txt") { header("Cookie", ck) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/docs/fav") { header("Cookie", ck); json("nope") }.status)

        val file = client.post("/api/backup") { header("Cookie", ck); json("""{"password":"correct horse battery"}""") }.readRawBytes()
        put(1, "[9]")
        val b64 = java.util.Base64.getEncoder().encodeToString(file)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/restore") { header("Cookie", ck); json("""{"file":"$b64","password":"nope"}""") }.status)
        assertEquals(HttpStatusCode.OK, client.post("/api/restore") { header("Cookie", ck); json("""{"file":"$b64","password":"correct horse battery"}""") }.status)
        assertEquals("""{"fav":{"rev":3,"value":[1]}}""", client.get("/api/docs") { header("Cookie", ck) }.bodyAsText())

        val id = Json.parseToJsonElement(client.get("/api/devices") { header("Cookie", ck) }.bodyAsText()).jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        client.delete("/api/devices/$id") { header("Cookie", ck); header("X-Hub", "1") }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/docs") { header("Cookie", ck) }.status)
    }

    @Test fun `local events are only for paired screens and public addresses`() = hub { h ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/around?url=https://a.example/").status)
        val ck = pair(h)
        for (u in listOf("", "http://93.184.216.34/", "https://127.0.0.1/", "https://192.168.1.1/x.ics", "https://100.90.1.2/", "webcal://10.0.0.2/x", "file:///etc/passwd"))
            assertEquals(HttpStatusCode.BadRequest, client.get("/api/around") { header("Cookie", ck); url { parameters.append("url", u) } }.status, u)
    }

    private fun pollenPage(lat: String = "39.73", weed: String = "low") = """<input id="pollenlat" class="pollen-lat" type="hidden" value="$lat" /><input id="pollenlng" type="hidden" value="-104.99" />""" +
        listOf("Thursday December 31", "Friday January 1").joinToString("") {
            """<p class="date-heading">Denver | $it </p><input data-id="TreesRiskData" type="hidden" value="very-high" /><p class="ppm-level tree-ppm">812 PPM</p><p class="allergen-type tree-type">Cypress/Juniper/Cedar</p>""" +
            """<input data-id="GrassRiskData" type="hidden" value="low" /><p class="ppm-level grass-ppm">0 PPM</p><input data-id="WeedsRiskData" type="hidden" value="$weed" />"""
        }
    private fun pollen(page: () -> String) = Pollen({ clock }, { java.time.LocalDate.of(2026, 12, 31) }) { asked += it; page() }
    private val asked = mutableListOf<String>()
    private var clock = 0L

    @Test fun `pollen is read, dated across new year and kept for three hours`() = runBlocking {
        val p = pollen { pollenPage() }
        val days = assertNotNull(p.at("Denver, Colorado", 39.74, -104.98))["days"]!!.jsonArray
        assertEquals(listOf("2026-12-31", "2027-01-01"), days.map { it.jsonObject["date"]!!.jsonPrimitive.content })
        assertEquals("""{"level":3,"ppm":812,"from":"Cypress/Juniper/Cedar"}""", days[0].jsonObject["tree"].toString())
        assertTrue(asked.single().endsWith("?city=Denver%2C+Colorado"))
        clock = 3 * 3600_000L - 1; p.at("Denver, Colorado", 39.74, -104.98); assertEquals(1, asked.size)
        clock += 1; p.at("Denver, Colorado", 39.74, -104.98); assertEquals(2, asked.size)
    }

    @Test fun `a wrong town, a changed page or a failure is not available, never low`() = runBlocking {
        assertNull(pollen { pollenPage(lat = "45.5") }.at("Denver", 39.74, -104.98))
        assertNull(pollen { pollenPage(weed = "") }.at("Denver", 39.74, -104.98))
        assertNull(pollen { "<html>New design</html>" }.at("Denver", 39.74, -104.98))
        val p = pollen { error("offline") }
        asked.clear()
        assertNull(p.at("Denver", 39.74, -104.98)); assertNull(p.at("Denver", 39.74, -104.98)); assertEquals(1, asked.size)
        clock += 10 * 60_000L; p.at("Denver", 39.74, -104.98); assertEquals(2, asked.size)
    }

    @Test fun `pollen needs pairing and a real place`() = hub { h ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/pollen?name=Denver&lat=39.7&lon=-105").status)
        val ck = pair(h)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pollen?name=Denver&lat=x&lon=-105") { header("Cookie", ck) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/pollen?name=Denver&lat=NaN&lon=-105") { header("Cookie", ck) }.status)
    }

    @Test fun `undated dinners get dates once and keep them`() {
        val dir = java.nio.file.Files.createTempDirectory("dinners").toFile()
        try {
            var day = java.time.LocalDate.of(2026, 12, 31)
            fun open() = Store(dir) { day }
            val old = Json.parseToJsonElement("""["Soup","Tacos"]""")
            val dated = """[{"id":"2026-12-31","t":"Soup"},{"id":"2027-01-01","t":"Tacos"}]"""
            open().put("meals", 0, old)
            assertEquals(dated, open().all().getValue("dinners").value.toString())
            day = day.plusDays(3)
            val s = open()
            assertEquals(dated, s.all().getValue("dinners").value.toString())
            assertTrue("meals" !in s.all())
            // An older backup is converted too. Dinners that already have dates are left alone.
            s.restore(mapOf("meals" to old))
            assertEquals("""[{"id":"2027-01-03","t":"Soup"},{"id":"2027-01-04","t":"Tacos"}]""", s.all().getValue("dinners").value.toString())
            s.restore(mapOf("meals" to old, "dinners" to Json.parseToJsonElement(dated)))
            assertEquals(dated, s.all().getValue("dinners").value.toString())
        } finally { dir.deleteRecursively() }
    }

    private val sites = java.util.Collections.synchronizedList(mutableListOf<String>())
    @Test fun `a phone's share button can add recipe links and nothing else`() = hub(Recipes { u, _ -> sites += u; if ("slow" in u) throw java.io.InterruptedIOException("timeout"); if ("picture" in u) error("the phone does not wait for a picture"); if ("none" in u) Recipes.Page("text/html", "<p>".toByteArray()) else Recipes.Page("text/html", """<script type="application/ld+json">{"@type":"Recipe","name":"Mac &amp; cheese","image":"/picture","recipeIngredient":["1 onion"]}</script>""".toByteArray()) }, Around(fetch = { error("no calendar") })) { h ->
        val (phone, key) = h.pairing.trust("Phone", Share.KIND); val screen = pair(h)
        suspend fun send(q: String) = client.get("/send/$key?link=$q").bodyAsText()
        suspend fun waiting() = (Json.parseToJsonElement(client.get("/api/docs") { header("Cookie", screen) }.bodyAsText()).jsonObject["mealin"]?.jsonObject?.get("value") as? JsonArray).orEmpty()
        assertTrue("Copy the address" in client.get("/send/$key").bodyAsText())
        assertEquals("Mac & cheese is opening on the tablet, and it's in your favorites.", send("https://93.184.216.34/mac?a=1&b=2"))
        assertEquals("https://93.184.216.34/mac?a=1&b=2", waiting().single().jsonObject["u"]!!.jsonPrimitive.content)
        assertEquals("Mac & cheese is already on its way to the tablet.", send("https%3A%2F%2F93.184.216.34%2Fmac%3Fa%3D1%26b%3D2"))
        assertTrue(send("https://93.184.216.34/none").startsWith("No recipe")); assertTrue(send("hello").startsWith("No link")); assertTrue(send("").startsWith("No link"))
        assertTrue(send("https://93.184.216.34/slow").startsWith("That website took too long"))
        for (u in listOf("https://127.0.0.1/", "https://192.168.1.1/", "https://100.90.1.2/", "http://localhost/")) assertTrue(send(u).startsWith("That link can't"), u)
        // Only the tablet's own address, with the key and without it.
        val at = client.get("/send/$key").request.url.let { "http://${it.host}:${it.port}" }
        for (u in listOf("$at/send/$key?link=", "$at/send/$key", "$at/", "http%3A%2F%2F${at.drop(7)}%2Fsend%2F$key%3Flink%3D")) send(u).let { r -> assertTrue(r.startsWith("The button sent the tablet's own address") && key !in r, "$u $r") }
        // Encoded once more than the link, the address stays in it. Then no website may be asked.
        fun enc(t: String) = java.net.URLEncoder.encode(t, "UTF-8").replace("+", "%20")
        val food = "https://93.184.216.34/key"; val own = "$at/send/$key?link="
        for (x in listOf(food + enc(own), enc(food + enc(own)), enc("$food?from=$key"), "$food?from=$key", enc("A | $food | $key\nB | $food/b"))) assertTrue(send(x).startsWith("The button sent the tablet's own address"), x)
        assertTrue(sites.none { key in it || "/key" in it }); assertTrue(sites.isNotEmpty())
        assertTrue(send("https://nowhere.invalid/a").startsWith("The tablet can't find nowhere.invalid."))
        assertEquals(1, waiting().size)
        repeat(30) { send("https://93.184.216.34/$it") }; assertEquals(Share.MOST, waiting().size)

        // The key is not a screen's, in the address or as a cookie, and a screen's key is not a phone's.
        for (p in listOf("/api/docs", "/api/devices", "/api/recipe?url=https://93.184.216.34/", "/api/mac/status", "/api/changes")) assertEquals(HttpStatusCode.Unauthorized, client.get(p) { header("Cookie", "hub_device=$key") }.status, p)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/pair/code") { json("{}"); header("Cookie", "hub_device=$key") }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/share") { json("{}") }.status)
        assertEquals("/pair", client.get("/share").headers["Location"])
        for (k in listOf(screen.substringAfter('='), "x", key.dropLast(1), sha(key))) assertEquals(HttpStatusCode.Forbidden, client.get("/send/$k?link=https://93.184.216.34/z").status)
        for (p in listOf("/send/", "/send/$key/x", "/send/../api/docs", "/send/%2e%2e/api/docs", "/send//api/docs")) client.get(p).let { r -> assertTrue(r.status != HttpStatusCode.OK && "mealin" !in r.bodyAsText(), "$p ${r.status}") }
        assertEquals(HttpStatusCode.Forbidden, client.get("/send/$key") { header("Host", "evil.example") }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/api/devices/${phone.id}") { json(""); header("Cookie", screen) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/send/$key?link=https://93.184.216.34/late").status)
    }
    @Test fun `a phone can send calendars to Around town`() {
        val feed = "BEGIN:VCALENDAR\r\nX-WR-CALNAME;X=1:Story\\, times <b>\r\nEND:VCALENDAR\r\n"; val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        hub(Recipes { u, _ -> if ("down" in u) error("down") else Recipes.Page("text/html", (if ("soup" in u) """<script type="application/ld+json">{"@type":"Recipe","name":"Soup"}</script>""" else "<p>").toByteArray()) },
            Around(fetch = { asked += it; if ("cal" in it) feed else "<p>" })) { h ->
            val (phone, key) = h.pairing.trust("Phone", Share.KIND); val screen = pair(h)
            suspend fun send(t: String) = client.get("/send/$key?link=" + java.net.URLEncoder.encode(t, "UTF-8").replace("+", "%20")).bodyAsText()
            suspend fun list() = (Json.parseToJsonElement(client.get("/api/docs") { header("Cookie", screen) }.bodyAsText()).jsonObject["around"]?.jsonObject?.get("value") as? JsonArray).orEmpty().map { it.jsonObject }
            val ip = "https://93.184.216.34"
            // One link. A feed names itself, and webcal is read as https.
            assertEquals("Added Story, times to Around town.", send("webcal://93.184.216.34/cal1.ics"))
            assertEquals("$ip/cal1.ics", list().single()["u"]!!.jsonPrimitive.content)
            assertEquals("That calendar is already in Around town.", send("$ip/cal1.ics"))
            assertEquals("Soup is opening on the tablet, and it's in your favorites.", send("$ip/soup"))
            assertEquals("No recipe or calendar was found there.", send("$ip/other"))
            // A list, with a private address, a page that is no calendar and one that is already there.
            assertEquals("Added 2 calendars to Around town. Already there: 1. Could not be read: Home, 93.184.216.34.",
                send("My list\nLibrary | $ip/cal2?a=1&b=x+y%20z | \n\nClosings | $ip/cal3 | Lakeside | Hilltop\n$ip/cal1.ics\nHome | https://192.168.1.1/cal\n$ip/other"))
            assertTrue(asked.none { "192.168" in it })
            assertEquals(listOf("Library" to null, "Closings" to "Lakeside, Hilltop"), list().drop(1).map { it["n"]!!.jsonPrimitive.content to it["w"]?.jsonPrimitive?.content })
            assertEquals("$ip/cal2?a=1&b=x+y%20z", list()[1]["u"]!!.jsonPrimitive.content)
            // Limits, and a key that was removed.
            assertTrue(send((1..13).joinToString("\n") { "$ip/cal-$it" }).startsWith("Send up to 12")); assertTrue(send("x".repeat(6100)).startsWith("That is too long"))
            repeat(5) { r -> send((1..10).joinToString("\n") { "$ip/cal-$r-$it" }) }; assertEquals(Share.MOST_SOURCES, list().size)
            assertTrue("no room" in send("$ip/cal-last"))
            h.pairing.let { client.delete("/api/devices/${phone.id}") { json(""); header("Cookie", screen) } }
            assertEquals(HttpStatusCode.Forbidden, client.get("/send/$key?link=$ip/cal-late").status)
        }
    }

    @Test fun `a shared list is read line by line`() {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        assertEquals(listOf(Share.Line("https://a.example/x?y=1&z=2", "Lib")), Share.lines(enc("Lib | https://a.example/x?y=1&z=2#top")))
        assertEquals(listOf(Share.Line("https://food.example/a%20b")), Share.lines(enc("Stew | Food\nhttps://food.example/a%20b\nhttps://food.example/a%20b")), "a page's title comes with its link")
        assertEquals(listOf(Share.Line("https://food.example/a?x=1&y=2")), Share.lines("https://food.example/a?x=1&y=2"), "as it is, from a button made earlier")
        // The button's own address was encoded along with the link, or the link was already encoded inside it.
        val key = "0a".repeat(32); val page = "http://100.90.1.2:8420/send/$key"; val own = "$page?link="
        for (x in listOf(enc(own + "https://food.example/a?x=1&y=2"), enc(own + enc("https://food.example/a?x=1&y=2")), own + "https://food.example/a?x=1&y=2", own + enc("https://food.example/a?x=1&y=2"), enc(page + "https://food.example/a?x=1&y=2"), enc(enc(own + "https://food.example/a?x=1&y=2")), enc("https://food.example/a?x=1&y=2$own"), "https://food.example/a?x=1&y=2$own", enc("$own\nhttps://food.example/a?x=1&y=2")))
            assertEquals(listOf(Share.Line("https://food.example/a?x=1&y=2")), Share.lines(x, key), x)
        assertEquals(2, Share.lines(enc(own + "A | https://a.example/x\nB | https://b.example/x"), key).size)
        for (x in listOf(own, page, own + own + own, "$own hello", enc(enc(enc(own))))) assertEquals(emptyList(), Share.lines(enc(x), key), x)
        for (bad in listOf("", "%", "%zz", enc("a | b | c"), enc("file:///etc/passwd"), enc("| |"))) assertEquals(emptyList(), Share.lines(bad), bad)
    }
    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun `the link is found in what a phone sends`() {
        assertEquals("https://food.example/a?x=1&y=2", Share.link("https://food.example/a?x=1&y=2#steps"))
        assertEquals("https://food.example/a", Share.link("Try%20this%20http://food.example/a%20tonight"))
        assertEquals("https://food.example/a b".substringBefore(' '), Share.link("https%3A%2F%2Ffood.example%2Fa"))
        assertEquals("https://food.example/cr%C3%A8me", Share.link("https://food.example/cr%C3%A8me"))
        for (bad in listOf("", "food", "%", "%zz", "ftp://x.example/", "https://", "https://f.example/" + "a".repeat(3000))) assertNull(Share.link(bad), bad.take(30))
        val (size, path) = Share.qr("http://100.127.255.254:8420/send/" + "a".repeat(64)); assertTrue(size in 21..177 && Regex("[Mhvz0-9 -]+").matches(path))
    }

    @Test fun `a phone can pick up one recipe with a one-off key, and nothing else`() = hub { h ->
        val screen = pair(h)
        val r = client.post("/api/pick") { json("""{"t":"Soup","url":"https://food.example/soup","ing":["1 onion"]}"""); header("Cookie", screen) }
        assertEquals(HttpStatusCode.OK, r.status); assertTrue("web" in Json.parseToJsonElement(r.bodyAsText()).jsonObject)
        assertFalse("web" in Json.parseToJsonElement(client.post("/api/pick") { json("""{"t":"Soup","url":"javascript:alert(1)"}"""); header("Cookie", screen) }.bodyAsText()).jsonObject)
        assertEquals(HttpStatusCode.OK, client.post("/api/pick") { json("""{"t":"Soup","url":"https://food.example/${"湯".repeat(700)}"}"""); header("Cookie", screen) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/pick") { json("{}") }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/pick") { json("{}"); header("Cookie", "hub_device=" + h.pairing.trust("Phone", Share.KIND).second) }.status)
        for (p in listOf("/pick/x", "/pick/", "/pick/../api/docs", "/pick/%2e%2e/api/docs", "/pick//api/docs", "/pick/${screen.substringAfter('=')}")) client.get(p).let { a -> assertTrue(a.status != HttpStatusCode.OK && "\"rev\"" !in a.bodyAsText(), "$p ${a.status}") }
        assertEquals(HttpStatusCode.Forbidden, client.get("/pick/x") { header("Host", "evil.example") }.status)
    }

    @Test fun `a recipe page escapes everything, ends after a day and does not pile up`() {
        var t = 0L; val p = Pick { t }
        val bad = "<img src=x onerror=alert(1)>\"'"
        val o = buildJsonObject { put("t", "$bad {{need}}"); put("about", bad); put("url", "https://food.example/a?b=1&c='x'"); put("img", "data:image/svg+xml;base64,AAAA"); putJsonArray("ing") { add(bad); add(""); add(JsonNull) }; putJsonArray("steps") { add(bad) } }
        val key = p.add(o); val html = assertNotNull(p.page(key))
        assertFalse("<img" in html); assertFalse("alert(1)>" in html); assertTrue("&#39;x&#39;" in html && "{{need}}" in html); assertEquals(1, Regex("checkbox\"><").findAll(html).count())
        assertTrue("<img src=\"data:image/png;base64,AAAA\"" in Pick.html(JsonObject(o + ("img" to JsonPrimitive("data:image/png;base64,AAAA")))))
        for (u in listOf("http://food.example/", "https://a b", "https://x\"y", "https://f.example/" + "a".repeat(900), "")) assertNull(Pick.website(buildJsonObject { put("url", u) }), u.take(30))
        assertNull(p.page("x")); assertNull(p.page(null)); t = Pick.LIFETIME_MS; assertNull(p.page(key))
        val first = p.add(o); repeat(Pick.MOST) { p.add(o) }; assertNull(p.page(first))
    }

    @Test fun `a link that is waiting is not added twice, and carries its time`() {
        val one = assertNotNull(Share.add(emptyList(), "https://f.example/", "Soup", 5)); assertEquals("5", one[0].jsonObject["at"].toString())
        assertNull(Share.add(one, "https://f.example/", "Soup", 6)); assertEquals(2, Share.add(one, "https://f.example/b", "Stew", 6)?.size)
    }
}
