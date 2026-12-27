package hub

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.*
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.*

/** What one device should do. [name] is only for telling a person about a device that is no longer there. */
@Serializable
data class Step(val dev: String, val name: String = "", val on: Boolean = true, val b: Int? = null, val k: Int? = null, val c: String? = null)

/**
 * [at] is "tap", "time", "sunrise" or "sunset". [time] is HH:MM, [shift] is minutes from the sun's own time,
 * and [days] are 1 for Monday to 7 for Sunday. [changed] and [ran] keep a time that has passed from running late or twice.
 */
@Serializable
data class Routine(
    val id: String, val name: String, val enabled: Boolean = true, val at: String = "tap", val time: String = "", val shift: Int = 0, val days: List<Int> = emptyList(),
    val steps: List<Step> = emptyList(), val changed: Long = 0, val ran: Long = 0, val lastAt: Long = 0, val done: Int = 0, val missed: List<String> = emptyList(),
)

/** Several device changes that run together, at a time or when someone asks. Kept on this device, like the devices themselves. */
class Routines(private val store: Store, private val house: House, private val now: () -> Long = System::currentTimeMillis, private val zone: () -> ZoneId = ZoneId::systemDefault, private val retryMs: Long = 5000) {
    private var list: List<Routine> = store.local(FILE)?.get("routines")?.let { format.decodeFromJsonElement<List<Routine>>(it) } ?: emptyList()
    private val running = ConcurrentHashMap.newKeySet<String>()
    private var clock: Thread? = null

    @Synchronized private fun all() = list
    @Synchronized private fun change(f: (List<Routine>) -> List<Routine>) {
        val next = f(list)
        store.saveLocal(FILE, buildJsonObject { put("routines", format.encodeToJsonElement(next)) })
        list = next
    }
    private fun get(id: String) = all().firstOrNull { it.id == id } ?: throw House.Problem("That routine is no longer there.")

    /** Home, as chosen on the weather screen. */
    private fun home(): Pair<Double, Double>? = (store.all()["place"]?.value as? JsonObject)?.let { p ->
        fun n(k: String) = (p[k] as? JsonPrimitive)?.doubleOrNull
        val la = n("la"); val lo = n("lo")
        if (la == null || lo == null) null else la to lo
    }

    fun status(): JsonObject {
        val place = home(); val t = now(); val today = Instant.ofEpochMilli(t).atZone(zone()).toLocalDate()
        return buildJsonObject {
            put("zone", zone().id)
            put("place", place != null)
            if (place != null) for (rise in listOf(true, false)) Sun.at(today, place.first, place.second, rise)?.let { put(if (rise) "sunrise" else "sunset", it) }
            put("routines", buildJsonArray { all().forEach { r -> add(JsonObject(format.encodeToJsonElement(r).jsonObject - setOf("changed", "ran") + mapOf("busy" to JsonPrimitive(r.id in running), "next" to JsonPrimitive(if (r.enabled) next(r, t) else null)))) } })
        }
    }

    private fun due(r: Routine, d: LocalDate): Long? {
        if (d.dayOfWeek.value !in r.days) return null
        return when (r.at) {
            "time" -> d.atTime(LocalTime.parse(r.time)).atZone(zone()).toInstant().toEpochMilli()
            "sunrise", "sunset" -> home()?.let { (la, lo) -> Sun.at(d, la, lo, r.at == "sunrise") }?.plus(r.shift * 60_000L)
            else -> null
        }
    }

    private fun next(r: Routine, t: Long): Long? {
        val d = Instant.ofEpochMilli(t).atZone(zone()).toLocalDate()
        return (-1L..8L).firstNotNullOfOrNull { due(r, d.plusDays(it))?.takeIf { at -> at > t } }
    }

    /** Runs whatever came due. A time missed by more than ten minutes, such as during a power cut, is left out. */
    internal fun tick(): List<String> {
        val t = now(); val d = Instant.ofEpochMilli(t).atZone(zone()).toLocalDate()
        val ready = all().filter { it.enabled }.mapNotNull { r ->
            (-1L..1L).mapNotNull { due(r, d.plusDays(it)) }.filter { it <= t && it > maxOf(t - LATE, r.changed, r.ran) }.maxOrNull()?.let { r.id to it }
        }.toMap()
        // Noted before running, so a crash halfway cannot start it over and over.
        if (ready.isNotEmpty()) change { l -> l.map { r -> ready[r.id]?.let { r.copy(ran = it) } ?: r } }
        return ready.keys.toList()
    }

