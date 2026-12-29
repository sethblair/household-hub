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
import java.io.IOException
import java.net.InetAddress
import java.util.Base64

/** One light or plug. [at] is where it is reached: a home address for Wiz, a model and device id for Govee. Screens never see it. */
@Serializable
data class Gadget(
    val id: String, val src: String, val at: String, val name: String, val room: String, val kind: String, val can: List<String>,
    val warmest: Int = 2700, val coolest: Int = 6500, val dimmest: Int = 1, val fav: Boolean = false, val sure: Boolean = true, val tuya: TuyaPoints? = null,
) {
    /** Some lights have colors but no white setting. White is mixed from the colors on those. */
    val mixes get() = "c" in can && "k" !in can
    val does get() = if (mixes) can + "k" else can
}

object Tint {
    val WHITES = listOf(2200, 2700, 4000, 6500)
    private val MIX = listOf(listOf(255, 146, 39), listOf(255, 167, 87), listOf(255, 206, 166), listOf(255, 254, 250))
    fun white(kelvin: Int): String {
        val k = kelvin.coerceIn(WHITES.first(), WHITES.last()); val i = WHITES.indexOfLast { it <= k }.coerceAtMost(WHITES.size - 2)
        val t = (k - WHITES[i]).toDouble() / (WHITES[i + 1] - WHITES[i])
        return MIX[i].zip(MIX[i + 1]).joinToString("", "#") { (a, b) -> "%02x".format(Math.round(a + (b - a) * t)) }
    }
    /** The colors that House offered before 0.38. Saved routines still ask for them, and they look washed out on a real light. */
    val PALE = mapOf("#ff3b30" to "#ff0000", "#ff8a3d" to "#ff5a00", "#ffcf33" to "#ffb400", "#4fc36b" to "#00ff00", "#2ec4c6" to "#00ffc8", "#2f6bff" to "#0000ff", "#7a3cff" to "#7d00ff", "#ff5fa2" to "#ff0078")
}

/** What a person asked for. Null means leave it as it is. */
data class Wish(val on: Boolean?, val b: Int?, val k: Int?, val c: String?)

/** The home's lights and plugs. Addresses, names and keys stay on this device and out of backups. */
class House(private val store: Store, private val vault: Vault?, private val wiz: Wiz = Wiz(), private val govee: Govee = Govee(), private val cloud: TuyaCloud = TuyaCloud(), private val tuya: TuyaLan = TuyaLan(), private val nearby: (InetAddress) -> Boolean = Wiz::nearby, private val now: () -> Long = System::currentTimeMillis) {
    class Problem(message: String, val code: String = "") : Exception(message)
    private data class Live(val on: Boolean = false, val b: Int? = null, val k: Int? = null, val c: String? = null, val seen: Boolean = false, val misses: Int = 0, val setAt: Long = 0, val readAt: Long = 0)

    private var gadgets: List<Gadget> = store.local(FILE)?.get("devices")?.let { Json.decodeFromJsonElement<List<Gadget>>(it) } ?: emptyList()
    private val live = HashMap<String, Live>()
    private val notes = HashMap<String, String>()
    private val reading = Any()
    private var wizAt = 0L
    private var lookedAt = 0L
    private var lookWait = LOOK_AGAIN
    private var clock: Thread? = null
    /** Devices take one connection at a time, so two searches would get in each other's way. */
    private val tuyaSearch = Any()
    private val tuyaBusy = java.util.concurrent.atomic.AtomicBoolean()
    private val tuyaLines = java.util.concurrent.ConcurrentHashMap<String, Any>()
    @Volatile private var tuyaAt = 0L
    @Volatile private var tuyaLookedAt = 0L
    @Volatile private var tuyaSearchedAt = 0L
    @Volatile private var tuyaFoundAt = System.nanoTime()

