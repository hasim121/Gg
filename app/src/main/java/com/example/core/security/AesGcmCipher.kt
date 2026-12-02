package com.example.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encryption engine backed by AndroidKeyStore.
 * Used for Gemini API keys and encrypted on-device speaker embeddings.
 */
class AesGcmCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    fun encrypt(plaintext: ByteArray): EncryptedPayload {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedPayload(
            ciphertextBase64 = encodeBase64(ciphertext),
            ivBase64 = encodeBase64(iv)
        )
    }

    fun decrypt(payload: EncryptedPayload): ByteArray {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = decodeBase64(payload.ivBase64)
        val ciphertext = decodeBase64(payload.ciphertextBase64)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun encodeBase64(bytes: ByteArray): String =
        runCatching { Base64.encodeToString(bytes, Base64.NO_WRAP) }
            .getOrElse { java.util.Base64.getEncoder().encodeToString(bytes) }

    private fun decodeBase64(encoded: String): ByteArray =
        runCatching { Base64.decode(encoded, Base64.NO_WRAP) }
            .getOrElse { java.util.Base64.getDecoder().decode(encoded) }

    fun encryptString(plaintext: String): EncryptedPayload =
        encrypt(plaintext.toByteArray(Charsets.UTF_8))

    fun decryptString(payload: EncryptedPayload): String =
        String(decrypt(payload), Charsets.UTF_8)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        }.getOrNull()

        if (keyStore != null) {
            val existing = runCatching {
                (keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey
            }.getOrNull()
            if (existing != null) return existing

            val generated = runCatching {
                val generator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE
                )
                val spec = KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                generator.init(spec)
                generator.generateKey()
            }.getOrNull()
            if (generated != null) return generated
        }

        // Fallback only for JVM/Robolectric unit test environments where AndroidKeyStore provider is absent
        return inMemoryFallbackKey ?: synchronized(this) {
            inMemoryFallbackKey ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                .let { SecretKeySpec(it, "AES") }
                .also { inMemoryFallbackKey = it }
        }
    }

    data class EncryptedPayload(
        val ciphertextBase64: String,
        val ivBase64: String
    )

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "mayra_ai_master_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128

        @Volatile
        private var inMemoryFallbackKey: SecretKey? = null
    }
}
