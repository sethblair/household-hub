package hub

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.InputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class UpdateTest {
    private val good = """{"code":15,"name":"0.15","file":"v0.15/household-0.15.apk","sha256":"${"a".repeat(64)}","size":10,"notes":"New","later":1}"""

    @Test fun `a release can only point at an app file inside the releases`() {
        assertEquals("v0.15/household-0.15.apk", Release.read(good).file)
        for ((a, b) in listOf("v0.15/household" to "../../evil/household", "v0.15/household" to "https://evil.example/household", ".apk\"" to ".exe\"", "\"size\":10" to "\"size\":999999999", "\"0.15\"" to "\"<b>\"", "\"code\":15" to "\"code\":0", "aaaa\"" to "zz\""))
            assertFails(b) { Release.read(good.replace(a, b)) }
    }

    @Test fun `only paired screens can see or send a version`() = runBlocking {
        val dir = createTempDirectory("up").toFile()
        val got = mutableListOf<String>()
        val port = object : UpdatePort {
            override fun status() = buildJsonObject { put("version", "0.14") }
            override fun check() { got += "check" }
            override fun install() { got += "install" }
            override fun overnight(on: Boolean) { got += "overnight $on" }
            override fun receive(file: InputStream) { val n = file.readBytes().size; require(n > 5) { "That file is not this app." }; got += "file $n" }
        }
        val hub = Hub(Store(dir), { null }, update = port)
        val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") { hub.install(this) }.start()
        val base = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}/api/update"
        val http = HttpClient(io.ktor.client.engine.cio.CIO)
        suspend fun ask(m: HttpMethod, path: String, key: String?, body: ByteArray? = null) = http.request(base + path) { method = m; header("X-Hub", "1"); if (key != null) header("Cookie", "hub_device=$key"); if (body != null) setBody(body) }
        try {
            val screen = hub.pairing.trust("Wall").second; val mac = hub.pairing.trust("Mac", "mac").second
            assertEquals(HttpStatusCode.Unauthorized, ask(HttpMethod.Put, "/file", null, ByteArray(9)).status)
            assertEquals(HttpStatusCode.Forbidden, ask(HttpMethod.Put, "/file", mac, ByteArray(9)).status)
            assertEquals(HttpStatusCode.Forbidden, http.post("$base/install") { header("Cookie", "hub_device=$screen") }.status)
            assertEquals(emptyList(), got)
            assertTrue("0.14" in ask(HttpMethod.Get, "", screen).bodyAsText())
            ask(HttpMethod.Post, "/check", screen); ask(HttpMethod.Post, "/install", screen); ask(HttpMethod.Put, "/overnight/1", screen)
            assertEquals(HttpStatusCode.OK, ask(HttpMethod.Put, "/file", screen, ByteArray(70_000)).status)
            val bad = ask(HttpMethod.Put, "/file", screen, ByteArray(3)); assertEquals(HttpStatusCode.BadRequest, bad.status); assertTrue("not this app" in bad.bodyAsText())
            assertEquals(listOf("check", "install", "overnight true", "file 70000"), got)
        } finally { server.stop(0, 0); http.close(); dir.deleteRecursively() }
    }
}
