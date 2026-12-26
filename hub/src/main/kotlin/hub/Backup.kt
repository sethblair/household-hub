package hub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected backups: AES-256-GCM with a key made by PBKDF2.
 * They hold household documents only. Paired devices and provider keys are left out on purpose.
 */
object Backup {
    private val MAGIC = "HUBBK1".toByteArray()
    private const val ROUNDS = 600_000
    const val MIN_PASSWORD = 12

    fun seal(docs: Map<String, JsonElement>, password: String): ByteArray {
        require(password.length >= MIN_PASSWORD) { "password too short" }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val c = cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
        return MAGIC + salt + iv + c.doFinal(JsonObject(docs).toString().toByteArray())
    }

    /** Returns null if the password is wrong or the file has been changed. */
    fun open(file: ByteArray, password: String): Map<String, JsonElement>? {
        if (file.size < MAGIC.size + 28 + 16) return null
        val b = ByteBuffer.wrap(file)
        val magic = ByteArray(MAGIC.size).also(b::get)
        if (!magic.contentEquals(MAGIC)) return null
        val salt = ByteArray(16).also(b::get)
        val iv = ByteArray(12).also(b::get)
        val body = ByteArray(b.remaining()).also(b::get)
        return try {
            val text = String(cipher(Cipher.DECRYPT_MODE, password, salt, iv).doFinal(body))
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: AEADBadTagException) { null }
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(MAGIC)
        }
    }
}
