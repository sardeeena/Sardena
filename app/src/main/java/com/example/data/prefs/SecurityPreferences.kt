package com.example.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

private val Context.sardenaDataStore by preferencesDataStore(name = "sardena_ops_prefs")

class SecurityPreferences(private val context: Context) {

    companion object {
        private val KEY_DARK_THEME = booleanPreferencesKey("dark_theme")
        private val KEY_SESSION_LOCK_ENABLED = booleanPreferencesKey("session_lock_enabled")
        private val KEY_AUTO_EXECUTE = booleanPreferencesKey("auto_execute_tasks")
        private val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        private val KEY_FAILED_UNLOCK_ATTEMPTS = intPreferencesKey("failed_unlock_attempts")
        private val KEY_LOCKOUT_UNTIL_MS = longPreferencesKey("lockout_until_ms")
        private val KEY_SESSION_TIMEOUT_MIN = intPreferencesKey("session_timeout_minutes")
        private val KEY_LAST_BACKGROUNDED_MS = longPreferencesKey("last_backgrounded_ms")
        private val KEY_SECRET_PREFIX = "enc_secret_"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "sardena_ops_master_secret_key"
        private const val PBKDF2_ITERATIONS = 120_000
        const val DEFAULT_SESSION_TIMEOUT_MINUTES = 5
        const val FREE_ATTEMPTS_BEFORE_LOCKOUT = 3
        const val MAX_LOCKOUT_MS = 15L * 60L * 1000L // 15 minutes max delay

        /**
         * Progressive lockout backoff persisted across restarts:
         * - Attempts 1..3: 0 ms
         * - Attempt 4: 5 s
         * - Attempt 5: 15 s
         * - Attempt 6: 30 s
         * - Attempt 7: 60 s
         * - Attempt 8: 5 min
         * - Attempt 9+: 15 min
         */
        fun computeLockoutDurationMs(failedAttempts: Int): Long = when {
            failedAttempts <= FREE_ATTEMPTS_BEFORE_LOCKOUT -> 0L
            failedAttempts == 4 -> 5_000L
            failedAttempts == 5 -> 15_000L
            failedAttempts == 6 -> 30_000L
            failedAttempts == 7 -> 60_000L
            failedAttempts == 8 -> 5L * 60L * 1000L
            else -> MAX_LOCKOUT_MS
        }
    }

    data class LockoutSnapshot(
        val failedAttempts: Int,
        val lockoutUntilMs: Long
    ) {
        fun remainingLockoutMs(nowMs: Long = System.currentTimeMillis()): Long =
            (lockoutUntilMs - nowMs).coerceAtLeast(0L)

        fun isLockedOut(nowMs: Long = System.currentTimeMillis()): Boolean =
            remainingLockoutMs(nowMs) > 0L
    }

    val isDarkTheme: Flow<Boolean> = context.sardenaDataStore.data.map { it[KEY_DARK_THEME] ?: true }
    val isSessionLockEnabled: Flow<Boolean> = context.sardenaDataStore.data.map { it[KEY_SESSION_LOCK_ENABLED] ?: true }
    val notificationsEnabled: Flow<Boolean> = context.sardenaDataStore.data.map { it[KEY_NOTIFICATIONS_ENABLED] ?: true }
    val sessionTimeoutMinutes: Flow<Int> = context.sardenaDataStore.data.map {
        it[KEY_SESSION_TIMEOUT_MIN] ?: DEFAULT_SESSION_TIMEOUT_MINUTES
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.sardenaDataStore.edit { it[KEY_DARK_THEME] = dark }
    }

