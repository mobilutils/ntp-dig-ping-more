package io.github.mobilutils.ntp_dig_ping_more.presets

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.Security
import java.security.UnrecoverableKeyException
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AEAD (`AES/GCM/NoPadding`, 256-bit key, 128-bit authentication tag) cipher used by
 * [PresetStore] to encrypt sensitive cURL preset header values at rest in
 * `filesDir/presets/personal.json` (and `.bak`).
 *
 * Production builds use non-exportable keys stored in `AndroidKeyStore`. Host-side JVM
 * unit tests (where `AndroidKeyStore` is unavailable) transparently fall back to a
 * process-scoped JCE `AES/GCM/NoPadding` key sharing the exact same envelope format.
 */
interface PresetHeaderCipher {
    fun encrypt(plaintext: String, aad: ByteArray = ByteArray(0)): String
    fun decrypt(ciphertext: String, aad: ByteArray = ByteArray(0)): String

    companion object {
        const val ENVELOPE_PREFIX = "v1:"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private const val MIN_IV_BYTES = 12
        private const val MAX_IV_BYTES = 16

        private val defaultInstance: PresetHeaderCipher by lazy {
            if (Security.getProvider(AndroidKeystoreHeaderCipher.ANDROID_KEYSTORE) != null) {
                AndroidKeystoreHeaderCipher()
            } else {
                AesGcmSecretKeyHeaderCipher(generateJvmSecretKey())
            }
        }

        fun default(): PresetHeaderCipher = defaultInstance

        /** Builds canonical Associated Authenticated Data binding ciphertext to [presetId] and [headerName]. */
        internal fun buildHeaderAad(presetId: String, headerName: String): ByteArray =
            "${presetId.trim()}\u0000${headerName.trim().lowercase(Locale.US)}".toByteArray(Charsets.UTF_8)

        internal fun generateJvmSecretKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(KEY_SIZE_BITS) }.generateKey()

        internal fun encryptWithKey(secretKey: SecretKey, plaintext: String, aad: ByteArray): String {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv ?: throw GeneralSecurityException("AES-GCM cipher did not produce an IV")
            if (iv.size !in MIN_IV_BYTES..MAX_IV_BYTES) {
                throw GeneralSecurityException("Unexpected AES-GCM IV length: ${iv.size}")
            }

            val payload = ByteArray(1 + iv.size + encrypted.size)
            payload[0] = iv.size.toByte()
            System.arraycopy(iv, 0, payload, 1, iv.size)
            System.arraycopy(encrypted, 0, payload, 1 + iv.size, encrypted.size)
            return ENVELOPE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
        }

        internal fun decryptWithKey(secretKey: SecretKey, ciphertext: String, aad: ByteArray): String {
            if (!ciphertext.startsWith(ENVELOPE_PREFIX)) {
                throw GeneralSecurityException("Unsupported encrypted header envelope")
            }
            val encoded = ciphertext.substring(ENVELOPE_PREFIX.length)
            val payload = try {
                Base64.getUrlDecoder().decode(encoded)
            } catch (e: IllegalArgumentException) {
                throw GeneralSecurityException("Invalid Base64 in encrypted header envelope", e)
            }
            if (payload.isEmpty()) {
                throw GeneralSecurityException("Empty encrypted header payload")
            }
            val ivLen = payload[0].toInt() and 0xFF
            if (ivLen !in MIN_IV_BYTES..MAX_IV_BYTES || payload.size < 1 + ivLen + GCM_TAG_BYTES) {
                throw GeneralSecurityException("Malformed encrypted header payload")
            }
            val iv = payload.copyOfRange(1, 1 + ivLen)
            val encrypted = payload.copyOfRange(1 + ivLen, payload.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            return String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }
    }
}

/**
 * Pure-JCE `AES/GCM/NoPadding` implementation backed by an in-memory [SecretKey].
 * Used for deterministic security unit tests and host-JVM fallback.
 */
internal class AesGcmSecretKeyHeaderCipher(
    private val secretKey: SecretKey,
) : PresetHeaderCipher {
    override fun encrypt(plaintext: String, aad: ByteArray): String =
        PresetHeaderCipher.encryptWithKey(secretKey, plaintext, aad)

    override fun decrypt(ciphertext: String, aad: ByteArray): String =
        PresetHeaderCipher.decryptWithKey(secretKey, ciphertext, aad)
}

/**
 * Hardware/OS-backed `AndroidKeyStore` `AES-256-GCM` implementation for Android API 26+.
 */
internal class AndroidKeystoreHeaderCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : PresetHeaderCipher {

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "ntp_dig_ping_more_preset_headers_v1"
        private val LOCK = Any()
    }

    override fun encrypt(plaintext: String, aad: ByteArray): String {
        return try {
            PresetHeaderCipher.encryptWithKey(getOrCreateSecretKey(), plaintext, aad)
        } catch (e: Exception) {
            if (e is UnrecoverableKeyException || e is InvalidKeyException) {
                val regenerated = regenerateSecretKey()
                PresetHeaderCipher.encryptWithKey(regenerated, plaintext, aad)
            } else {
                throw e
            }
        }
    }

    override fun decrypt(ciphertext: String, aad: ByteArray): String {
        val key = getExistingSecretKey()
            ?: throw GeneralSecurityException("AndroidKeyStore key '$keyAlias' is missing")
        return PresetHeaderCipher.decryptWithKey(key, ciphertext, aad)
    }

    private fun getExistingSecretKey(): SecretKey? = synchronized(LOCK) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey = synchronized(LOCK) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = runCatching {
            (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey
        }.getOrNull()
        if (existing != null) return@synchronized existing
        generateKeyLocked(ks)
    }

    private fun regenerateSecretKey(): SecretKey = synchronized(LOCK) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        runCatching {
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
        generateKeyLocked(ks)
    }

    private fun generateKeyLocked(ks: KeyStore): SecretKey {
        if (ks.containsAlias(keyAlias)) {
            runCatching { ks.deleteEntry(keyAlias) }
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
