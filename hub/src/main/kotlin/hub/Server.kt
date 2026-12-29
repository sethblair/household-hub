package hub

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.origin
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.json.*
import java.io.File

private const val COOKIE = "hub_device"
private const val MAX_BODY = 20 * 1024 * 1024
private const val SMALL_BODY = 16 * 1024
private const val REMOVED = "This share button was removed."
private const val OWN_ADDRESS = "The button sent the tablet's own address, not the page you shared. In the shortcut, that address belongs only in Get Contents of URL, with Shortcut Input right after it."
private const val YEAR = 365 * 24 * 3600
private val DAY = Regex("\\d{4}-\\d{2}-\\d{2}")

private val DeviceKey = io.ktor.util.AttributeKey<Device>("device")

// The weather screen talks to Open-Meteo and the US weather services directly. Pollen comes through /api/pollen.
// The meals screen searches TheMealDB and the Wikibooks Cookbook directly. Recipes from any other site come through /api/recipe, and local events through /api/around. Nothing else may be contacted.
private const val CSP = "default-src 'self'; script-src 'self' 'unsafe-inline'; " +
    "style-src 'self' 'unsafe-inline'; font-src 'self' data:; " +
    "img-src 'self' data: blob: https://mapservices.weather.noaa.gov https://www.themealdb.com https://upload.wikimedia.org https://thumb.wikimedia.org; " +
    "connect-src 'self' https://api.open-meteo.com https://air-quality-api.open-meteo.com https://geocoding-api.open-meteo.com https://api.weather.gov https://www.themealdb.com https://en.wikibooks.org; " +
    "frame-ancestors 'self'; base-uri 'none'; form-action 'self'; object-src 'none'"

/** What a phone or computer needs to install the hub as an app. */
private val APP_FILES = mapOf("/app.webmanifest" to ContentType("application", "manifest+json"), "/icon-192.png" to ContentType.Image.PNG, "/icon-512.png" to ContentType.Image.PNG, "/icon-180.png" to ContentType.Image.PNG)
private const val APP_HEAD = "<link rel=\"manifest\" href=\"/app.webmanifest\">\n<link rel=\"apple-touch-icon\" href=\"/icon-180.png\">\n<meta name=\"apple-mobile-web-app-capable\" content=\"yes\">\n<meta name=\"apple-mobile-web-app-title\" content=\"Household\">\n"