    @Synchronized fun start() {
        if (clock != null) return
        clock = Thread {
            while (true) {
                runCatching { tick().forEach { id -> Thread { runCatching { run(id) } }.apply { isDaemon = true; name = "routine" }.start() } }
                Thread.sleep(TICK)
            }
        }.apply { isDaemon = true; name = "routines"; start() }
    }

    /** Devices that fail get one more try. One that stays silent does not hold back the others. */
    fun run(id: String): JsonObject {
        val r = get(id)
        if (!running.add(id)) throw House.Problem("${r.name} is already running.")
        try {
            var failed = go(r.steps)
            if (failed.any { it.second != null }) {
                Thread.sleep(retryMs)
                failed = failed.filter { it.second == null } + go(failed.filter { it.second != null }.map { it.first })
            }
            val missed = failed.map { (s, why) -> why ?: "${s.name.ifEmpty { "A device" }} is no longer connected." }.distinct()
            change { l -> l.map { if (it.id == id) it.copy(lastAt = now(), done = r.steps.size - failed.size, missed = missed) else it } }
            return buildJsonObject { put("done", r.steps.size - failed.size); put("missed", JsonArray(missed.map(::JsonPrimitive))) }
        } finally { running.remove(id) }
    }

    /** Returns what did not work and why. No reason means the device is gone, so trying again is pointless. */
    private fun go(steps: List<Step>): List<Pair<Step, String?>> {
        val here = house.names().keys
        val pool = Executors.newFixedThreadPool(4)
        try {
            return steps.map { s -> pool.submit(Callable {
                if (s.dev !in here) return@Callable s to null
                try { house.set(s.dev, if (s.on) Wish(true, s.b, s.k, s.c) else Wish(false, null, null, null)); null }
                catch (e: House.Problem) { s to e.message }
                catch (e: Exception) { s to "${s.name} did not respond." }
            }) }.mapNotNull { it.get() }
        } finally { pool.shutdown() }
    }

