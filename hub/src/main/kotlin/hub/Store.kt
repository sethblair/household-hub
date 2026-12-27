package hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate

/** One saved document, such as "events" or "notes". [rev] goes up by one on every change. */
@Serializable
data class Doc(val rev: Long, val value: JsonElement)

@Serializable
data class Device(val id: String, val name: String, val tokenHash: String, val pairedAt: Long, val kind: String = "screen")

sealed interface PutResult {
    data class Saved(val doc: Doc) : PutResult
    /** Someone else changed it first. [current] is what the hub holds now. */
    data class Conflict(val current: Doc?) : PutResult
}

/**
 * Plain files in one folder, so the same code runs on Android, Linux and macOS.
 * Each write goes to a temporary file first, so a power cut cannot leave half a document.
 */
class Store(private val dir: File, private val today: () -> LocalDate = LocalDate::now) {
    private val json = Json { ignoreUnknownKeys = true }
    private val docDir = File(dir, "docs").apply { mkdirs() }
    private val deviceFile = File(dir, "devices.json")
    private val docs = sortedMapOf<String, Doc>()
    private var devices = listOf<Device>()

    init {
        docDir.listFiles { f -> f.name.endsWith(".json") }?.forEach {
            readable(it) { t -> json.decodeFromString(Doc.serializer(), t) }?.let { d -> docs[it.name.removeSuffix(".json")] = d }
        }
        if ("meals" in docs) restore(docs.mapValues { it.value.value })
        if (deviceFile.exists()) devices = readable(deviceFile) { json.decodeFromString<List<Device>>(it) } ?: emptyList()
    }

    /** One damaged file must not keep the whole hub from starting. It is set aside, not deleted. */
    private fun <T> readable(f: File, read: (String) -> T): T? = runCatching { read(f.readText()) }.getOrElse {
        if (it is java.io.IOException) throw it
        f.renameTo(File(f.path + ".damaged")); null
    }

    @Synchronized fun all(): Map<String, Doc> = docs.toMap()

    /** Saves only if the caller has seen the latest version. [baseRev] is 0 for a new document. */
    @Synchronized fun put(key: String, baseRev: Long, value: JsonElement): PutResult {
        require(validKey(key)) { "bad key" }
        val now = docs[key]
        if ((now?.rev ?: 0) != baseRev) return PutResult.Conflict(now)
        val next = Doc(baseRev + 1, value)
        write(File(docDir, "$key.json"), json.encodeToString(Doc.serializer(), next))
        docs[key] = next
        return PutResult.Saved(next)
    }

    /** Replaces every document. Revisions keep rising, so open screens notice the change. */
    @Synchronized fun restore(saved: Map<String, JsonElement>) {
        val values = datedDinners(saved)
        require(values.keys.all(::validKey)) { "bad key" }
        values.forEach { (k, v) ->
            val next = Doc((docs[k]?.rev ?: 0) + 1, v)
            write(File(docDir, "$k.json"), json.encodeToString(Doc.serializer(), next))
            docs[k] = next
        }
        (docs.keys - values.keys).toList().forEach { File(docDir, "$it.json").delete(); docs.remove(it) }
    }

    /**
     * Version 0.2 and older kept dinners as a plain list that starts tonight. They are now kept by date.
     * The hub converts them once, so two screens cannot give them different dates.
     */
    private fun datedDinners(saved: Map<String, JsonElement>): Map<String, JsonElement> {
        val meals = saved["meals"] as? JsonArray ?: return saved
        val dinners = saved["dinners"] ?: JsonArray(meals.mapIndexed { i, t ->
            buildJsonObject { put("id", today().plusDays(i.toLong()).toString()); put("t", t) }
        })
        return saved - "meals" + ("dinners" to dinners)
    }

    @Synchronized fun devices(): List<Device> = devices

    @Synchronized fun addDevice(d: Device) = saveDevices(devices + d)

    @Synchronized fun renewDevice(id: String, tokenHash: String) = saveDevices(devices.map { if (it.id == id) it.copy(tokenHash = tokenHash) else it })

    @Synchronized fun removeDevice(id: String): Boolean {
        val left = devices.filter { it.id != id }
        if (left.size == devices.size) return false
        saveDevices(left)
        return true
    }

    /** Settings that belong to this device only. Screens never see them and backups leave them out. */
    @Synchronized fun local(name: String): JsonObject? =
        File(dir, "$name.local.json").takeIf { it.exists() }?.let { readable(it) { t -> json.decodeFromString(JsonObject.serializer(), t) } }

    @Synchronized fun saveLocal(name: String, value: JsonObject) = write(File(dir, "$name.local.json"), value.toString())

    @Synchronized fun dropLocal(name: String) { File(dir, "$name.local.json").delete() }

    private fun saveDevices(next: List<Device>) {
        write(deviceFile, json.encodeToString(next))
        devices = next
    }

    private fun write(target: File, text: String) {
        val tmp = File(target.path + ".tmp")
        tmp.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
        Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    companion object {
        private val KEY = Regex("[a-z][a-zA-Z0-9-]{0,39}")
        fun validKey(k: String) = KEY.matches(k)
    }
}
