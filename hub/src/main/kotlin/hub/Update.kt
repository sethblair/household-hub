package hub

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.InputStream

/** What a release says about itself, in `latest.json` beside the app file. */
@Serializable
data class Release(val code: Long, val name: String, val file: String, val sha256: String, val size: Long, val notes: String = "") {
    init {
        require(code in 1..Int.MAX_VALUE && NAME.matches(name) && FILE.matches(file) && SHA.matches(sha256) && size in 1..UpdatePort.MAX_BYTES && notes.length <= 2000) { "bad release" }
    }

    companion object {
        private val NAME = Regex("[0-9]+(\\.[0-9]+){1,3}")
        private val FILE = Regex("v[0-9.]{1,20}/[A-Za-z0-9._-]{1,60}\\.apk")
        private val SHA = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }
        fun read(text: String): Release = json.decodeFromString(serializer(), text)
    }
}

/** How the app on this device updates itself. Only the tablet has one. */
interface UpdatePort {
    fun status(): JsonObject
    fun check()
    fun install()
    fun overnight(on: Boolean)
    /** Takes a build sent from a paired browser and installs it. Throws [IllegalArgumentException] with words for the person. */
    fun receive(file: InputStream)

    companion object { const val MAX_BYTES = 100L * 1024 * 1024 }
}

/** For paired screens only. Whoever sends a build, it has to carry the app's own signature. */
fun Route.updates(port: UpdatePort?) {
    suspend fun ApplicationCall.answer(f: suspend (UpdatePort) -> Unit) {
        val (status, body) = if (port == null) HttpStatusCode.OK to buildJsonObject { put("supported", false) } else try {
            withContext(Dispatchers.IO) { f(port); HttpStatusCode.OK to JsonObject(port.status() + ("supported" to JsonPrimitive(true))) }
        } catch (e: IllegalArgumentException) { HttpStatusCode.BadRequest to buildJsonObject { put("error", e.message) } }
        respondText(body.toString(), ContentType.Application.Json, status)
    }
    route("/api/update") {
        get { call.answer { } }
        post("/check") { call.answer { it.check() } }
        post("/install") { call.answer { it.install() } }
        put("/overnight/{on}") { call.answer { it.overnight(call.parameters["on"] == "1") } }
        put("/file") {
            val size = call.request.contentLength()
            call.answer { p ->
                require(size != null && size in 1..UpdatePort.MAX_BYTES) { "Choose the app file, which ends in .apk." }
                call.receiveChannel().toInputStream().use(p::receive)
            }
        }
    }
}