    /** Checks everything, because this will act on the home while nobody is looking. */
    fun save(id: String?, b: JsonObject): String {
        fun bad(why: String): Nothing = throw House.Problem(why)
        fun JsonObject.p(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it != JsonNull }
        val old = id?.let(::get)
        val name = b.p("name")?.content.orEmpty().filterNot { it.isISOControl() }.trim().take(40).ifEmpty { bad("Give the routine a name.") }
        val at = b.p("at")?.content.orEmpty().takeIf { it in setOf("tap", "time", "sunrise", "sunset") } ?: bad("Choose when it runs.")
        val sun = at == "sunrise" || at == "sunset"
        val time = if (at == "time") b.p("time")?.content?.takeIf(TIME::matches) ?: bad("Choose a time.") else ""
        val days = if (at == "tap") emptyList() else (b["days"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.filter { it in 1..7 }.distinct().sorted().ifEmpty { bad("Choose at least one day.") }
        if (sun && home() == null) bad("Choose your town on the weather screen first, so the sun's times are right.")
        val names = house.names(); val before = old?.steps.orEmpty().associate { it.dev to it.name }
        val steps = (b["steps"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { s ->
            val dev = s.p("dev")?.content.orEmpty(); val called = names[dev] ?: before[dev] ?: return@mapNotNull null
            if (s.p("on")?.booleanOrNull == false) return@mapNotNull Step(dev, called, false)
            val color = s.p("c")?.content?.takeIf { it.isNotEmpty() }
            if (color != null && !COLOR.matches(color)) bad("That is not a color.")
            Step(dev, called, true, s.p("b")?.intOrNull?.coerceIn(1, 100), s.p("k")?.intOrNull?.coerceIn(1000, 10000).takeIf { color == null }, color)
        }.distinctBy { it.dev }
        if (steps.isEmpty()) bad("Choose at least one device.")
        val next = Routine(old?.id ?: randomToken(6), name, b.p("enabled")?.booleanOrNull ?: old?.enabled ?: true, at, time, if (sun) (b.p("shift")?.intOrNull ?: 0).coerceIn(-180, 180) else 0, days, steps, now())
        change { l ->
            if (old == null) { if (l.size >= MOST) bad("That is the most routines this app can hold."); l + next }
            else l.map { if (it.id == id) next.copy(ran = it.ran, lastAt = it.lastAt, done = it.done, missed = it.missed) else it }
        }
        return next.id
    }

    /** Turned back on, a routine waits for its next time instead of catching up. */
    fun enable(id: String, on: Boolean) { get(id); change { l -> l.map { if (it.id == id) it.copy(enabled = on, changed = now()) else it } } }

    fun delete(id: String) { get(id); change { l -> l.filter { it.id != id } } }

    companion object {
        private val format = Json { encodeDefaults = true; explicitNulls = false; ignoreUnknownKeys = true }
        private const val FILE = "routines"
        private const val MOST = 60
        private const val TICK = 5000L
        private const val LATE = 10 * 60_000L
        private val TIME = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        private val COLOR = Regex("#[0-9a-fA-F]{6}")
    }
}

/** When the sun's upper edge crosses the horizon, from NOAA's published formulas. Good to about a minute away from the poles. */
object Sun {
    /** Time in ms, or null on a day when the sun does not rise or set. */
    fun at(day: LocalDate, lat: Double, lon: Double, rise: Boolean): Long? {
        val start = day.toEpochDay() * 86_400_000L
        var minutes = 720 - 4 * lon
        // The second and third rounds use the sun's place at the time found so far.
        repeat(3) {
            val t = (start / 86_400_000.0 + minutes / 1440 - 10957.5) / 36525
            val meanLon = Math.toRadians((280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0))
            val m = Math.toRadians(357.52911 + t * (35999.05029 - 0.0001537 * t))
            val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
            val center = sin(m) * (1.914602 - t * 0.004817) + sin(2 * m) * 0.019993 + sin(3 * m) * 0.000289
            val node = Math.toRadians(125.04 - 1934.136 * t)
            val seen = meanLon + Math.toRadians(center - 0.00569 - 0.00478 * sin(node))
            val tilt = Math.toRadians(23.4392911 - 0.0130042 * t + 0.00256 * cos(node))
            val decl = asin(sin(tilt) * sin(seen))
            val y = tan(tilt / 2).pow(2)
            val equation = 4 * Math.toDegrees(y * sin(2 * meanLon) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * meanLon) - 0.5 * y * y * sin(4 * meanLon) - 1.25 * e * e * sin(2 * m))
            val la = Math.toRadians(lat)
            val h = cos(Math.toRadians(90.833)) / (cos(la) * cos(decl)) - tan(la) * tan(decl)
            if (h.isNaN() || abs(h) > 1) return null
            val half = 4 * Math.toDegrees(acos(h))
            minutes = 720 - 4 * lon - equation + if (rise) -half else half
        }
        return start + (minutes * 60_000).roundToLong()
    }
}

/** For paired screens only, like the rest of the hub. */
fun Route.routines(routines: Routines?) {
    suspend fun ApplicationCall.answer(f: (Routines) -> JsonObject) {
        val (status, body) = if (routines == null) HttpStatusCode.NotFound to buildJsonObject { put("error", "no devices here") }
        else try { HttpStatusCode.OK to withContext(Dispatchers.IO) { f(routines) } }
        catch (e: House.Problem) { HttpStatusCode.Conflict to buildJsonObject { put("error", e.message) } }
        respondText(body.toString(), ContentType.Application.Json, status)
    }
    suspend fun ApplicationCall.body(): JsonObject {
        if ((request.contentLength() ?: Long.MAX_VALUE) > 64_000) throw BadRequestException("too long")
        return runCatching { Json.parseToJsonElement(receiveText()) as JsonObject }.getOrElse { throw BadRequestException("not a JSON object") }
    }
    fun ApplicationCall.id() = parameters["id"]!!
    val ok = buildJsonObject { put("ok", true) }

    route("/api/routines") {
        get { call.answer { it.status() } }
        post { val b = call.body(); call.answer { r -> buildJsonObject { put("id", r.save(null, b)) } } }
        put("/{id}") { val b = call.body(); call.answer { r -> buildJsonObject { put("id", r.save(call.id(), b)) } } }
        delete("/{id}") { call.answer { it.delete(call.id()); ok } }
        put("/{id}/on/{on}") { call.answer { it.enable(call.id(), call.parameters["on"] == "1"); ok } }
        post("/{id}/run") { call.answer { it.run(call.id()) } }
    }
}