    @Synchronized private fun all() = gadgets
    /** What each device is called, without asking the devices anything. */
    fun names(): Map<String, String> = all().associate { it.id to it.name }
    @Synchronized private fun state(id: String) = live[id] ?: Live()
    @Synchronized private fun note(src: String, text: String?) { if (text == null) notes.remove(src) else notes[src] = text }
    @Synchronized private fun change(f: (List<Gadget>) -> List<Gadget>) {
        gadgets = f(gadgets)
        store.saveLocal(FILE, buildJsonObject { put("devices", Json.encodeToJsonElement(gadgets)) })
    }
    private fun gadget(id: String) = all().firstOrNull { it.id == id } ?: throw Problem("That device is no longer there.")

    /** Looks at the devices now and then, so one with a new address is found before a person or a routine needs it. */
    @Synchronized fun start() {
        if (clock != null) return
        clock = Thread {
            while (true) {
                runCatching { if (all().isNotEmpty()) refresh() }
                val unsure = all().any { it.src == WIZ && state(it.id).misses in 1 until MISSES }
                Thread.sleep(if (unsure) WIZ_EVERY * 2 else WATCH)
            }
        }.apply { isDaemon = true; name = "house"; start() }
    }

    fun status(): JsonObject {
        refresh()
        return synchronized(this) {
            buildJsonObject {
                putJsonObject("makers") {
                    for (m in listOf(WIZ, GOVEE, TUYA)) putJsonObject(m) { put("key", hasKey(m)); if (m == TUYA) put("lost", gadgets.count { it.tuya != null && it.at.isEmpty() }); put("devices", gadgets.count { it.src == m }); notes[m]?.let { put("problem", it) } }
                }
                put("devices", JsonArray(gadgets.map(::shown)))
                // Wiz and Smart Life are only reached on their own Wi-Fi. Without this, a tablet on another one just shows them all as silent.
                val local = gadgets.filter { it.src != GOVEE && it.at.isNotEmpty() }
                put("away", if (local.isNotEmpty() && local.none { g -> state(g.id).let { it.seen && it.misses < MISSES } || nearby(InetAddress.getByName(g.at.substringBefore('|'))) }) 1 else 0)
            }
        }
    }

    private fun shown(g: Gadget) = state(g.id).let { s ->
        buildJsonObject {
            put("id", g.id); put("src", g.src); put("name", g.name); put("room", g.room); put("kind", g.kind); put("can", JsonArray(g.does.map(::JsonPrimitive)))
            put("fav", if (g.fav) 1 else 0); put("on", if (s.on) 1 else 0); put("off", if (s.misses >= MISSES || g.at.isEmpty() || s.readAt > 0 && !s.seen) 1 else 0)
            put("b", s.b ?: 100); put("k", s.k ?: 2700); put("c", s.c ?: ""); put("warmest", g.warmest); put("coolest", g.coolest)
            if (g.tuya != null && g.at.isEmpty()) put("lost", 1)
        }
    }