    suspend fun setSessionLockEnabled(enabled: Boolean) {
        context.sardenaDataStore.edit { it[KEY_SESSION_LOCK_ENABLED] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.sardenaDataStore.edit { it[KEY_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setSessionTimeoutMinutes(minutes: Int) {
        context.sardenaDataStore.edit { it[KEY_SESSION_TIMEOUT_MIN] = minutes.coerceIn(0, 120) }
    }

    suspend fun recordBackgroundedAt(timestampMs: Long = System.currentTimeMillis()) {
        context.sardenaDataStore.edit { it[KEY_LAST_BACKGROUNDED_MS] = timestampMs }
    }

    suspend fun shouldLockOnResume(nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.sardenaDataStore.data.first()
        val lockEnabled = prefs[KEY_SESSION_LOCK_ENABLED] ?: true
        if (!lockEnabled) return false
        val timeoutMin = prefs[KEY_SESSION_TIMEOUT_MIN] ?: DEFAULT_SESSION_TIMEOUT_MINUTES
        if (timeoutMin <= 0) return false
        val lastBg = prefs[KEY_LAST_BACKGROUNDED_MS] ?: return false
        return (nowMs - lastBg) >= timeoutMin * 60_000L
    }

    suspend fun getLockoutSnapshot(): LockoutSnapshot {
        val prefs = context.sardenaDataStore.data.first()
        return LockoutSnapshot(
            failedAttempts = prefs[KEY_FAILED_UNLOCK_ATTEMPTS] ?: 0,
            lockoutUntilMs = prefs[KEY_LOCKOUT_UNTIL_MS] ?: 0L
        )
    }

    suspend fun recordFailedUnlockAttempt(nowMs: Long = System.currentTimeMillis()): LockoutSnapshot {
        var snapshot = LockoutSnapshot(0, 0L)
        context.sardenaDataStore.edit { prefs ->
            val nextAttempts = (prefs[KEY_FAILED_UNLOCK_ATTEMPTS] ?: 0) + 1
            val delayMs = computeLockoutDurationMs(nextAttempts)
            val until = if (delayMs > 0L) nowMs + delayMs else (prefs[KEY_LOCKOUT_UNTIL_MS] ?: 0L)
            prefs[KEY_FAILED_UNLOCK_ATTEMPTS] = nextAttempts
            prefs[KEY_LOCKOUT_UNTIL_MS] = until
            snapshot = LockoutSnapshot(nextAttempts, until)
        }
        return snapshot
    }

    suspend fun resetUnlockAttempts() {
        context.sardenaDataStore.edit { prefs ->
            prefs.remove(KEY_FAILED_UNLOCK_ATTEMPTS)
            prefs.remove(KEY_LOCKOUT_UNTIL_MS)
            prefs.remove(KEY_LAST_BACKGROUNDED_MS)
        }
    }

    suspend fun storeEncryptedSecret(alias: String, plaintext: String) {
        if (alias.isBlank()) return
        val key = stringPreferencesKey(KEY_SECRET_PREFIX + alias)
        context.sardenaDataStore.edit { prefs ->
            if (plaintext.isBlank()) {
                prefs.remove(key)
            } else {
                prefs[key] = encryptWithKeystore(plaintext)
            }
        }
    }

    suspend fun readEncryptedSecret(alias: String): String {
        if (alias.isBlank()) return ""
        val key = stringPreferencesKey(KEY_SECRET_PREFIX + alias)
        val stored = context.sardenaDataStore.data.first()[key] ?: return ""
        return runCatching { decryptWithKeystore(stored) }.getOrDefault("")
    }

    suspend fun hasSecret(alias: String): Boolean {
        if (alias.isBlank()) return false
        val key = stringPreferencesKey(KEY_SECRET_PREFIX + alias)
        return !context.sardenaDataStore.data.first()[key].isNullOrBlank()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptWithKeystore(plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    private fun decryptWithKeystore(encoded: String): String {
        val parts = encoded.split(":")
        if (parts.size != 2) return ""
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    fun generateSaltBase64(): String {
        val salt = ByteArray(24)
        SecureRandom().nextBytes(salt)
        return Base64.encodeToString(salt, Base64.NO_WRAP)
    }

    fun hashPasscode(passcode: String, saltBase64: String): String {
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val spec = PBEKeySpec(passcode.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        return Base64.encodeToString(derived, Base64.NO_WRAP)
    }

    fun verifyPasscode(passcode: String, storedHash: String, saltBase64: String): Boolean {
        if (passcode.isBlank() || storedHash.isBlank() || saltBase64.isBlank()) return false
        val candidate = hashPasscode(passcode, saltBase64)
        return MessageDigest.isEqual(
            candidate.toByteArray(Charsets.UTF_8),
            storedHash.toByteArray(Charsets.UTF_8)
        )
    }
}