class Hub(private val store: Store, private val web: (String) -> ByteArray?, val pairing: Pairing = Pairing(store), private val pollen: Pollen = Pollen(), private val recipes: Recipes = Recipes(), private val around: Around = Around(), port: CalendarPort? = null, photosDir: File? = null, private val house: House? = null, private val update: UpdatePort? = null,
    /** True on a home server, where Tailscale Serve hands over every request from this same computer. */
    private val served: Boolean = false) {
    val cookieName get() = COOKIE
    private val changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Null where the hub's device has no calendar of its own, such as a computer. */
    val calendar = port?.let { CalendarSync(store, it, changed = { changes.tryEmit("docs") }) }

    /** Reminders, notes and photos all come from the Mac companion app, chosen there. */
    val reminders = RemindersSync(store, changed = { changes.tryEmit("docs") })
    val notes = NotesSync(store, changed = { changes.tryEmit("docs") })
    private val looks = Looks(store)
    private val photos = photosDir?.let { Photos(it) }
    private val routines = house?.let { Routines(store, it) }

    init {
        // Data saved by an older version gets the same check.
        store.all().forEach { (k, d) -> Clean.doc(k, d.value).let { if (it != d.value) store.put(k, d.rev, it) } }
    }

    fun install(app: Application) {
        routines?.start()
        house?.start()
        app.intercept(ApplicationCallPipeline.Plugins) {
            val res = call.response.headers
            res.append("Content-Security-Policy", CSP)
            res.append("X-Content-Type-Options", "nosniff")
            res.append("Referrer-Policy", "no-referrer")
            res.append("Cache-Control", "no-store")

            if (served) {
                // Over https only from here on, so a phone never sends its key to this name without encryption.
                res.append("Strict-Transport-Security", "max-age=31536000")
                if (!Network.served(call.request.headers::get)) {
                    call.respondText("Open this page through the household's private network.", status = HttpStatusCode.Forbidden)
                    return@intercept finish()
                }
            }
            // Both ends: who is asking, and which of this device's addresses they asked. Only this device and the private network count.
            if (!Network.allowed(call.request.origin.remoteAddress) || !Network.allowed(call.request.local.localAddress) || !Network.allowedHost(call.request.headers["Host"] ?: "")) {
                call.respondText("Open this page through the household's private network.", status = HttpStatusCode.Forbidden)
                return@intercept finish()
            }
            val path = call.request.path()
            val api = path.startsWith("/api/")
            // Another website can send a form here but cannot add this header.
            if (call.request.httpMethod != HttpMethod.Get && call.request.headers["X-Hub"] != "1") {
                call.fail(HttpStatusCode.Forbidden, "missing X-Hub header")
                return@intercept finish()
            }
            // A phone's share button has no cookie. Its key is in the address and is checked there, and it opens nothing else.
            if (path.startsWith("/send/")) return@intercept
            // A recipe for a phone's camera. Its one-off key is in the address too, and only that recipe is behind it.
            if (path.startsWith("/pick/") && call.request.httpMethod == HttpMethod.Get) return@intercept
            val device = pairing.deviceFor(call.request.cookies[COOKIE])?.takeIf { it.kind != Share.KIND }
            if (device != null) {
                // The Mac app may only hand over what was chosen there. It cannot read the household's data, and screens cannot pose as it.
                val macPath = path.startsWith("/api/mac/")
                if (if (device.kind == "mac") !macPath else macPath && call.request.httpMethod != HttpMethod.Get) {
                    call.fail(HttpStatusCode.Forbidden, "not for this device")
                    return@intercept finish()
                }
                call.attributes.put(DeviceKey, device)
            }
            // A browser asks for the app's name and icon without its key. They say nothing about the household.
            else if (path != "/pair" && path != "/api/pair" && path !in APP_FILES) {
                if (api) call.fail(HttpStatusCode.Unauthorized, "not paired") else call.respondRedirect("/pair")
                return@intercept finish()
            }
        }

        app.routing {
            get("/pair") { call.page("pair.html") }
            APP_FILES.forEach { (path, type) -> get(path) { call.respondBytes(resource(path.drop(1))!!, type) } }
            // Keeps the app's own files in the browser, so it opens while the server is off.
            get("/sw.js") { call.respondBytes(resource("sw.js")!!, ContentType.Application.JavaScript) }
            get("/devices") { call.page("devices.html") }
            get("/calendar") { call.page("calendar.html") }
            get("/update") { call.page("update.html") }
            get("/routines") { call.page("routines.html") }
            get("/share") { call.page("share.html") }

            // A new key for one phone's share button, as a code for that phone's camera.
            post("/api/share") {
                val address = call.address() ?: return@post call.fail(HttpStatusCode.ServiceUnavailable, "Tailscale is not connected on the device that runs the hub.")
                val key = pairing.trust("Share button on a phone", Share.KIND).second
                val (size, path) = Share.qr("$address/send/$key")
                call.send(buildJsonObject { put("size", size); put("path", path) })
            }
            // Without a link this shows the phone how to set up its button. With one it is the button itself. A phone shows
            // the words of the answer, so they say what happened and the status stays 200 once the key is right.
            get("/send/{key}") {
                val phone = pairing.deviceFor(call.parameters["key"])?.takeIf { it.kind == Share.KIND }
                    ?: return@get call.respondText("$REMOVED Set it up again on the tablet.", status = HttpStatusCode.Forbidden)
                val sent = call.request.queryString()
                if (!sent.startsWith("link=")) return@get call.page("send.html")
                call.respondText(receive(phone, sent.removePrefix("link="), call.parameters["key"]!!, call.request.headers["Host"].orEmpty()))
            }

            // Two codes for a phone's camera: the recipe's own web page, which works anywhere, and the tablet's copy of it.
            // A link too long for a code is left out, so the other one still works.
            post("/api/pick") {
                val recipe = call.json(Pick.MOST_SENT)
                fun JsonObjectBuilder.code(name: String, text: String?) = text?.let { runCatching { Share.qr(it) }.getOrNull() }?.let { (size, path) -> putJsonObject(name) { put("size", size); put("path", path) } }
                val address = call.address()
                call.send(buildJsonObject { code("web", Pick.website(recipe)); code("tablet", address?.let { "$it/pick/${pick.add(recipe)}" }) })
            }
            get("/pick/{key}") {
                val html = pick.page(call.parameters["key"]) ?: return@get call.respondText("This recipe is no longer here. Tap Send to phone on the tablet again.", status = HttpStatusCode.NotFound)
                call.respondText(html, ContentType.Text.Html)
            }

            post("/api/pair") {
                val b = call.json()
                val kind = if (b.text("kind") == "mac") "mac" else "screen"
                val done = pairing.redeem(b.text("code"), b.text("name"), kind)
                    ?: return@post call.fail(HttpStatusCode.Forbidden, "That code is wrong or has expired.")
                // On the tablet it is not marked Secure: inside the encrypted tunnel the address is http.
                call.response.cookies.append(Cookie(COOKIE, done.second, CookieEncoding.RAW, maxAge = YEAR, path = "/", secure = served, httpOnly = true, extensions = mapOf("SameSite" to "Strict")))
                call.send(buildJsonObject { put("name", done.first.name); if (kind == "mac") put("token", done.second) })
            }
            post("/api/pair/code") { call.send(buildJsonObject { put("code", pairing.newCode()); put("minutes", Pairing.LIFETIME_MS / 60000)
                put("address", call.address()) }) }

            get("/api/devices") {
                val me = call.attributes[DeviceKey].id
                call.send(buildJsonArray {
                    store.devices().forEach { d -> addJsonObject { put("id", d.id); put("name", d.name); put("pairedAt", d.pairedAt); put("kind", d.kind); put("me", d.id == me); put("look", looks.has(d.id)) } }
                })
            }
            delete("/api/devices/{id}") {
                val id = call.parameters["id"]!!
                val mac = store.devices().any { it.id == id && it.kind == "mac" }
                if (!store.removeDevice(id)) return@delete call.fail(HttpStatusCode.NotFound, "no such device")
                // What the Mac brought goes with it. Apple keeps its own copy.
                if (mac && store.devices().none { it.kind == "mac" }) withContext(Dispatchers.IO) {
                    reminders.forget()
                    notes.forget()
                    photos?.let { p -> p.prune(emptyList()); swap("photos") { JsonArray(emptyList()) } }
                }
                changes.tryEmit("devices")
                call.send(buildJsonObject { put("ok", true) })
            }

            get("/api/look") { call.send(looks.of(call.attributes[DeviceKey].id)) }
            put("/api/look") {
                val b = call.json(500_000)
                val values = b["values"] as? JsonObject; val pages = b["pages"] as? JsonObject
                if (values == null || pages == null) return@put call.fail(HttpStatusCode.BadRequest, "need values and pages")
                call.send(buildJsonObject { put("rev", looks.save(call.attributes[DeviceKey].id, values, pages)) })
            }
            post("/api/look/from/{id}") {
                if (!looks.copy(call.parameters["id"]!!, call.attributes[DeviceKey].id)) return@post call.fail(HttpStatusCode.NotFound, "That screen has no saved settings yet.")
                call.send(buildJsonObject { put("ok", true) })
            }

            get("/api/docs") { call.send(JsonObject(store.all().mapValues { it.value.toJson() })) }
            put("/api/docs/{key}") {
                val key = call.parameters["key"]!!
                if (!Store.validKey(key)) return@put call.fail(HttpStatusCode.BadRequest, "bad key")
                val b = call.json(MAX_BODY)
                val rev = (b["rev"] as? JsonPrimitive)?.longOrNull
                val value = b["value"]
                if (rev == null || value == null) return@put call.fail(HttpStatusCode.BadRequest, "need rev and value")
                when (val r = store.put(key, rev, Clean.doc(key, value))) {
                    is PutResult.Saved -> { changes.tryEmit("docs"); if (key == "events") calendar?.poke(); call.send(buildJsonObject { put("rev", r.doc.rev) }) }
                    is PutResult.Conflict -> call.send(r.current?.toJson() ?: buildJsonObject { put("rev", 0) }, HttpStatusCode.Conflict)
                }
            }

            // Tells open screens that something changed. They then fetch what they need.
            get("/api/changes") {
                val me = call.attributes[DeviceKey].id
                call.respondTextWriter(ContentType.Text.EventStream) {
                    val inbox = Channel<String>(Channel.CONFLATED)
                    val job = call.application.launch { changes.collect { inbox.send(it) } }
                    try {
                        write("data: docs\n\n"); flush()
                        // A removed device loses its open connection too.
                        while (store.devices().any { it.id == me }) {
                            write(if (withTimeoutOrNull(20_000) { inbox.receive() } != null) "data: docs\n\n" else ": still here\n\n")
                            flush()
                        }
                    } finally { job.cancel() }
                }
            }

            get("/api/pollen") {
                val q = call.request.queryParameters
                val name = q["name"].orEmpty().trim()
                val lat = q["lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
                val lon = q["lon"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
                if (name.length !in 2..80 || lat == null || lon == null) return@get call.fail(HttpStatusCode.BadRequest, "need name, lat and lon")
                call.send(pollen.at(name, lat, lon) ?: return@get call.fail(HttpStatusCode.NotFound, "no pollen forecast for this place"))
            }

            get("/api/recipe") {
                val url = call.request.queryParameters["url"].orEmpty()
                if (url.length > 2000 || !withContext(Dispatchers.IO) { Recipes.allowed(url) }) return@get call.fail(HttpStatusCode.BadRequest, "need a public https address")
                val found = runCatching { recipes.read(url) }.getOrElse { return@get call.fail(HttpStatusCode.BadGateway, "that page could not be read") }
                call.send(found ?: return@get call.fail(HttpStatusCode.NotFound, "no recipe on that page"))
            }

            get("/api/around") {
                val url = call.request.queryParameters["url"].orEmpty()
                if (url.length > 2000 || !withContext(Dispatchers.IO) { Recipes.allowed(Around.address(url)) }) return@get call.fail(HttpStatusCode.BadRequest, "need a public https address")
                call.send(around.read(url) ?: return@get call.fail(HttpStatusCode.BadGateway, "no events could be read there"))
            }

            get("/api/calendar") {
                val c = calendar ?: return@get call.send(buildJsonObject { put("supported", false) })
                val here = !served && Network.thisDevice(call.request.origin.remoteAddress)
                call.send(withContext(Dispatchers.IO) { JsonObject(c.status() + ("supported" to JsonPrimitive(true)) + ("local_device" to JsonPrimitive(here))) })
            }
            get("/api/calendar/state") { call.send(calendar?.let { c -> withContext(Dispatchers.IO) { c.brief() } } ?: buildJsonObject { put("connected", false) }) }
            post("/api/calendar/refresh") {
                val c = calendar ?: return@post call.fail(HttpStatusCode.NotFound, "no calendar here")
                call.send(withContext(Dispatchers.IO) { c.refresh() })
            }
            put("/api/calendar") {
                val c = calendar ?: return@put call.fail(HttpStatusCode.NotFound, "no calendar here")
                val b = call.json()
                val id = (b["id"] as? JsonPrimitive)?.longOrNull
                if (id == null && b["id"] != JsonNull) return@put call.fail(HttpStatusCode.BadRequest, "need id")
                if (!withContext(Dispatchers.IO) { c.choose(id) }) return@put call.fail(HttpStatusCode.NotFound, "That calendar is no longer there.")
                call.send(buildJsonObject { put("ok", true) })
            }
            // Only on the device that runs the hub, so the password never crosses a network on its way here.
            post("/api/calendar/account") {
                val c = calendar ?: return@post call.fail(HttpStatusCode.NotFound, "no calendar here")
                if (served) return@post call.fail(HttpStatusCode.Forbidden, "Do this step on the server itself, with the hub icloud command.")
                if (!Network.thisDevice(call.request.origin.remoteAddress)) return@post call.fail(HttpStatusCode.Forbidden, "Do this step on the tablet itself.")
                val b = call.json()
                try { withContext(Dispatchers.IO) { c.signIn(b.text("name"), b.text("password")) } }
                catch (e: SignInRefused) { return@post call.fail(HttpStatusCode.BadRequest, "Apple did not accept that. Check the email address and the app-specific password.") }
                catch (e: IllegalArgumentException) { return@post call.fail(HttpStatusCode.BadRequest, e.message ?: "Check what you typed.") }
                catch (e: IllegalStateException) { return@post call.fail(HttpStatusCode.BadGateway, "iCloud gave an unexpected answer. Try again later.") }
                catch (e: java.io.IOException) { return@post call.fail(HttpStatusCode.BadGateway, "iCloud could not be reached. Try again in a moment.") }
                call.send(buildJsonObject { put("ok", true) })
            }
            delete("/api/calendar/account") {
                val c = calendar ?: return@delete call.fail(HttpStatusCode.NotFound, "no calendar here")
                withContext(Dispatchers.IO) { c.signOut() }
                call.send(buildJsonObject { put("ok", true) })
            }
            post("/api/calendar/upload") {
                val c = calendar ?: return@post call.fail(HttpStatusCode.NotFound, "no calendar here")
                withContext(Dispatchers.IO) { c.upload() }
                call.send(buildJsonObject { put("ok", true) })
            }

            // The Mac app chooses one list, one folder and one album, and sends only what is in them. Null disconnects one.
            get("/api/mac/status") { call.send(buildJsonObject { put("reminders", reminders.status()); put("photos", photos != null); put("notes", withContext(Dispatchers.IO) { notes.waiting() }) }) }
            post("/api/mac/reminders") {
                val b = call.json(MAX_BODY)
                val name = b.text("list").trim().take(80)
                if (name.isEmpty()) { withContext(Dispatchers.IO) { reminders.forget() }; return@post call.send(buildJsonObject { put("changes", JsonArray(emptyList())) }) }
                val items = b.items(5000)?.map { MacReminder(it.text("ext"), it.text("t").take(500), it.text("due").takeIf(DAY::matches), it.text("done") == "true", it.text("app").ifEmpty { null }) }
                    ?: return@post call.fail(HttpStatusCode.BadRequest, "need items")
                val out = withContext(Dispatchers.IO) { reminders.choose(name); reminders.push(items) }
                call.send(buildJsonObject { putJsonArray("changes") { out.forEach { c -> addJsonObject { put("op", c.op); put("app", c.appId); put("ext", c.ext); put("set", c.set) } } } })
            }
            post("/api/mac/notes") {
                val b = call.json(MAX_BODY)
                val items = b.items(5000)?.map { MacNote(it.text("id"), it.text("t"), it.text("b"), it.text("at").toDoubleOrNull()?.toLong() ?: 0, it.text("plain") == "true", it.text("app").ifEmpty { null }) }
                    ?: return@post call.fail(HttpStatusCode.BadRequest, "need items")
                // The first Mac app names no folder and only sends notes. An empty name disconnects.
                val folder = if ("folder" in b) b.text("folder").take(200) else if (items.isEmpty()) "" else "first"
                val out = withContext(Dispatchers.IO) { if (folder.isEmpty()) { notes.forget(); emptyList() } else { notes.choose(folder); notes.push(items, b.text("write") == "true") } }
                call.send(buildJsonObject { putJsonArray("changes") { out.forEach { c -> addJsonObject { put("op", c.op); put("app", c.appId); put("ext", c.ext); put("t", c.title); put("b", c.html); put("at", c.at) } } } })
            }
            // Which pictures the hub still needs. Called again after sending them, so screens only learn of pictures that are here.
            post("/api/mac/photos") {
                val p = photos ?: return@post call.fail(HttpStatusCode.NotFound, "no photos here")
                val items = call.json(MAX_BODY).items(Photos.MOST)?.map { MacPhoto(it.text("id"), it.text("w").toIntOrNull() ?: 0, it.text("h").toIntOrNull() ?: 0, it.text("at").toLongOrNull() ?: 0) }
                    ?: return@post call.fail(HttpStatusCode.BadRequest, "need items")
                val missing = withContext(Dispatchers.IO) {
                    p.prune(items)
                    p.missing(items).also { m -> swap("photos") { p.doc(items.filterNot { it.id in m }) } }
                }
                call.send(buildJsonObject { put("missing", JsonArray(missing.map(::JsonPrimitive))) })
            }
            put("/api/mac/photo") {
                val p = photos ?: return@put call.fail(HttpStatusCode.NotFound, "no photos here")
                val id = call.request.queryParameters["id"].orEmpty()
                val size = call.request.contentLength()
                if (id.isEmpty() || size == null || size > Photos.MAX_BYTES) return@put call.fail(HttpStatusCode.BadRequest, "need id and a picture of at most 3 MB")
                val bytes = call.receive<ByteArray>()
                if (runCatching { withContext(Dispatchers.IO) { p.save(id, bytes) } }.isFailure) return@put call.fail(HttpStatusCode.BadRequest, "not a usable picture")
                call.send(buildJsonObject { put("ok", true) })
            }
            get("/api/photos/{hash}") {
                val bytes = withContext(Dispatchers.IO) { photos?.load(call.parameters["hash"]!!) } ?: return@get call.fail(HttpStatusCode.NotFound, "no such picture")
                call.respondBytes(bytes, ContentType.Image.JPEG)
            }

            house(house)
            routines(routines)
            updates(update)

            post("/api/backup") {
                val pw = call.json().text("password")
                if (pw.length < Backup.MIN_PASSWORD) return@post call.fail(HttpStatusCode.BadRequest, "Use at least ${Backup.MIN_PASSWORD} characters.")
                call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"household.hubbackup\"")
                call.respondBytes(Backup.seal(store.all().mapValues { it.value.value }, pw), ContentType.Application.OctetStream)
            }
            post("/api/restore") {
                val b = call.json(MAX_BODY)
                val file = runCatching { java.util.Base64.getDecoder().decode(b.text("file")) }.getOrNull()
                val docs = file?.let { Backup.open(it, b.text("password")) }?.mapValues { (k, v) -> Clean.doc(k, v) }
                    ?: return@post call.fail(HttpStatusCode.BadRequest, "Wrong password, or not a hub backup.")
                if (!docs.keys.all(Store::validKey)) return@post call.fail(HttpStatusCode.BadRequest, "Not a hub backup.")
                if (calendar != null) calendar.startOver { store.restore(docs) }.also { calendar.poke() } else store.restore(docs)
                reminders.startOver()
                notes.startOver()
                changes.tryEmit("docs")
                call.send(buildJsonObject { put("documents", docs.size) })
            }

            get("/{path...}") {
                val p = call.parameters.getAll("path").orEmpty().joinToString("/").ifEmpty { "index.html" }
                val bytes = if (p.split('/').any { it.startsWith(".") }) null else web(p)
                if (bytes == null) return@get call.respondText("Not found", status = HttpStatusCode.NotFound)
                if (p != "index.html") return@get call.respondBytes(bytes, ContentType.defaultForFilePath(p))
                // Added here so the design's own files stay untouched: load shared data before the app starts, sync after it.
                val html = String(bytes)
                    .replaceFirst("<link rel=\"stylesheet\"", APP_HEAD + "<link rel=\"stylesheet\"")
                    .replaceFirst("<script src=\"data.js\">", "<script src=\"/_hub/start.js\"></script>\n<script src=\"data.js\">")
                    .replace("<script>boot()</script>", "<script src=\"/_hub/sync.js\"></script>\n<script>boot()</script>")
                call.respondText(html, ContentType.Text.Html)
            }
            get("/_hub/{file}") {
                val f = call.parameters["file"]!!
                if (f != "start.js" && f != "sync.js") return@get call.respondText("Not found", status = HttpStatusCode.NotFound)
                call.respondBytes(resource(f)!!, ContentType.Application.JavaScript)
            }
        }
    }

    private val pick = Pick()
    private val reading = Semaphore(2)

    /** Takes in what a phone shared. Returns what to tell the person. */
    private suspend fun receive(phone: Device, sent: String, key: String, host: String): String {
        val got = Share.lines(sent, key)
        // The tablet's own address came, and no web page with it. A link that still holds the key goes nowhere, so no website sees the key.
        if (got.any { key in it.toString() } || got.isEmpty() && key in sent || got.isNotEmpty() && got.all { it.url.substringAfter("://").substringBefore('/').equals(host, ignoreCase = true) }) return OWN_ADDRESS
        if (got.isEmpty()) return if (sent.length > Share.MOST_SENT) "That is too long to send at once." else "No link came with that. If you shared a web page, open the shortcut and leave only URLs on in its Receive step."
        if (got.size > Share.MOST_LINES) return "Send up to ${Share.MOST_LINES} calendars at a time."
        if (!reading.tryAcquire()) return "Still reading the last one. Try again in a moment."
        try {
            if (got.size > 1) return calendars(phone, got)
            val x = got.single()
            if (!withContext(Dispatchers.IO) { Recipes.allowed(x.url) }) return refused(x.url)
            // A line from the Sources list says itself what it is.
            val found = if (x.name.isNotEmpty() || x.words.isNotEmpty()) null else runCatching { recipes.read(x.url, picture = false) }.getOrElse { return if (it is java.io.InterruptedIOException) "That website took too long to answer. Try again later." else "That website didn't let the tablet read the page." }
            if (found == null) return calendars(phone, got)
            val title = Share.title(found["name"])
            // Removed on the Devices page while the website was answering.
            if (store.devices().none { it.id == phone.id }) return REMOVED
            var full = false; var there = false
            withContext(Dispatchers.IO) {
                swap(Share.DOC) { l ->
                    full = l.size >= Share.MOST; val more = if (full) null else Share.add(l, x.url, title, System.currentTimeMillis())
                    there = !full && more == null
                    more ?: JsonArray(l)
                }
            }
            return if (full) "Too many recipes are waiting. Open the tablet first." else if (there) "$title is already on its way to the tablet." else "$title is opening on the tablet, and it's in your favorites."
        } finally { reading.release() }
    }

    /** Names the website, so it shows when the phone sent something else than was meant. */
    private suspend fun refused(url: String): String {
        val site = url.substringAfter("://").substringBefore('/').substringBefore('?').take(60)
        return if (withContext(Dispatchers.IO) { Recipes.found(url) }) "That link can't be used, because $site is not a public website."
        else "The tablet can't find $site. Check that the tablet is online, then try again."
    }

    /** Adds calendars to Around town. Only those that can be read, so a wrong link is noticed on the phone and not later on the tablet. */
    private suspend fun calendars(phone: Device, got: List<Share.Line>): String {
        val read = got.chunked(4).flatMap { some -> coroutineScope { some.map { x -> async {
            x to if (withContext(Dispatchers.IO) { Recipes.allowed(Around.address(x.url)) }) around.read(x.url) else null
        } }.awaitAll() } }
        val (good, bad) = read.partition { it.second != null }
        if (good.isEmpty()) return if (withContext(Dispatchers.IO) { got.none { Recipes.found(it.url) } }) refused(got[0].url)
            else if (got.size == 1) "No recipe or calendar was found there." else "None of those could be read as a calendar."
        if (store.devices().none { it.id == phone.id }) return REMOVED
        var added = listOf<String>(); var there = 0; var full = 0
        withContext(Dispatchers.IO) {
            swap(Share.SOURCES) { l ->
                added = emptyList(); there = 0; full = 0
                var now = JsonArray(l)
                for ((x, answer) in good) {
                    val name = Share.called(x, (answer?.get("name") as? JsonPrimitive)?.contentOrNull)
                    val more = Share.source(now, x, name)
                    if (more == null) there++ else if (now.size >= Share.MOST_SOURCES) full++ else { now = more; added = added + name }
                }
                now
            }
        }
        return listOfNotNull(
            when (added.size) { 0 -> null; 1 -> "Added ${added[0]} to Around town."; else -> "Added ${added.size} calendars to Around town." },
            when { there == 0 -> null; got.size == 1 -> "That calendar is already in Around town."; else -> "Already there: $there." },
            if (full > 0) "Around town has no room for more. Remove some there first." else null,
            if (bad.isNotEmpty()) "Could not be read: ${bad.joinToString(", ") { Share.called(it.first, null) }}." else null,
        ).joinToString(" ")
    }

    /** Changes a list that the Mac or a phone fills, again if a screen saved it meanwhile. */
    private fun swap(key: String, change: (List<JsonElement>) -> JsonArray) {
        while (true) {
            val d = store.all()[key]
            val old = (d?.value as? JsonArray).orEmpty()
            val new = change(old)
            if (new == JsonArray(old)) return
            if (store.put(key, d?.rev ?: 0, new) is PutResult.Saved) { changes.tryEmit("docs"); return }
        }
    }

    /** What another device on the private network types to get here. Null when Tailscale is off. */
    private fun ApplicationCall.address() = if (served) "https://${request.headers["Host"]}" else Network.ownAddresses().firstOrNull()?.let { "http://$it:${request.local.localPort}" }
    private fun JsonObject.items(most: Int) = (this["items"] as? JsonArray)?.filterIsInstance<JsonObject>()?.take(most)
    private fun Doc.toJson() = buildJsonObject { put("rev", rev); put("value", value) }
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun resource(name: String) = Hub::class.java.getResourceAsStream("/pages/$name")?.use { it.readBytes() }

    private suspend fun ApplicationCall.page(name: String) = respondBytes(resource(name)!!, ContentType.Text.Html)
    private suspend fun ApplicationCall.send(j: JsonElement, status: HttpStatusCode = HttpStatusCode.OK) = respondText(j.toString(), ContentType.Application.Json, status)
    private suspend fun ApplicationCall.fail(status: HttpStatusCode, why: String) = send(buildJsonObject { put("error", why) }, status)

    private suspend fun ApplicationCall.json(most: Int = SMALL_BODY): JsonObject {
        if ((request.contentLength() ?: Long.MAX_VALUE) > most) throw io.ktor.server.plugins.PayloadTooLargeException(most.toLong())
        return runCatching { Json.parseToJsonElement(receiveText()) as JsonObject }
            .getOrElse { throw io.ktor.server.plugins.BadRequestException("not a JSON object") }
    }
}

/** Serves files from a folder and nothing outside it. */
fun folder(root: File): (String) -> ByteArray? {
    val base = root.canonicalFile
    return { p -> File(base, p).canonicalFile.takeIf { it.startsWith(base) && it.isFile }?.readBytes() }
}