    /** Asks the devices how they are, at most every few seconds however many screens are looking. */
    private fun refresh() = synchronized(reading) {
        val start = now()
        if (start - wizAt >= WIZ_EVERY) {
            wizAt = start
            val mine = all().filter { it.src == WIZ }
            val got = wiz.read(mine.associate { it.id.removePrefix("wiz-") to InetAddress.getByName(it.at) }, mine.filter { state(it.id).misses < MISSES }.map { it.id.removePrefix("wiz-") }.toSet())
            mine.forEach { g ->
                val r = got[g.id.removePrefix("wiz-")]
                keep(g.id, start) { s -> if (r == null) s.copy(misses = s.misses + 1) else s.copy(on = r.on, b = r.brightness ?: s.b, k = whiteOf(g, s, r.kelvin, r.color), c = if (mixed(g, s, r.color) != null) null else sameColor(s.c, r.color), misses = 0) }
            }
            // The router may have given a silent device a new address.
            // Everything can be new after a power cut, and the Wi-Fi may come back later than this device. A light that is
            // switched off at the wall stays silent too, so the searches get further apart.
            val silent = mine.map { state(it.id).misses }.filter { it >= MISSES }
            if (MISSES in silent) lookWait = LOOK_AGAIN
            if (silent.isNotEmpty() && start - lookedAt > lookWait) {
                lookedAt = start
                lookWait = minOf(lookWait * 2, LOOK_LEAST)
                // On its own, because a search takes a while and screens are waiting for this answer.
                Thread { runCatching { moved(wiz.find()) } }.apply { isDaemon = true; name = "wiz-search" }.start()
            }
        }
        refreshTuya(start)
        val key = if (all().any { it.src == GOVEE }) key(GOVEE)?.let { String(it) } else null
        if (key != null) {
            val mine = all().filter { it.src == GOVEE }
            // Govee allows 10,000 requests a day. This spends about half of that if a screen is always on.
            val every = maxOf(60_000L, 86_400_000L * mine.size / 5000)
            // Never more than a few in one go, so a screen is not kept waiting.
            for (g in mine.filter { start - state(it.id).readAt >= every }.sortedBy { state(it.id).readAt }.take(4)) {
                try {
                    val r = govee.read(key, g.at.substringBefore('|'), g.at.substringAfter('|'))
                    keep(g.id, start) { s -> if (!r.online) s.copy(misses = MISSES) else s.copy(on = r.on, b = r.brightness ?: s.b, k = whiteOf(g, s, r.kelvin, r.color), c = if (mixed(g, s, r.color) != null) null else r.color, misses = 0) }
                    note(GOVEE, null)
                } catch (e: IOException) {
                    synchronized(this) { live[g.id] = state(g.id).copy(readAt = start) }
                    note(GOVEE, e.message.takeIf { e is Govee.KeyRefused || e is Govee.Busy } ?: "Govee could not be reached.")
                    break
                }
            }
        }
    }

