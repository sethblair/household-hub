package hub

import io.ktor.client.HttpClient
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** The hub on a home server, behind Tailscale Serve. */
class ServedTest {
    private val dir: File = createTempDirectory("hub").toFile()
    @AfterTest fun clean() { dir.deleteRecursively() }

    /** Requests as Serve passes them on, unless a test says otherwise. */
    private fun served(block: suspend (HttpClient, Hub) -> Unit) = runBlocking {
        val web = File(dir, "web").apply { mkdirs() }
        File(web, "index.html").writeText("<head><link rel=\"stylesheet\" href=\"a.css\"></head><script src=\"data.js\"></script><script>boot()</script>")
        val store = Store(File(dir, "data"))
        val h = Hub(store, folder(web), port = CalDav(store, FileVault(File(dir, "key"))), served = true)
        val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") { h.install(this) }.start()
        val port = server.engine.resolvedConnectors().first().port
        val client = HttpClient(io.ktor.client.engine.cio.CIO) { followRedirects = false; install(DefaultRequest) { url("http://127.0.0.1:$port/") } }
        try { client.use { block(it, h) } } finally { server.stop(0, 0) }
    }
    private fun HttpRequestBuilder.serve(user: String? = "someone@example.com", host: String = "hub.tail1234.ts.net") {
        header("Host", host); user?.let { header("Tailscale-User-Login", it) }; header("X-Hub", "1")
    }

    @Test fun `only what Tailscale Serve passes on gets in`() = served { c, _ ->
        assertEquals(HttpStatusCode.OK, c.get("/pair") { serve() }.status)
        assertEquals(HttpStatusCode.Forbidden, c.get("/pair") { serve(user = null) }.status, "no Tailscale user")
        assertEquals(HttpStatusCode.Forbidden, c.get("/pair") { serve(); header("Tailscale-Funnel-Request", "?1") }.status, "from the public internet")
        listOf("localhost", "hub", "evil.example", "hub.ts.net.evil.example").forEach { assertEquals(HttpStatusCode.Forbidden, c.get("/pair") { serve(host = it) }.status, it) }
        assertEquals(HttpStatusCode.Unauthorized, c.get("/api/docs") { serve() }.status)
        assertEquals("/pair", c.get("/") { serve() }.headers["Location"])
    }

    @Test fun `a key is for https only, and nobody counts as the hub's own device`() = served { c, h ->
        val r = c.post("/api/pair") { serve(); setBody("""{"code":"${h.pairing.newCode()}","name":"Phone"}""") }
        val set = r.headers["Set-Cookie"]!!
        assertTrue("Secure" in set && "HttpOnly" in set && "SameSite=Strict" in set, set)
        assertNotNull(r.headers["Strict-Transport-Security"])
        val key = set.substringBefore(';')
        assertEquals("false", (Json.parseToJsonElement(c.get("/api/calendar") { serve(); header("Cookie", key) }.bodyAsText()) as JsonObject)["local_device"].toString())
        assertEquals(HttpStatusCode.Forbidden, c.post("/api/calendar/account") { serve(); header("Cookie", key); setBody("""{"name":"a@example.com","password":"abcd-efgh-ijkl-mnop"}""") }.status)
        assertTrue("https://hub.tail1234.ts.net" in c.post("/api/pair/code") { serve(); header("Cookie", key); setBody("{}") }.bodyAsText())
        assertTrue("app.webmanifest" in c.get("/") { serve(); header("Cookie", key) }.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.get("/icon-192.png") { serve() }.status)
        assertEquals("/pair", c.get("/sw.js") { serve() }.headers["Location"])
    }

    @Test fun `a code left by the command works once, for ten minutes, for five guesses`() {
        var t = 0L
        val data = File(dir, "d"); val running = Pairing(Store(data)) { t }
        fun left() = Pairing(Store(data)) { t }.leaveCode()
        val c = left(); assertFalse(c in File(data, "invite.local.json").readText())
        assertNotNull(running.redeem(c, "Phone")); assertNull(running.redeem(c, "Again"))
        val old = left(); t += Pairing.LIFETIME_MS + 1; assertNull(running.redeem(old, "Late"))
        val guessed = left(); repeat(5) { assertNull(running.redeem("1", "Guess")) }; assertNull(running.redeem(guessed, "Guess"))
        left(); repeat(4) { assertNull(running.redeem("1", "Guess")) }
        val next = left(); repeat(4) { assertNull(running.redeem("1", "Guess")) }; assertNotNull(running.redeem(next, "Phone"))
    }

    @Test fun `secrets open only with the key file, which others cannot read`() {
        val f = File(dir, "keys/vault"); val v = FileVault(f); val locked = v.lock("abcd".toByteArray())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertEquals("abcd", String(FileVault(f).unlock(locked))); assertFalse(locked.contentEquals(v.lock("abcd".toByteArray())))
        assertFails { FileVault(File(dir, "keys/other")).unlock(locked) }
        assertFails { v.unlock(locked.also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-r--r--")); assertFailsWith<IllegalArgumentException> { FileVault(f) }
    }
}
