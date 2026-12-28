package hub

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class MacTest {
    private val dir: File = createTempDirectory("mac").toFile()
    private var clock = 1_000_000L
    private val store = Store(dir)
    private val sync = RemindersSync(store, { clock })
    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun todos() = (store.all()["todos"]?.value as? JsonArray).orEmpty().map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun save(v: List<JsonObject>) = assertIs<PutResult.Saved>(store.put("todos", store.all()["todos"]?.rev ?: 0, JsonArray(v)))
    private fun todo(id: String, t: String, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("id" to JsonPrimitive(id), "t" to JsonPrimitive(t), "l" to JsonPrimitive("Home"), "due" to JsonNull, "w" to JsonPrimitive("all"), "done" to JsonPrimitive(0)) + more)
    private fun edit(t: String, vararg more: Pair<String, JsonElement>) = save(todos().map { if (it.s("t") == t) JsonObject(it + more) else it })
    private fun mac(n: Int, t: String, due: String? = null, done: Boolean = false, app: String? = null) = MacReminder("x$n", t, due, done, app)

    @Test fun `Apple's list appears, and its edits and deletions follow`() {
        save(listOf(todo("s1", "Sample", "sample" to JsonPrimitive(true)), todo("o", "Other", "l" to JsonPrimitive("Work"))))
        sync.choose("Home")
        assertTrue(sync.push(listOf(mac(1, "Milk", "2026-12-27"), mac(2, "Eggs"))).isEmpty())
        assertEquals(listOf("Other", "Milk", "Eggs"), todos().map { it.s("t") })
        edit("Milk", "w" to JsonPrimitive("sam"))
        assertTrue(sync.push(listOf(mac(1, "Oat milk", "2026-12-28", true), mac(2, "Eggs"))).isEmpty())
        val milk = todos().single { it.s("t") == "Oat milk" }
        assertEquals(listOf("2026-12-28", "1", "sam"), listOf(milk.s("due"), milk.s("done"), milk.s("w")))
        sync.push(listOf(mac(2, "Eggs")))
        assertEquals(listOf("Other", "Eggs"), todos().map { it.s("t") })
    }

    @Test fun `a change on a screen is offered until Apple shows it`() {
        sync.choose("Home"); sync.push(listOf(mac(1, "Milk")))
        edit("Milk", "done" to JsonPrimitive(1))
        // The first answer is lost, so the Mac sends the old list again.
        repeat(2) { assertEquals("""{"done":1}""", sync.push(listOf(mac(1, "Milk"))).single().set.toString()) }
        // Unticked again while the first change was on its way.
        edit("Milk", "done" to JsonPrimitive(0))
        assertEquals("""{"done":0}""", sync.push(listOf(mac(1, "Milk", done = true))).single().set.toString())
        assertTrue(sync.push(listOf(mac(1, "Milk"))).isEmpty())
        // Later the same change is made in Apple. That is theirs and must stay.
        assertTrue(sync.push(listOf(mac(1, "Milk", done = true))).isEmpty())
        assertEquals("1", todos().single().s("done"))
    }

    @Test fun `a new item is made once even if the answer is lost or it is renamed meanwhile`() {
        sync.choose("Home"); save(listOf(todo("a", "Soap")))
        repeat(2) { assertEquals("create", sync.push(emptyList()).single().op) }
        edit("Soap", "t" to JsonPrimitive("Hand soap"))
        val c = sync.push(listOf(mac(1, "Soap", app = "a"))).single()
        assertEquals("update" to "x1", c.op to c.ext)
        assertTrue(sync.push(listOf(mac(1, "Hand soap"))).isEmpty())
        assertEquals("a", todos().single().s("id"))
    }

    @Test fun `a delete waits for undo`() {
        sync.choose("Home"); sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs")))
        val before = todos()
        save(before.filter { it.s("t") != "Milk" })
        assertTrue(sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs"))).isEmpty())
        assertEquals(1, todos().size)
        save(before)
        clock += RemindersSync.UNDO_MS + 1
        assertTrue(sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs"))).isEmpty())
        save(before.filter { it.s("t") != "Milk" })
        sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs"))); clock += RemindersSync.UNDO_MS + 1
        repeat(2) { val d = sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs"))).single(); assertEquals("delete" to "x1", d.op to d.ext) }
        assertTrue(sync.push(listOf(mac(2, "Eggs"))).isEmpty())
        assertEquals(listOf("Eggs"), todos().map { it.s("t") })
    }

    @Test fun `many vanishing at once are put back with their tags`() {
        sync.choose("Home"); val all = (1..7).map { mac(it, "Item $it") }
        sync.push(all); edit("Item 3", "w" to JsonPrimitive("sam")); sync.push(all)
        save(emptyList())
        assertTrue(sync.push(all).isEmpty())
        assertEquals(7, todos().size)
        assertEquals("sam", todos().single { it.s("t") == "Item 3" }.s("w"))
        assertNotNull(sync.status().s("problem"))
    }

    @Test fun `an old backup sends nothing old to Apple, and disconnecting takes only Apple's items`() {
        sync.choose("Home"); sync.push(listOf(mac(1, "Milk"), mac(2, "Eggs")))
        val backup = todos()
        sync.push(listOf(mac(2, "Eggs")))
        save(backup); sync.startOver()
        assertTrue(sync.push(listOf(mac(2, "Eggs"))).isEmpty())
        assertEquals(listOf("Eggs"), todos().map { it.s("t") })
        save(todos() + todo("w", "Mine", "l" to JsonPrimitive("Work")))
        sync.forget()
        assertEquals(listOf("Mine"), todos().map { it.s("t") })
    }

    @Test fun `a new Apple id keeps the item and its tag`() {
        sync.choose("Home"); sync.push(listOf(mac(1, "Milk"))); edit("Milk", "w" to JsonPrimitive("sam")); val id = todos().single().s("id")
        assertTrue(sync.push(listOf(mac(9, "Milk"))).isEmpty())
        assertEquals(listOf(id, "sam"), todos().single().let { listOf(it.s("id"), it.s("w")) })
    }

    @Test fun `an item moved to another list stays there`() {
        sync.choose("Home"); sync.push(listOf(mac(1, "Milk")))
        edit("Milk", "l" to JsonPrimitive("Work"))
        sync.push(listOf(mac(1, "Milk"))); clock += RemindersSync.UNDO_MS + 1
        assertEquals("delete", sync.push(listOf(mac(1, "Milk"))).single().op)
        sync.push(emptyList())
        assertEquals("Work", todos().single().s("l"))
    }

    @Test fun `nothing in a note can run`() {
        val sly = listOf("<img src=x onerror=alert(1)>", "<<x>img src=x onerror=alert(1)>", "<scr<b>ipt>alert(1)</script>", "<svg/onload=alert(1)>", "<img src=x onerror=alert(1) ", "<b onclick='x>y'>", "<!--><img src=x onerror=a>-->", "<p title=\"><img src=x onerror=a>\">", "<a href='javascript:a'>go</a>")
        for (s in sly) assertTrue(Regex("<(?!/?(p|div|br|b|h1|ul|li)>)").find(Notes.clean(s)) == null, "$s -> ${Notes.clean(s)}")
        assertEquals("<div><h1>Wifi</h1></div><ul><li>5 &lt; 6 &amp; more</li></ul>", Notes.clean("<div><h1 style=\"x\">Wifi</h1></div><ul class=a><li>5 &lt; 6 &amp; more</li></ul>"))
    }

    @Test fun `the Mac can hand things over but not look around`() = runBlocking {
        val hub = Hub(store, { null }, photosDir = dir)
        val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") { hub.install(this) }.start()
        val base = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}"
        val http = HttpClient(io.ktor.client.engine.cio.CIO)
        suspend fun ask(m: HttpMethod, path: String, key: String, body: Any? = null) = http.request(base + path) { method = m; header("X-Hub", "1"); header("Cookie", "hub_device=$key"); if (body != null) setBody(body) }
        try {
            val paired = http.post("$base/api/pair") { header("X-Hub", "1"); setBody("""{"code":"${hub.pairing.newCode()}","name":"Mac","kind":"mac"}""") }
            val mac = Json.parseToJsonElement(paired.bodyAsText()).jsonObject.s("token")!!
            val screen = hub.pairing.trust("Wall").second
            assertEquals(HttpStatusCode.Forbidden, ask(HttpMethod.Get, "/api/docs", mac).status)
            assertEquals(HttpStatusCode.Forbidden, ask(HttpMethod.Post, "/api/mac/notes", screen, """{"items":[]}""").status)
            assertEquals(HttpStatusCode.OK, ask(HttpMethod.Post, "/api/mac/reminders", mac, """{"list":"Home","items":[{"ext":"x1","t":"Milk","due":null,"done":false}]}""").status)
            assertEquals("Milk", todos().single().s("t"))
            assertEquals(HttpStatusCode.BadRequest, ask(HttpMethod.Post, "/api/mac/reminders", mac, """{"list":"Home"}""").status)
            ask(HttpMethod.Post, "/api/mac/notes", mac, """{"folder":"f","items":[{"id":"n/1","t":"Wifi","b":"<div>hi</div>","at":5}]}""")
            // The first Mac app names no folder. Its notes are shown, and none go to it.
            assertEquals("""{"changes":[]}""", ask(HttpMethod.Post, "/api/mac/notes", mac, """{"items":[{"id":"n/1","t":"Wifi","b":"<div>hi</div>","at":5}]}""").bodyAsText())
            assertEquals("1", (store.all()["notes"]!!.value as JsonArray).single().jsonObject.s("ro"))
            val album = """{"items":[{"id":"A/L0/001","w":4,"h":3,"at":9}]}"""
            assertTrue("A/L0/001" in ask(HttpMethod.Post, "/api/mac/photos", mac, album).bodyAsText())
            assertEquals(HttpStatusCode.BadRequest, ask(HttpMethod.Put, "/api/mac/photo?id=A%2FL0%2F001", mac, "<html>".toByteArray()).status)
            val jpg = byteArrayOf(-1, -40, -1, 1, 2)
            assertEquals(HttpStatusCode.OK, ask(HttpMethod.Put, "/api/mac/photo?id=A%2FL0%2F001", mac, jpg).status)
            assertEquals("""{"missing":[]}""", ask(HttpMethod.Post, "/api/mac/photos", mac, album).bodyAsText())
            val id = (store.all()["photos"]!!.value as JsonArray).single().jsonObject.s("id")
            assertContentEquals(jpg, ask(HttpMethod.Get, "/api/photos/$id", screen).readRawBytes())
            assertEquals(HttpStatusCode.NotFound, ask(HttpMethod.Get, "/api/photos/..%2Fdevices", screen).status)
            // Removing the Mac takes everything it brought.
            ask(HttpMethod.Delete, "/api/devices/${store.devices().single { it.kind == "mac" }.id}", screen)
            assertEquals(HttpStatusCode.Unauthorized, ask(HttpMethod.Get, "/api/mac/status", mac).status)
            assertTrue(listOf("todos", "notes", "photos").all { (store.all()[it]!!.value as JsonArray).isEmpty() })
            assertTrue(File(dir, "photos").listFiles()!!.isEmpty())
        } finally { server.stop(0, 0); http.close() }
    }
}

class CleanTest {
    @Test fun `ids, colors and notes from a screen cannot carry code`() {
        val x = "\"'><img src=x onerror=a>"
        fun s(v: JsonElement) = v.toString()
        fun JsonObjectBuilder.ok() { put("day", "2026-12-29"); put("s", 600); put("e", 660) }
        val events = Json.parseToJsonElement(buildJsonArray { addJsonObject { put("id", x); put("t", "a"); ok() }; addJsonObject { put("id", "Nana's ok"); put("t", x); put("c", x); ok() }; addJsonObject { put("id", "b"); put("c", "#1f4fd8"); ok() }; addJsonObject { put("id", "x"); put("day", "soon"); put("s", 1); put("e", 2) } }.toString())
        val out = Clean.doc("events", events) as JsonArray
        assertEquals(listOf("Nana's ok", "b"), out.map { it.jsonObject["id"]!!.jsonPrimitive.content }); assertEquals("\"#6b7280\"", s(out[0].jsonObject["c"]!!)); assertEquals(x, out[0].jsonObject["t"]!!.jsonPrimitive.content); assertEquals("\"#1f4fd8\"", s(out[1].jsonObject["c"]!!))
        assertFalse("<img" in s(Clean.doc("notes", buildJsonArray { addJsonObject { put("id", "n"); put("b", "<b>hi</b>$x") } })))
        val fine = Json.parseToJsonElement("""{"a":[1,null,true,"x < y"],"c":{"k":2}}"""); assertEquals(fine, Clean.doc("recipes", fine))
    }

    @Test fun `only broken places and dates are dropped`() {
        val places = Json.parseToJsonElement("""[{"name":"A","latitude":39.7,"longitude":-105},{"n":"B","la":1,"lo":2,"tz":"x"},{"name":"C","latitude":"no","longitude":2},{"name":"D","latitude":95,"longitude":2}]""")
        assertEquals(listOf(places.jsonArray[0], places.jsonArray[1]), Clean.doc("places", places).jsonArray.toList())
        assertEquals("""[{"id":"a","due":null},{"id":"b","due":null},{"id":"c","due":"2026-12-30"}]""", Clean.doc("todos", Json.parseToJsonElement("""[{"id":"a","due":"2026-99-01"},{"id":"b","due":null},{"id":"c","due":"2026-12-30"}]""")).toString())
    }

    @Test fun `hostile text is cleaned quickly`() {
        val t = System.nanoTime()
        for (part in listOf("<script", "<!--", "<b \"", "<b '", "<a ", "<style>", "<", "<p title=\"x")) { Notes.clean(part.repeat(150_000), 1_000_000) }
        val recipes = Recipes({ _, _ -> Recipes.Page("text/html", "<script application/ld+json".repeat(200_000).toByteArray()) })
        kotlinx.coroutines.runBlocking { assertNull(recipes.read("https://example.com/")) }
        assertTrue(System.nanoTime() - t < 5_000_000_000)
    }
}