    /** Each of these needs a conversation of its own, so they are read beside each other and nobody waits for them. */
    private fun refreshTuya(start: Long) {
        val mine = all().filter { it.tuya != null }
        if (mine.isEmpty() || start - tuyaAt < TUYA_EVERY || !tuyaBusy.compareAndSet(false, true)) return
        tuyaAt = start
        Thread {
            try {
                val keys = tuyaKeys()
                val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
                // A silent device is asked less often, so it gets a rest and the others don't wait for it.
                mine.filter { it.at.isNotEmpty() && state(it.id).let { s -> s.misses < MISSES || start - s.readAt >= TUYA_REST } }.groupBy { it.tuya!!.device }.forEach { (device, parts) ->
                    pool.execute {
                        val key = keys[device]
                        val got = if (key == null) null else runCatching { synchronized(line(device)) { tuya.read(place(parts[0]), device, key, parts.flatMap { it.tuya!!.all }) } }.getOrNull()
                        for (g in parts) keep(g.id, start) { s -> if (got == null) s.copy(misses = s.misses + 1) else g.tuya!!.reading(got).let { r -> s.copy(on = if (g.tuya.switch in got) r.on else s.on, b = r.brightness ?: s.b, k = whiteOf(g, s, r.kelvin, r.color), c = if (mixed(g, s, r.color) != null) null else sameColor(s.c, r.color), misses = 0) } }
                    }
                }
                pool.shutdown(); pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES)
                if (start - tuyaLookedAt > TUYA_LOOK_AGAIN && mine.any { it.at.isEmpty() || state(it.id).misses >= MISSES }) findTuya(everywhere = start - tuyaSearchedAt > TUYA_SEARCH_AGAIN)
            } catch (_: Exception) { } finally { tuyaBusy.set(false) }
        }.apply { isDaemon = true; name = "smart-life" }.start()
    }

    private fun line(device: String) = tuyaLines.getOrPut(device) { Any() }
    private fun place(g: Gadget) = TuyaLan.Place(InetAddress.getByName(g.at.substringBefore('|')), g.at.substringAfter('|'))
    private fun tuyaKeys(): Map<String, ByteArray> = store.local("key-$TUYA")?.mapNotNull { (id, k) -> runCatching { id to vault!!.unlock(Base64.getDecoder().decode(k.jsonPrimitive.content)) }.getOrNull() }?.toMap().orEmpty()

    /** Listens for Smart Life devices on the home Wi-Fi, then tries each address for the rest. Returns how many are still missing. */
    fun findTuya(everywhere: Boolean = true): Int {
        val asked = System.nanoTime()
        return synchronized(tuyaSearch) {
            val mine = all().filter { it.tuya != null }
            if (mine.isEmpty()) throw Problem("Add the Tuya details first.")
            fun missing() = all().filter { it.tuya != null && it.at.isEmpty() }.distinctBy { it.tuya!!.device }.size
            if (tuyaFoundAt > asked) return@synchronized missing() // another search finished while this one waited
            tuyaLookedAt = now()
            val heard = tuya.find(mine.map { it.tuya!!.device }.toSet())
            placed(heard)
            val keys = tuyaKeys()
            val silent = mine.groupBy { it.tuya!!.device }.filter { (d, parts) -> d !in heard && d in keys && (parts[0].at.isEmpty() || state(parts[0].id).misses >= MISSES) }
            if (silent.isEmpty()) note(TUYA, null)
            else if (everywhere) {
                tuyaSearchedAt = now()
                val known = all().filter { it.tuya != null && it.at.isNotEmpty() && it.tuya.device !in silent }.map { place(it).at }.toSet()
                val sweep = tuya.search(silent.mapValues { (d, parts) -> TuyaLan.Wanted(keys.getValue(d), parts.flatMap { it.tuya!!.all }) }, known)
                placed(sweep.found)
                note(TUYA, when {
                    sweep.found.size == silent.size -> null
                    sweep.strangers > 0 -> "${sweep.strangers} Smart Life device${if (sweep.strangers == 1) "" else "s"} answered on your Wi-Fi but did not accept a saved key. Turn ${if (sweep.strangers == 1) "it" else "them"} off and on again, wait an hour, then look again."
                    known.isEmpty() && sweep.found.isEmpty() -> "No Smart Life devices answered on this Wi-Fi."
                    else -> null
                })
            }
            tuyaFoundAt = System.nanoTime()
            missing()
        }
    }

    private fun placed(found: Map<String, TuyaLan.Place>) {
        if (found.isEmpty()) return
        change { l -> l.map { g -> g.tuya?.let { found[it.device] }?.let { g.copy(at = "${it.at.hostAddress}|${it.version}") } ?: g } }
        tuyaAt = 0
    }

    /** Collects the devices and their keys from Tuya once. The access details themselves are not kept. */
    fun setTuya(id: String, secret: String): JsonObject {
        val v = vault ?: throw Problem("Keys can only be kept on the tablet.")
        val a = id.trim(); val b = secret.trim()
        if (!TUYA_ID.matches(a) || !TUYA_SECRET.matches(b)) throw Problem("Check both values. The ID has about 20 letters and numbers, and the secret has 32.")
        val answer = try { cloud.things(a, b) } catch (e: TuyaCloud.Said) { throw Problem("Tuya says: ${e.message}") } catch (e: IOException) { throw Problem("Tuya could not be reached. Try again in a moment.") }
        store.saveLocal("key-$TUYA", buildJsonObject { answer.things.forEach { put(it.id, Base64.getEncoder().encodeToString(v.lock(it.key.toByteArray(Charsets.ISO_8859_1)))) } })
        val known = all().associateBy { it.id }
        val mine = answer.things.flatMap { t -> t.parts.map { p ->
            val gid = "tuya-${t.id.lowercase()}-${p.points.switch}"
            known[gid]?.copy(can = p.points.can, tuya = p.points) ?: Gadget(gid, TUYA, "", p.name, NEW, p.kind, p.points.can, TuyaPoints.WARM, TuyaPoints.COOL, tuya = p.points)
        } }
        change { l -> l.filter { it.src != TUYA } + mine }
        val lost = if (mine.isEmpty()) 0 else findTuya()
        return buildJsonObject { put("ok", true); put("devices", mine.size); put("lost", lost); put("behindHub", answer.behindHub); put("leftOut", answer.leftOut) }
    }

    /** For a device that does not announce itself: the address that a person typed. */
    fun placeTuya(id: String, typed: String) {
        val g = gadget(id); val p = g.tuya ?: throw Problem("${g.name} doesn't need an address.")
        val key = tuyaKeys()[p.device] ?: throw Problem("The key for ${g.name} is missing. Add the Tuya details again.")
        placed(mapOf(p.device to (synchronized(line(p.device)) { tuya.at(typed, p.device, key, p.all) } ?: throw Problem("${g.name} did not answer at that address."))))
    }

    private fun setTuyaDevice(g: Gadget, w: Wish) {
        if (g.at.isEmpty()) throw Problem("${g.name} hasn't been found on your Wi-Fi yet.")
        val p = g.tuya!!; val s = state(g.id)
        val key = tuyaKeys()[p.device] ?: throw Problem("The key for ${g.name} is missing. Add the Tuya details again.", "key")
        try { synchronized(line(p.device)) { tuya.set(place(g), p.device, key, p.values(w, s.b, s.c ?: s.k?.takeIf { g.mixes }?.let(Tint::white))) } }
        catch (e: TuyaLan.Refused) { throw Problem("${g.name} refused that change. Its key may be out of date.", "key") }
        catch (e: IOException) { throw Problem("${g.name} did not respond. Closing the Smart Life app can help.") }
    }

    /** A reading that began before someone's change must not undo it on screen. */
    @Synchronized private fun keep(id: String, asked: Long, f: (Live) -> Live) {
        val s = state(id)
        live[id] = if (s.setAt >= asked) s.copy(readAt = asked) else f(s).let { it.copy(readAt = asked, seen = it.misses == 0 || s.seen) }
    }

    /** Lights round a color a little. Keep the exact one a person chose when it is the same to the eye. */
    /** The white that a light without a white setting is mixing from its colors, or null. */
    private fun mixed(g: Gadget, s: Live, color: String?): Int? = if (!g.mixes || color == null) null else
        (listOfNotNull(s.k) + Tint.WHITES).firstOrNull { k -> Tint.white(k).let { sameColor(it, color) == it } }
    private fun whiteOf(g: Gadget, s: Live, kelvin: Int?, color: String?) = if (g.mixes) mixed(g, s, color) else kelvin ?: s.k

    private fun sameColor(old: String?, new: String?): String? {
        if (old.isNullOrEmpty() || new == null) return new
        fun parts(h: String) = listOf(1, 3, 5).map { h.substring(it, it + 2).toInt(16) }
        return if (parts(old).zip(parts(new)).all { (a, b) -> kotlin.math.abs(a - b) <= 6 }) old else new
    }

    private fun moved(found: Map<String, InetAddress>) {
        val now = all().filter { it.src == WIZ }.mapNotNull { g -> found[g.id.removePrefix("wiz-")]?.hostAddress?.takeIf { it != g.at }?.let { g.id to it } }.toMap()
        if (now.isNotEmpty()) change { l -> l.map { g -> now[g.id]?.let { g.copy(at = it) } ?: g } }
    }

    /** Looks for Wiz devices on the home Wi-Fi, or only at the address [typed]. Returns how many are new. */
    fun findWiz(typed: String? = null): Int = synchronized(reading) {
        val found = if (typed == null) wiz.find() else mapOf(wiz.at(typed) ?: throw Problem("No Wiz device answered at that address."))
        moved(found)
        val known = all().associateBy { it.id }
        val asked = found.filterKeys { known["wiz-$it"]?.sure != true }.toList().sortedBy { it.first }.mapNotNull { (mac, at) -> wiz.traits(at)?.let { Triple(mac, at, it) } }
        val (again, fresh) = asked.partition { "wiz-${it.first}" in known }
        for ((mac, _, t) in again) if (t.sure) change { l -> l.map { if (it.id == "wiz-$mac") it.copy(kind = t.kind, can = t.can, warmest = t.warmest, coolest = t.coolest, dimmest = t.dimmest, sure = true) else it } }
        // The lights know which Wiz room they are in, but not its name.
        val rooms = (all().filter { it.src == WIZ }.map { it.room } + "").toMutableSet()
        val byRoom = fresh.map { it.third.room }.distinct().associateWith { r -> if (r == null) NEW else generateSequence(1) { it + 1 }.map { "Wiz room $it" }.first(rooms::add) }
        var n = all().count { it.src == WIZ }
        change { l -> l + fresh.map { (mac, at, t) -> n++; Gadget("wiz-$mac", WIZ, at.hostAddress!!, if (t.kind == "plug") "Wiz plug $n" else "Wiz light $n", byRoom.getValue(t.room), t.kind, t.can, t.warmest, t.coolest, t.dimmest, sure = t.sure) } }
        wizAt = 0
        fresh.size
    }

    fun setKey(maker: String, typed: String) {
        val v = vault ?: throw Problem("Keys can only be kept on the tablet.")
        val text = typed.trim()
        if (maker == WIZ) { if (!WIZ_KEY.matches(text)) throw Problem("That is not a Wiz signing key. It has 32 letters and numbers.") }
        else {
            if (!GOVEE_KEY.matches(text)) throw Problem("That does not look like a Govee API key.")
            loadGovee(text)
        }
        store.saveLocal("key-$maker", buildJsonObject { put("key", Base64.getEncoder().encodeToString(v.lock(text.toByteArray()))) })
        note(maker, null)
    }

    /** Brings in Govee devices that are new, and drops those no longer in the account. */
    fun loadGovee(key: String = key(GOVEE)?.let { String(it) } ?: throw Problem("Add the Govee key first.")): Int {
        val things = try { govee.things(key) } catch (e: Govee.KeyRefused) { throw Problem("Govee did not accept that key.") } catch (e: Govee.Busy) { throw Problem(e.message!!) } catch (e: IOException) { throw Problem("Govee could not be reached. Try again in a moment.") }
        val known = all().associateBy { it.id }
        val mine = things.map { t -> goveeId(t.device).let { id -> known[id]?.copy(can = t.can, warmest = t.warmest, coolest = t.coolest) ?: Gadget(id, GOVEE, "${t.sku}|${t.device}", t.name, NEW, t.kind, t.can, t.warmest, t.coolest) } }.distinctBy { it.id }
        change { l -> l.filter { it.src != GOVEE } + mine }
        return mine.count { it.id !in known }
    }

    fun dropKey(maker: String) {
        store.dropLocal("key-$maker"); note(maker, null)
        if (maker != WIZ) change { l -> l.filter { it.src != maker } }
    }

    private fun hasKey(maker: String) = store.local("key-$maker") != null
    private fun key(maker: String): ByteArray? = store.local("key-$maker")?.get("key")?.let { k ->
        runCatching { vault!!.unlock(Base64.getDecoder().decode(k.jsonPrimitive.content)) }.getOrElse { note(maker, "The saved key can't be read any more. Add it again."); null }
    }

    fun set(id: String, w: Wish): JsonObject {
        val g = gadget(id)
        val wish = Wish(w.on, w.b?.takeIf { "b" in g.can }?.coerceIn(g.dimmest, 100), w.k?.takeIf { "k" in g.does }?.coerceIn(g.warmest, g.coolest), w.c?.takeIf { "c" in g.can }?.let { Tint.PALE[it.lowercase()] ?: it })
        if (wish == Wish(null, null, null, null)) throw Problem("${g.name} can't do that.")
        val sent = if (g.mixes && wish.k != null && wish.c == null) wish.copy(k = null, c = Tint.white(wish.k)) else wish
        if (g.src == WIZ) setWiz(g, sent) else if (g.tuya != null) setTuyaDevice(g, sent) else try {
            govee.set(key(GOVEE)?.let { String(it) } ?: throw Problem("Add the Govee key first."), g.at.substringBefore('|'), g.at.substringAfter('|'), sent.on, sent.b, sent.k, sent.c)
        } catch (e: Govee.KeyRefused) { throw Problem("Govee no longer accepts the key. Add a new one under Connections.", "key") }
        catch (e: Govee.Busy) { throw Problem(e.message!!) }
        catch (e: IOException) { throw Problem("${g.name} did not respond.") }
        synchronized(this) {
            val s = state(id)
            live[id] = s.copy(on = wish.on ?: true, b = wish.b ?: s.b, k = if (g.mixes && wish.c != null) null else wish.k ?: s.k, c = if (wish.k != null && wish.c == null) null else wish.c ?: s.c, misses = 0, seen = true, setAt = now())
        }
        return shown(gadget(id))
    }

    private fun setWiz(g: Gadget, w: Wish) {
        val key = key(WIZ)?.let { hex(String(it)) }
        val ok = try { wiz.set(InetAddress.getByName(g.at), Wiz.params(w.on, w.b, w.k, w.c), key) } catch (e: Wiz.Refused) {
            throw Problem(when {
                e.needsKey -> "${g.name} only takes changes from the Wiz app. In the Wiz app, turn on “Allow all controls” under Security."
                e.badKey -> "${g.name} did not accept the Wiz key."
                else -> "${g.name} refused that change."
            }, if (e.needsKey || e.badKey) "key" else "")
        }
        if (!ok) throw Problem("${g.name} did not respond.")
    }

    /** Switches a device off and on, or on and off, so a person can see which one it is. */
    fun flash(id: String) {
        val was = state(id).on
        repeat(2) { set(id, Wish(!was, null, null, null)); Thread.sleep(FLASH); set(id, Wish(was, null, null, null)); Thread.sleep(FLASH) }
    }

    fun edit(id: String, name: String?, room: String?, fav: Boolean?) {
        gadget(id)
        fun tidy(s: String) = s.filterNot { it.isISOControl() }.trim().take(40).ifEmpty { throw Problem("Give it a name.") }
        change { l -> l.map { if (it.id == id) it.copy(name = name?.let(::tidy) ?: it.name, room = room?.let(::tidy) ?: it.room, fav = fav ?: it.fav) else it } }
    }

    fun forget(id: String) { change { l -> l.filter { it.id != id } } }

    companion object {
        const val WIZ = "Wiz"
        const val GOVEE = "Govee"
        const val TUYA = "Smart Life"
        const val NEW = "New devices"
        private const val TUYA_EVERY = 6000L
        private const val TUYA_REST = 60_000L
        private const val TUYA_LOOK_AGAIN = 600_000L
        private const val TUYA_SEARCH_AGAIN = 3_600_000L
        private val TUYA_ID = Regex("[0-9a-zA-Z]{12,40}")
        private val TUYA_SECRET = Regex("[0-9a-zA-Z]{32}")
        private const val FILE = "house"
        private const val MISSES = 3
        private const val WIZ_EVERY = 3000L
        private const val LOOK_AGAIN = 120_000L
        private const val LOOK_LEAST = 1_800_000L
        private const val WATCH = 300_000L
        private const val FLASH = 600L
        private val WIZ_KEY = Regex("[0-9a-fA-F]{32}")
        private val GOVEE_KEY = Regex("[0-9a-zA-Z-]{16,80}")
        private fun goveeId(device: String) = "govee-" + device.filter(Char::isLetterOrDigit).lowercase()
        private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}

