package com.gomusicdl.android.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.gomusicdl.android.model.MusicSource
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure AES-256-GCM authenticated encryption codec (`enc:v1:<base64(ivLen[1] + iv + ciphertextAndTag)>`).
 * Usable both with hardware-backed AndroidKeyStore keys (where Cipher generates the random IV)
 * and standard JCE SecretKeys in JVM unit tests.
 */
internal object AesGcmCodec {

    const val TOKEN_PREFIX = "enc:v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val DEFAULT_IV_BYTES = 12

    fun isEncryptedToken(raw: String?): Boolean {
        return !raw.isNullOrBlank() && raw.startsWith(TOKEN_PREFIX)
    }

    fun generateJvmTestKey(): SecretKey {
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256, SecureRandom())
        return kg.generateKey()
    }

    fun encryptToToken(
        plainText: String,
        secretKey: SecretKey,
        aad: ByteArray? = null,
    ): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Let the provider (especially AndroidKeyStore) generate a fresh cryptographic random IV
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val iv = cipher.iv
        require(iv != null && iv.size in 12..16) { "Invalid GCM IV length" }
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

        val packed = ByteBuffer.allocate(1 + iv.size + cipherBytes.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(cipherBytes)
            .array()

        return TOKEN_PREFIX + Base64.getEncoder().encodeToString(packed)
    }

    fun decryptFromToken(
        token: String,
        secretKey: SecretKey,
        aad: ByteArray? = null,
    ): String? {
        if (token.isBlank()) return ""
        if (!token.startsWith(TOKEN_PREFIX)) return null
        return runCatching {
            val encoded = token.removePrefix(TOKEN_PREFIX).trim()
            val packed = Base64.getDecoder().decode(encoded)
            if (packed.size < 1 + DEFAULT_IV_BYTES + (GCM_TAG_BITS / 8)) return null
            val ivLen = packed[0].toInt() and 0xFF
            if (ivLen !in 12..16 || packed.size <= 1 + ivLen) return null
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val cipherBytes = packed.copyOfRange(1 + ivLen, packed.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (aad != null && aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()
    }
}

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM vault for platform login Cookies,
 * WebDAV password, and third-party signer tokens.
 *
 * Automatically migrates and scrubs legacy plaintext values from `go_music_dl_cookies`
 * and `go_music_dl_prefs` on first initialization.
 */
class CredentialVault(
    context: Context,
    legacyCookiePrefs: SharedPreferences,
    legacyAppPrefs: SharedPreferences,
) {

    private val vaultPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(VAULT_PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    init {
        migrateLegacyPlaintextIfNeeded(legacyCookiePrefs, legacyAppPrefs)
    }

    private fun getOrCreateMasterKey(forceRecreate: Boolean = false): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (forceRecreate) {
            runCatching { ks.deleteEntry(MASTER_KEY_ALIAS) }
        } else {
            val existing = runCatching {
                (ks.getEntry(MASTER_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            }.getOrNull()
            if (existing != null) return existing
        }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encryptValueLocked(logicalKey: String, plainValue: String): String {
        val aad = logicalKey.toByteArray(Charsets.UTF_8)
        return try {
            AesGcmCodec.encryptToToken(plainValue, getOrCreateMasterKey(forceRecreate = false), aad)
        } catch (e: Exception) {
            DiagnosticLogger.warn("CredentialVault", "Keystore key invalidated during encrypt; regenerating key", e)
            vaultPrefs.edit().clear().apply()
            AesGcmCodec.encryptToToken(plainValue, getOrCreateMasterKey(forceRecreate = true), aad)
        }
    }

    private fun decryptValueLocked(logicalKey: String, token: String): String {
        if (token.isBlank()) return ""
        val aad = logicalKey.toByteArray(Charsets.UTF_8)
        val key = runCatching { getOrCreateMasterKey(forceRecreate = false) }.getOrNull() ?: return ""
        val plain = AesGcmCodec.decryptFromToken(token, key, aad)
        if (plain == null) {
            DiagnosticLogger.warn("CredentialVault", "Failed to decrypt entry '$logicalKey'; removing stale ciphertext")
            vaultPrefs.edit().remove(logicalKey).apply()
            return ""
        }
        return plain
    }

    private fun migrateLegacyPlaintextIfNeeded(
        legacyCookiePrefs: SharedPreferences,
        legacyAppPrefs: SharedPreferences,
    ) {
        synchronized(lock) {
            var migratedCount = 0
            val vaultEditor = vaultPrefs.edit()
            val cookieEditor = legacyCookiePrefs.edit()
            var cookiePrefsDirty = false

            // 1. Migrate all legacy plaintext platform cookies
            legacyCookiePrefs.all.forEach { (srcId, rawVal) ->
                val plain = (rawVal as? String)?.trim().orEmpty()
                if (plain.isNotEmpty()) {
                    val vaultKey = cookieKey(srcId)
                    if (!vaultPrefs.contains(vaultKey)) {
                        runCatching {
                            vaultEditor.putString(vaultKey, encryptValueLocked(vaultKey, plain))
                            migratedCount++
                        }
                    }
                }
                cookieEditor.remove(srcId)
                cookiePrefsDirty = true
            }

            // 2. Migrate legacy plaintext WebDAV password & Soda signer token from app prefs
            val appEditor = legacyAppPrefs.edit()
            var appPrefsDirty = false

            val legacyWebDavPass = legacyAppPrefs.getString(LEGACY_PREF_WEBDAV_PASS, null)?.trim().orEmpty()
            if (legacyWebDavPass.isNotEmpty()) {
                if (!vaultPrefs.contains(KEY_WEBDAV_PASSWORD)) {
                    runCatching {
                        vaultEditor.putString(KEY_WEBDAV_PASSWORD, encryptValueLocked(KEY_WEBDAV_PASSWORD, legacyWebDavPass))
                        migratedCount++
                    }
                }
                appEditor.remove(LEGACY_PREF_WEBDAV_PASS)
                appPrefsDirty = true
            } else if (legacyAppPrefs.contains(LEGACY_PREF_WEBDAV_PASS)) {
                appEditor.remove(LEGACY_PREF_WEBDAV_PASS)
                appPrefsDirty = true
            }

            val legacySodaToken = legacyAppPrefs.getString(LEGACY_PREF_SODA_TOKEN, null)?.trim().orEmpty()
            if (legacySodaToken.isNotEmpty()) {
                if (!vaultPrefs.contains(KEY_SODA_SIGNER_TOKEN)) {
                    runCatching {
                        vaultEditor.putString(KEY_SODA_SIGNER_TOKEN, encryptValueLocked(KEY_SODA_SIGNER_TOKEN, legacySodaToken))
                        migratedCount++
                    }
                }
                appEditor.remove(LEGACY_PREF_SODA_TOKEN)
                appPrefsDirty = true
            } else if (legacyAppPrefs.contains(LEGACY_PREF_SODA_TOKEN)) {
                appEditor.remove(LEGACY_PREF_SODA_TOKEN)
                appPrefsDirty = true
            }

            vaultEditor.apply()
            if (cookiePrefsDirty) cookieEditor.apply()
            if (appPrefsDirty) appEditor.apply()

            if (migratedCount > 0) {
                DiagnosticLogger.info(
                    "CredentialVault",
                    "Migrated $migratedCount legacy plaintext credential(s) to AndroidKeyStore AES-256-GCM",
                )
            }
        }
    }

    fun loadAllCookies(): Map<String, String> = synchronized(lock) {
        val out = linkedMapOf<String, String>()
        MusicSource.onlineSources.forEach { src ->
            val k = cookieKey(src.id)
            val token = vaultPrefs.getString(k, null).orEmpty()
            if (token.isNotBlank()) {
                val plain = decryptValueLocked(k, token).trim()
                if (plain.isNotEmpty()) {
                    out[src.id] = plain
                }
            }
        }
        out
    }

    fun setCookie(sourceId: String, cookie: String) = synchronized(lock) {
        val cleaned = cookie.trim()
        val k = cookieKey(sourceId)
        if (cleaned.isEmpty()) {
            vaultPrefs.edit().remove(k).apply()
        } else {
            val enc = encryptValueLocked(k, cleaned)
            vaultPrefs.edit().putString(k, enc).apply()
        }
    }

    fun setCookiesBatch(cookies: Map<String, String>) = synchronized(lock) {
        val editor = vaultPrefs.edit()
        cookies.forEach { (sourceId, cookie) ->
            val cleaned = cookie.trim()
            val k = cookieKey(sourceId)
            if (cleaned.isEmpty()) {
                editor.remove(k)
            } else {
                editor.putString(k, encryptValueLocked(k, cleaned))
            }
        }
        editor.apply()
    }

    fun getSecret(secretKey: String): String = synchronized(lock) {
        val token = vaultPrefs.getString(secretKey, null).orEmpty()
        if (token.isBlank()) "" else decryptValueLocked(secretKey, token)
    }

    fun setSecret(secretKey: String, plainValue: String) = synchronized(lock) {
        val cleaned = plainValue.trim()
        if (cleaned.isEmpty()) {
            vaultPrefs.edit().remove(secretKey).apply()
        } else {
            vaultPrefs.edit().putString(secretKey, encryptValueLocked(secretKey, cleaned)).apply()
        }
    }

    private fun cookieKey(sourceId: String): String = "cookie_$sourceId"

    companion object {
        const val VAULT_PREFS_NAME = "go_music_dl_secure_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "gomusicdl_credential_master_v1"

        const val KEY_WEBDAV_PASSWORD = "secret_webdav_password"
        const val KEY_SODA_SIGNER_TOKEN = "secret_soda_signer_token"

        private const val LEGACY_PREF_WEBDAV_PASS = "webdav_pass"
        private const val LEGACY_PREF_SODA_TOKEN = "soda_signer_token"
    }
}
