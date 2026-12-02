package se.andynet.skyapp.data

import java.security.SecureRandom
import java.util.Base64

/** Sync keys: what sky-alert accepts, and how the app makes them. */
object SyncKeys {
    private val VALID = Regex("^[A-Za-z0-9_-]{22,128}$")

    /** 128 random bits, base64url without padding: 22 characters. */
    fun generate(): String {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }

    fun isValid(key: String) = VALID.matches(key.trim())
}