/** Everything here is for paired screens only, like the rest of the hub. */
fun Route.house(house: House?) {
    suspend fun ApplicationCall.small(): JsonObject {
        require((request.contentLength() ?: Long.MAX_VALUE) <= 4000) { "too long" }
        return Json.parseToJsonElement(receiveText()) as JsonObject
    }
    suspend fun ApplicationCall.answer(f: (JsonObject) -> JsonObject) {
        val h = if (house == null) null else runCatching { if (request.httpMethod == HttpMethod.Get || request.httpMethod == HttpMethod.Delete) JsonObject(emptyMap()) else small() }.getOrElse { throw BadRequestException("not a JSON object") }
        val (status, body) = if (h == null) HttpStatusCode.NotFound to buildJsonObject { put("error", "no devices here") }
        else try { HttpStatusCode.OK to withContext(Dispatchers.IO) { f(h) } }
        catch (e: House.Problem) { HttpStatusCode.Conflict to buildJsonObject { put("error", e.message); if (e.code.isNotEmpty()) put("code", e.code) } }
        respondText(body.toString(), ContentType.Application.Json, status)
    }
    val done = buildJsonObject { put("ok", true) }
    fun ApplicationCall.id() = parameters["id"]!!
    fun ApplicationCall.maker() = when (parameters["maker"]) { "wiz" -> House.WIZ; "govee" -> House.GOVEE; "smartlife" -> House.TUYA; else -> throw House.Problem("no such maker") }
    fun JsonObject.prim(k: String) = this[k] as? JsonPrimitive

    route("/api/house") {
        get { call.answer { house!!.status() } }
        post("/find/{maker}") { call.answer { b -> if (call.maker() == House.TUYA) return@answer buildJsonObject { put("lost", house!!.findTuya()) }; val new = if (call.maker() == House.WIZ) house!!.findWiz(b.prim("at")?.contentOrNull) else house!!.loadGovee(); buildJsonObject { put("new", new); if (call.maker() == House.WIZ) put("covered", Wiz.covered()) } } }
        put("/key/{maker}") { call.answer { b -> if (call.maker() == House.TUYA) return@answer house!!.setTuya(b.prim("id")?.contentOrNull.orEmpty(), b.prim("secret")?.contentOrNull.orEmpty()); house!!.setKey(call.maker(), b.prim("key")?.contentOrNull.orEmpty()); done } }
        delete("/key/{maker}") { call.answer { house!!.dropKey(call.maker()); done } }
        post("/device/{id}") {
            call.answer { b ->
                val color = b.prim("c")?.contentOrNull?.takeIf { it.isNotEmpty() }
                if (color != null && !Regex("#[0-9a-fA-F]{6}").matches(color)) throw House.Problem("That is not a color.")
                house!!.set(call.id(), Wish(b.prim("on")?.let { it.intOrNull?.let { n -> n != 0 } ?: it.booleanOrNull }, b.prim("b")?.intOrNull, b.prim("k")?.intOrNull, color))
            }
        }
        post("/device/{id}/at") { call.answer { b -> house!!.placeTuya(call.id(), b.prim("at")?.contentOrNull.orEmpty()); done } }
        post("/device/{id}/flash") { call.answer { house!!.flash(call.id()); done } }
        put("/device/{id}") { call.answer { b -> house!!.edit(call.id(), b.prim("name")?.contentOrNull, b.prim("room")?.contentOrNull, b.prim("fav")?.let { it.intOrNull?.let { n -> n != 0 } ?: it.booleanOrNull }); done } }
        delete("/device/{id}") { call.answer { house!!.forget(call.id()); done } }
    }
}
