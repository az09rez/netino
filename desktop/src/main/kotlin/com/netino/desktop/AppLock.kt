package com.netino.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * App lock, the phone's fingerprint lock on a computer: a password asked when Netino's window opens and after it was
 * away (hidden or minimised) for [AWAY_MS]. Only a salted PBKDF2 hash is kept. The connection isn't touched: the tray
 * still connects and disconnects.
 */
object AppLock {
    const val MIN_LENGTH = 4
    const val AWAY_MS = 15_000L
    private const val ROUNDS = 150_000

    private val _enabled = MutableStateFlow(Prefs.lockHash.isNotEmpty())
    val enabled: StateFlow<Boolean> = _enabled
    private val _locked = MutableStateFlow(_enabled.value)
    val locked: StateFlow<Boolean> = _locked
    @Volatile private var misses = 0
    @Volatile private var waitUntil = 0L

    fun hash(password: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }): String {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return Base64.getEncoder().run { encodeToString(salt) + ":" + encodeToString(key) }
    }

    fun check(password: String, stored: String): Boolean = runCatching {
        val salt = Base64.getDecoder().decode(stored.substringBefore(':'))
        MessageDigest.isEqual(hash(password, salt).toByteArray(), stored.toByteArray())
    }.getOrDefault(false)

    fun set(password: String) { Prefs.lockHash = hash(password); _enabled.value = true; _locked.value = false }

    /** Turns the lock off (after the password was checked, or everything was erased). */
    fun clear() { Prefs.lockHash = ""; _enabled.value = false; _locked.value = false; misses = 0; waitUntil = 0 }

    /** Seconds until another try is allowed (after five wrong ones, half a minute). */
    fun waitSeconds(): Long = ((waitUntil - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)

    /** Right password: unlocks. Takes a moment (that is the point of PBKDF2): not on the UI thread. */
    fun verify(password: String): Boolean {
        if (waitSeconds() > 0) return false
        val ok = check(password, Prefs.lockHash)
        if (ok) { misses = 0; _locked.value = false }
        else if (++misses >= 5) { misses = 0; waitUntil = System.currentTimeMillis() + 30_000 }
        return ok
    }

    /** The window was out of sight for [AWAY_MS]. */
    fun lock() { if (_enabled.value) _locked.value = true }
}
