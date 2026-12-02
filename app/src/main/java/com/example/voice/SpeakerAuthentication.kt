package com.example.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.fragment.app.FragmentActivity
import com.example.core.security.AesGcmCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.sqrt

private val Context.voiceProfileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mayra_encrypted_voice_profiles"
)

@Serializable
data class EncryptedVoiceProfileRecord(
    val userId: String,
    val displayName: String,
    val ciphertextBase64: String,
    val ivBase64: String,
    val enrolledAtMillis: Long,
    val sampleCount: Int
)

data class SpeakerProfileSummary(
    val userId: String,
    val displayName: String,
    val enrolledAtMillis: Long,
    val sampleCount: Int
)

/**
 * Extracts compact on-device spectral/energy voice embeddings from PCM audio.
 */
class OnDeviceSpeakerEmbeddingExtractor {
    fun extractEmbedding(samples: FloatArray, dimensions: Int = 16): FloatArray {
        if (samples.isEmpty()) return FloatArray(dimensions)
        val vec = FloatArray(dimensions)
        val bucketSize = (samples.size / dimensions).coerceAtLeast(1)
        for (d in 0 until dimensions) {
            val start = d * bucketSize
            val end = minOf(samples.size, start + bucketSize)
            var energy = 0f
            for (i in start until end) {
                energy += samples[i] * samples[i]
            }
            vec[d] = sqrt((energy / (end - start).coerceAtLeast(1)).toDouble()).toFloat()
        }
        val norm = sqrt(vec.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
        for (i in vec.indices) vec[i] /= norm
        return vec
    }
}

class EncryptedVoiceProfileStore(
    private val context: Context,
    private val cipher: AesGcmCipher = AesGcmCipher("mayra_voice_profile_aes_gcm")
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val profileKey = stringPreferencesKey("encrypted_voice_profile")

    val profileFlow: Flow<SpeakerProfileSummary?> = context.voiceProfileDataStore.data.map { prefs ->
        val raw = prefs[profileKey] ?: return@map null
        val rec = runCatching { json.decodeFromString<EncryptedVoiceProfileRecord>(raw) }.getOrNull()
            ?: return@map null
        SpeakerProfileSummary(rec.userId, rec.displayName, rec.enrolledAtMillis, rec.sampleCount)
    }

    suspend fun saveProfile(displayName: String, embedding: FloatArray, sampleCount: Int) {
        val serialized = embedding.joinToString(",")
        val payload = cipher.encryptString(serialized)
        val record = EncryptedVoiceProfileRecord(
            userId = "primary_owner",
            displayName = displayName.trim().ifBlank { "Owner" },
            ciphertextBase64 = payload.ciphertextBase64,
            ivBase64 = payload.ivBase64,
            enrolledAtMillis = System.currentTimeMillis(),
            sampleCount = sampleCount
        )
        context.voiceProfileDataStore.edit { prefs ->
            prefs[profileKey] = json.encodeToString(record)
        }
    }

    suspend fun loadEmbedding(): FloatArray? {
        val raw = context.voiceProfileDataStore.data.first()[profileKey] ?: return null
        val rec = runCatching { json.decodeFromString<EncryptedVoiceProfileRecord>(raw) }.getOrNull()
            ?: return null
        val decrypted = runCatching {
            cipher.decryptString(AesGcmCipher.EncryptedPayload(rec.ciphertextBase64, rec.ivBase64))
        }.getOrNull() ?: return null
        return decrypted.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
    }

    suspend fun deleteProfile() {
        context.voiceProfileDataStore.edit { it.remove(profileKey) }
    }
}

class SpeakerEnrollmentCoordinator(
    private val extractor: OnDeviceSpeakerEmbeddingExtractor,
    private val store: EncryptedVoiceProfileStore
) {
    private val collectedSamples = mutableListOf<FloatArray>()

    fun addSample(pcmSamples: FloatArray): Int {
        collectedSamples.add(extractor.extractEmbedding(pcmSamples))
        return collectedSamples.size
    }

    suspend fun finalizeEnrollment(displayName: String): Result<SpeakerProfileSummary> {
        if (collectedSamples.isEmpty()) {
            return Result.failure(IllegalStateException("Record at least one voice sample first."))
        }
        val dims = collectedSamples.first().size
        val averaged = FloatArray(dims)
        for (sample in collectedSamples) {
            for (i in 0 until dims) averaged[i] += sample[i]
        }
        val norm = sqrt(averaged.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
        for (i in averaged.indices) averaged[i] /= norm

        val count = collectedSamples.size
        store.saveProfile(displayName, averaged, count)
        collectedSamples.clear()
        return Result.success(
            SpeakerProfileSummary("primary_owner", displayName.ifBlank { "Owner" }, System.currentTimeMillis(), count)
        )
    }

    fun resetSession() {
        collectedSamples.clear()
    }
}

class SpeakerVerificationEngine(
    private val context: Context,
    private val extractor: OnDeviceSpeakerEmbeddingExtractor,
    private val store: EncryptedVoiceProfileStore
) {
    suspend fun verifySpeaker(pcmSamples: FloatArray): Pair<Boolean, Float> {
        val enrolled = store.loadEmbedding() ?: return false to 0f
        val candidate = extractor.extractEmbedding(pcmSamples, enrolled.size)
        var dot = 0f
        for (i in enrolled.indices) dot += enrolled[i] * candidate[i]
        return (dot >= 0.78f) to dot
    }

    fun isBiometricAvailable(): Boolean {
        val mgr = BiometricManager.from(context)
        return mgr.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Sensitive actions always require biometric/device credential confirmation;
     * voice recognition alone never authorizes sensitive device actions.
     */
    fun promptBiometricAuthorization(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onAuthorized: () -> Unit,
        onDenied: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onAuthorized()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onDenied(errString.toString())
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(info)
    }
}
