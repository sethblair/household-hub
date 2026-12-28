package hub

import kotlinx.serialization.json.*
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class NotesTest {
    private val dir: File = createTempDirectory("notes").toFile()
    private var clock = 1_000_000_000L
    private val store = Store(dir)
    private val sync = NotesSync(store, { clock }).apply { choose("Home") }
    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun notes() = (store.all()["notes"]?.value as? JsonArray).orEmpty().map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun save(v: List<JsonObject>) { assertIs<PutResult.Saved>(store.put("notes", store.all()["notes"]?.rev ?: 0, JsonArray(v))) }
    private fun write(id: String, t: String, b: String) = save(notes().filter { it.s("id") != id } + buildJsonObject { put("id", id); put("t", t); put("b", b); put("at", clock) })
    private fun edit(t: String, b: String) = save(notes().map { if (it.s("t") == t) JsonObject(it + mapOf("b" to JsonPrimitive(b), "at" to JsonPrimitive(clock))) else it })
    private fun rest() { clock += NotesSync.PAUSE_MS }
    private fun mac(n: String, t: String, b: String, plain: Boolean = true, app: String? = null, at: Long = 5) = MacNote(n, t, b, at, plain, app)
    private val wifi = mac("x1", "Wifi", "<div>guest</div>")

    @Test fun `Apple's notes appear, change and leave`() {
        assertTrue(sync.push(listOf(wifi, mac("x2", "List", "<ul><li>a</li></ul>", plain = false))).isEmpty())
        assertEquals(listOf(null, "1"), notes().map { it.s("ro") })
        assertTrue(sync.push(listOf(wifi.copy(html = "<div>new</div>"))).isEmpty())
        assertEquals(listOf("<div>new</div>"), notes().map { it.s("b") })
        assertFalse(sync.waiting())
        val before = store.all()["notes"]!!.rev
        sync.push(listOf(wifi.copy(html = "<div>new</div>")))
        assertEquals(before, store.all()["notes"]!!.rev)
    }

    @Test fun `a note written here is made once, even if it changes meanwhile`() {
        write("a", "Plan", "<div>one</div>")
        assertFalse(sync.waiting()); assertTrue(sync.push(emptyList()).isEmpty())
        rest(); assertTrue(sync.waiting())
        repeat(2) { sync.push(emptyList()).single().let { assertEquals(listOf("create", "a", "Plan"), listOf(it.op, it.appId, it.title)) } }
        // The first version was made, but the answer about it came late.
        edit("Plan", "<div>two</div>"); rest(); sync.push(emptyList())
        val made = mac("x1", "Plan", "<div>one<br></div>", app = "a")
        val c = sync.push(listOf(made)).single()
        assertEquals(listOf("update", "x1", "<div>two</div>"), listOf(c.op, c.ext, c.html))
        assertTrue(sync.push(listOf(mac("x1", "Plan", "<div>two</div>\n"))).isEmpty())
        assertEquals("a", notes().single().s("id")); assertFalse(sync.waiting())
    }

    @Test fun `a lost mark does not make a second note`() {
        write("a", "Plan", "<div>5 &lt; 6 &amp; more</div>"); rest(); sync.push(emptyList())
        assertTrue(sync.push(listOf(mac("x1", "Plan", "<div>5 &lt; 6 &amp;&nbsp;more</div>"))).isEmpty())
        assertEquals(1, notes().size)
    }

    @Test fun `an edit is offered until Apple shows it, and a later one there wins`() {
        sync.push(listOf(wifi)); edit("Wifi", "<div>mine</div>")
        assertTrue(sync.push(listOf(wifi)).isEmpty())
        rest(); assertTrue(sync.waiting())
        repeat(2) { sync.push(listOf(wifi)).single().let { assertEquals("update" to 5L, it.op to it.at) } }
        assertTrue(sync.push(listOf(wifi.copy(html = "<div>mine</div>\n"))).isEmpty())
        sync.push(listOf(wifi)); assertEquals("<div>guest</div>", notes().single().s("b"))
    }

    @Test fun `put back while the change was on its way`() {
        sync.push(listOf(wifi)); edit("Wifi", "<div>mine</div>"); rest(); sync.push(listOf(wifi))
        edit("Wifi", "<div>guest</div>"); rest()
        assertEquals("<div>guest</div>", sync.push(listOf(wifi.copy(html = "<div>mine</div>"))).single().html)
    }

    @Test fun `changed on both sides keeps both`() {
        sync.push(listOf(wifi)); edit("Wifi", "<div>mine</div>")
        val theirs = wifi.copy(html = "<div>theirs</div>", at = 9)
        assertTrue(sync.push(listOf(theirs)).isEmpty()); assertEquals(1, notes().size) // still typing
        rest(); assertTrue(sync.push(listOf(theirs)).isEmpty())
        assertEquals(listOf("Wifi" to "<div>theirs</div>", "Wifi (from the tablet)" to "<div>mine</div>"), notes().map { it.s("t")!! to it.s("b")!! })
        assertEquals("create", sync.push(listOf(theirs)).single().op)
    }

    @Test fun `a note that scripting would harm is never written`() {
        val list = mac("x2", "List", "<ul><li>a</li></ul>", plain = false)
        sync.push(listOf(list)); edit("List", "<div>gone</div>"); rest()
        assertTrue(sync.push(listOf(list)).isEmpty())
        assertEquals(listOf("List", "List (from the tablet)"), notes().map { it.s("t") })
        assertTrue(sync.push(listOf(mac("x3", "t".repeat(300), "<div>a</div>"))).none { it.op == "update" })
    }

    @Test fun `removing a note here never removes Apple's`() {
        sync.push(listOf(wifi)); save(emptyList()); rest()
        assertTrue(sync.push(listOf(wifi)).isEmpty()); assertEquals("Wifi", notes().single().s("t"))
    }

    @Test fun `an unsent change outlives the folder`() {
        sync.push(listOf(wifi, mac("x2", "Old", "<div>x</div>"))); edit("Wifi", "<div>mine</div>"); rest()
        NotesSync(store, { clock }).choose("Other")
        assertEquals(listOf("Wifi" to null), notes().map { it.s("t") to it.s("mac") })
    }

    @Test fun `a backup put back follows Apple again`() {
        sync.push(listOf(wifi)); val old = notes(); sync.push(listOf(wifi.copy(html = "<div>new</div>")))
        save(old + buildJsonObject { put("id", "mgone"); put("t", "Gone"); put("b", "x"); put("mac", 1); put("at", 1) }); sync.startOver()
        assertTrue(sync.waiting()); assertTrue(sync.push(listOf(wifi.copy(html = "<div>new</div>"))).isEmpty())
        assertEquals(listOf("<div>new</div>"), notes().map { it.s("b") }); assertFalse(sync.waiting())
    }

    @Test fun `the sample notes and empty ones stay here`() {
        write("s", "Books to borrow", "<ul><li>Something about bridges</li><li>The next one in the lighthouse series</li><li>A bird guide with good drawings</li></ul>"); write("e", "", "<div><br></div>"); rest()
        assertFalse(sync.waiting()); assertTrue(sync.push(emptyList()).isEmpty()); assertEquals(2, notes().size)
    }

    @Test fun `the Mac cannot claim a note it was not offered`() {
        write("a", "Mine", "<div>secret plan</div>")
        sync.push(listOf(mac("x1", "Theirs", "<div>b</div>", app = "a")))
        assertEquals(listOf("Mine", "Theirs"), notes().map { it.s("t") })
    }
}
