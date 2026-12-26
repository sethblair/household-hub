package hub

import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** One picture from the chosen album. */
data class MacPhoto(val id: String, val w: Int, val h: Int, val takenAt: Long)

/**
 * Pictures from one chosen album. The Mac sends the list first, says which ones are new, and sends only those.
 * Files sit outside the synced documents, because a picture is far too big to copy on every change.
 */
class Photos(dir: File) {
    private val dir = File(dir, "photos").apply { mkdirs() }

    /** Ids we don't already hold. */
    fun missing(items: List<MacPhoto>): List<String> = items.map { it.id }.filterNot { file(it).exists() }

    /** Keeps only pictures still in the album. */
    fun prune(items: List<MacPhoto>) {
        val keep = items.mapTo(HashSet()) { sha256(it.id) }
        dir.listFiles()?.forEach { if (it.name.removeSuffix(".jpg") !in keep) it.delete() }
    }

    fun save(id: String, bytes: ByteArray) {
        require(bytes.size in 4..MAX_BYTES) { "bad size" }
        require(bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) { "not a JPEG" }
        val tmp = File.createTempFile("new", ".tmp", dir)
        tmp.writeBytes(bytes)
        Files.move(tmp.toPath(), file(id).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    /** [hash] is the id from [doc], not a Mac photo id. */
    fun load(hash: String): ByteArray? = File(dir, "$hash.jpg").takeIf { hash.length == 64 && hash.all { c -> c in "0123456789abcdef" } && it.exists() }?.readBytes()

    /** Never a path the caller chose, always a fixed-length hash of it. */
    private fun file(id: String) = File(dir, sha256(id) + ".jpg")

    /** The doc screens read. Ids are hashed too, so an address on the tablet can't be guessed from an iCloud id. */
    fun doc(items: List<MacPhoto>): JsonArray = JsonArray(items.sortedByDescending { it.takenAt }.map { p ->
        buildJsonObject { put("id", sha256(p.id)); put("w", p.w); put("h", p.h); put("t", p.takenAt) }
    })

    companion object {
        /** The newest pictures only, so a big album cannot fill the tablet. */
        const val MOST = 500
        const val MAX_BYTES = 3 * 1024 * 1024
    }
}
