package hub

import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.security.SecureRandom

internal val random = SecureRandom()

internal fun randomToken(bytes: Int = 32): String =
    ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

internal fun sha256(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * One-time codes that let a new browser in. A code works once, lasts ten minutes,
 * and is thrown away after five wrong guesses.
 */
class Pairing(private val store: Store, private val now: () -> Long = System::currentTimeMillis) {
    private var code: String? = null
    private var expires = 0L
    private var misses = 0

    @Synchronized fun newCode(): String {
        val c = "%08d".format(random.nextInt(100_000_000))
        code = c; expires = now() + LIFETIME_MS; misses = 0
        return c
    }

    /** Returns the new device's token, or null if the code is wrong or no longer valid. */
    @Synchronized fun redeem(given: String, name: String, kind: String = "screen"): Pair<Device, String>? {
        val c = code ?: return null
        if (now() > expires) { code = null; return null }
        if (!MessageDigest.isEqual(c.toByteArray(), given.filter(Char::isDigit).toByteArray())) {
            if (++misses >= MAX_MISSES) code = null
            return null
        }
        code = null
        return trust(name, kind)
    }

    /** Lets a screen in without a code. Only for the app that runs the hub itself. */
    fun trust(name: String, kind: String = "screen"): Pair<Device, String> {
        val token = randomToken()
        val d = Device(randomToken(6), name.trim().take(40).ifEmpty { "Browser" }, sha256(token), now(), kind)
        store.addDevice(d)
        return d to token
    }

    /**
     * For the screen of the app that runs the hub. Returns a new token when [token] is not good any more. The screen stays the
     * same device then, with its own settings, instead of becoming one more in the list.
     */
    @Synchronized fun own(token: String?, name: String): String? {
        deviceFor(token)?.let { if (ownId() != it.id) keepOwn(it.id); return null }
        val old = store.devices().firstOrNull { it.id == ownId() }
        if (old == null) return trust(name).let { (d, fresh) -> keepOwn(d.id); fresh }
        return randomToken().also { store.renewDevice(old.id, sha256(it)) }
    }
    private fun ownId() = store.local(OWN)?.get("id")?.jsonPrimitive?.content
    private fun keepOwn(id: String) = store.saveLocal(OWN, buildJsonObject { put("id", id) })

    fun deviceFor(token: String?): Device? {
        val h = sha256(token ?: return null).toByteArray()
        return store.devices().firstOrNull { MessageDigest.isEqual(it.tokenHash.toByteArray(), h) }
    }

    companion object {
        const val LIFETIME_MS = 10 * 60 * 1000L
        private const val OWN = "own"
        const val MAX_MISSES = 5
    }
}
