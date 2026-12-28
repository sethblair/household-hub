package hub

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission.*
import java.nio.file.attribute.PosixFilePermissions
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Locks secrets on a computer, which has no Android keystore. The key is 32 random bytes in a file of its own, outside the
 * data folder, so a copy or a backup of the data alone does not give them away. Someone who can read both can read them.
 */
class FileVault(file: File) : Vault {
    private val key: SecretKeySpec

    init {
        if (!file.exists()) {
            val mine = PosixFilePermissions.asFileAttribute(setOf(OWNER_READ, OWNER_WRITE))
            file.absoluteFile.parentFile.mkdirs()
            Files.createFile(file.toPath(), mine)
            file.writeBytes(ByteArray(SIZE).also(random::nextBytes))
        }
        val open = Files.getPosixFilePermissions(file.toPath())
        require(open.none { it in listOf(OTHERS_READ, OTHERS_WRITE, OTHERS_EXECUTE, GROUP_WRITE) }) { "Other users can read or change the key file $file. Run: chmod 600 $file" }
        val bytes = file.readBytes()
        require(bytes.size == SIZE) { "The key file $file is damaged. It should be $SIZE bytes." }
        key = SecretKeySpec(bytes, "AES")
    }

    override fun lock(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV).also(random::nextBytes)
        return iv + Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }.doFinal(plain)
    }

    override fun unlock(locked: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, locked, 0, IV)) }.doFinal(locked, IV, locked.size - IV)

    private companion object { const val SIZE = 32; const val IV = 12 }
}
