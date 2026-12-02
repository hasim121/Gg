package com.example.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.secureKeyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mayra_secure_api_keys"
)

@Serializable
data class StoredApiKeyRecord(
    val id: String,
    val label: String,
    val ciphertextBase64: String,
    val ivBase64: String,
    val maskedPreview: String,
    val createdAtMillis: Long,
    val lastAuthStatus: String = "Not tested",
    val lastModelCount: Int = 0
)

data class ApiKeySummary(
    val id: String,
    val label: String,
    val maskedPreview: String,
    val createdAtMillis: Long,
    val lastAuthStatus: String,
    val lastModelCount: Int,
    val isActive: Boolean
)

interface ApiKeyProvider {
    suspend fun getActiveApiKey(): String?
    suspend fun getSelectedModel(): String
}

/**
 * Encrypted storage for one or more user-managed Gemini API keys.
 * Treats keys as opaque credentials: trims only leading/trailing whitespace,
 * imposes no arbitrary length or character-class restrictions, and never logs keys.
 */
class SecureApiKeyStore(
    private val context: Context,
    private val cipher: AesGcmCipher = AesGcmCipher("mayra_gemini_api_key_v2")
) : ApiKeyProvider {
    private val json = Json { ignoreUnknownKeys = true }

    private val recordsKey = stringPreferencesKey("encrypted_api_key_records_json")
    private val activeKeyIdKey = stringPreferencesKey("active_api_key_id")
    private val selectedModelKey = stringPreferencesKey("selected_gemini_model_id")

    val apiKeysFlow: Flow<List<ApiKeySummary>> = context.secureKeyDataStore.data.map { prefs ->
        val activeId = prefs[activeKeyIdKey]
        decodeRecords(prefs[recordsKey]).map { record ->
            ApiKeySummary(
                id = record.id,
                label = record.label,
                maskedPreview = record.maskedPreview,
                createdAtMillis = record.createdAtMillis,
                lastAuthStatus = record.lastAuthStatus,
                lastModelCount = record.lastModelCount,
                isActive = record.id == activeId
            )
        }
    }

    val activeKeyIdFlow: Flow<String?> = context.secureKeyDataStore.data.map { prefs ->
        prefs[activeKeyIdKey]
    }

    val selectedModelFlow: Flow<String> = context.secureKeyDataStore.data.map { prefs ->
        prefs[selectedModelKey]?.takeIf { it.isNotBlank() } ?: DEFAULT_GEMINI_MODEL
    }

    suspend fun saveNewKey(label: String, rawApiKey: String, makeActive: Boolean = true): Result<ApiKeySummary> {
        val normalized = normalizeCredential(rawApiKey)
            ?: return Result.failure(IllegalArgumentException("API key cannot be empty."))
        val safeLabel = label.trim().ifBlank { "Gemini Key" }
        val payload = runCatching { cipher.encryptString(normalized) }.getOrElse {
            return Result.failure(IllegalStateException("Unable to encrypt key with Android Keystore: ${it.message}"))
        }
        val newId = UUID.randomUUID().toString()
        val newRecord = StoredApiKeyRecord(
            id = newId,
            label = safeLabel,
            ciphertextBase64 = payload.ciphertextBase64,
            ivBase64 = payload.ivBase64,
            maskedPreview = maskCredential(normalized),
            createdAtMillis = System.currentTimeMillis()
        )
        context.secureKeyDataStore.edit { prefs ->
            val current = decodeRecords(prefs[recordsKey]).toMutableList()
            current.add(0, newRecord)
            prefs[recordsKey] = json.encodeToString(current)
            if (makeActive || prefs[activeKeyIdKey].isNullOrBlank()) {
                prefs[activeKeyIdKey] = newId
            }
        }
        return Result.success(
            ApiKeySummary(
                id = newRecord.id,
                label = newRecord.label,
                maskedPreview = newRecord.maskedPreview,
                createdAtMillis = newRecord.createdAtMillis,
                lastAuthStatus = newRecord.lastAuthStatus,
                lastModelCount = newRecord.lastModelCount,
                isActive = makeActive
            )
        )
    }

    suspend fun updateOrReplaceKey(id: String, newLabel: String?, newRawApiKey: String?): Result<Unit> {
        val normalizedKey = if (newRawApiKey != null) {
            normalizeCredential(newRawApiKey)
                ?: return Result.failure(IllegalArgumentException("Replacement API key cannot be empty."))
        } else null

        var found = false
        context.secureKeyDataStore.edit { prefs ->
            val current = decodeRecords(prefs[recordsKey]).map { record ->
                if (record.id == id) {
                    found = true
                    val updatedPayload = if (normalizedKey != null) {
                        cipher.encryptString(normalizedKey)
                    } else null
                    record.copy(
                        label = newLabel?.trim()?.takeIf { it.isNotBlank() } ?: record.label,
                        ciphertextBase64 = updatedPayload?.ciphertextBase64 ?: record.ciphertextBase64,
                        ivBase64 = updatedPayload?.ivBase64 ?: record.ivBase64,
                        maskedPreview = normalizedKey?.let(::maskCredential) ?: record.maskedPreview,
                        lastAuthStatus = if (normalizedKey != null) "Updated (re-test recommended)" else record.lastAuthStatus
                    )
                } else record
            }
            prefs[recordsKey] = json.encodeToString(current)
        }
        return if (found) Result.success(Unit)
        else Result.failure(NoSuchElementException("API key entry not found."))
    }

    suspend fun deleteKey(id: String) {
        context.secureKeyDataStore.edit { prefs ->
            val remaining = decodeRecords(prefs[recordsKey]).filterNot { it.id == id }
            prefs[recordsKey] = json.encodeToString(remaining)
            if (prefs[activeKeyIdKey] == id) {
                val nextId = remaining.firstOrNull()?.id
                if (nextId != null) prefs[activeKeyIdKey] = nextId
                else prefs.remove(activeKeyIdKey)
            }
        }
    }

    suspend fun setActiveKey(id: String) {
        context.secureKeyDataStore.edit { prefs ->
            val exists = decodeRecords(prefs[recordsKey]).any { it.id == id }
            if (exists) {
                prefs[activeKeyIdKey] = id
            }
        }
    }

    suspend fun updateVerificationStatus(id: String, statusMessage: String, modelCount: Int) {
        context.secureKeyDataStore.edit { prefs ->
            val updated = decodeRecords(prefs[recordsKey]).map { record ->
                if (record.id == id) {
                    record.copy(lastAuthStatus = statusMessage, lastModelCount = modelCount)
                } else record
            }
            prefs[recordsKey] = json.encodeToString(updated)
        }
    }

    override suspend fun getActiveApiKey(): String? {
        val prefs = context.secureKeyDataStore.data.first()
        val records = decodeRecords(prefs[recordsKey])
        if (records.isEmpty()) return null
        val activeId = prefs[activeKeyIdKey]
        val target = records.firstOrNull { it.id == activeId } ?: records.first()
        return decryptRecord(target)
    }

    suspend fun getApiKeyById(id: String): String? {
        val prefs = context.secureKeyDataStore.data.first()
        val target = decodeRecords(prefs[recordsKey]).firstOrNull { it.id == id } ?: return null
        return decryptRecord(target)
    }

    suspend fun setSelectedModel(modelId: String) {
        val clean = modelId.trim().removePrefix("models/")
        if (clean.isNotBlank()) {
            context.secureKeyDataStore.edit { prefs ->
                prefs[selectedModelKey] = clean
            }
        }
    }

    override suspend fun getSelectedModel(): String = selectedModelFlow.first()

    private fun decryptRecord(record: StoredApiKeyRecord): String? {
        return runCatching {
            cipher.decryptString(
                AesGcmCipher.EncryptedPayload(
                    ciphertextBase64 = record.ciphertextBase64,
                    ivBase64 = record.ivBase64
                )
            )
        }.getOrNull()
    }

    private fun decodeRecords(raw: String?): List<StoredApiKeyRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<StoredApiKeyRecord>>(raw) }
            .getOrDefault(emptyList())
    }

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"

        fun normalizeCredential(raw: String?): String? {
            val trimmed = raw?.trim() ?: return null
            return trimmed.ifEmpty { null }
        }

        fun maskCredential(credential: String): String {
            val clean = credential.trim()
            return if (clean.length <= 4) {
                "••••"
            } else {
                "••••••••••••${clean.takeLast(4)}"
            }
        }
    }
}
