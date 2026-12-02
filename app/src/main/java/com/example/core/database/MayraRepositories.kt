package com.example.core.database

import kotlinx.coroutines.flow.Flow

class ConversationRepository(private val dao: ConversationDao) {
    val conversations: Flow<List<ConversationEntity>> = dao.observeConversations()

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        dao.observeMessages(conversationId)

    suspend fun getMessagesOnce(conversationId: Long): List<MessageEntity> =
        dao.getMessagesOnce(conversationId)

    suspend fun createConversation(title: String = "MAYRA Session"): Long {
        val now = System.currentTimeMillis()
        return dao.insertConversation(ConversationEntity(title = title, createdAt = now, updatedAt = now))
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        modelUsed: String = "",
        isVoiceInput: Boolean = false
    ): Long {
        val estimate = (content.length / 4).coerceAtLeast(1)
        val id = dao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                modelUsed = modelUsed,
                tokenEstimate = estimate,
                isVoiceInput = isVoiceInput
            )
        )
        if (role == "user") {
            val snippet = content.trim().take(36).ifBlank { "MAYRA Session" }
            dao.updateConversationMeta(conversationId, snippet, System.currentTimeMillis())
        }
        return id
    }

    suspend fun clearMessages(conversationId: Long) = dao.clearConversationMessages(conversationId)

    suspend fun deleteConversation(conversationId: Long) = dao.deleteConversation(conversationId)
}

class AuditLogRepository(private val dao: AuditLogDao) {
    val recentLogs: Flow<List<AuditLogEntity>> = dao.observeRecentLogs(200)

    suspend fun log(category: String, action: String, detail: String, outcome: String) {
        val sanitizedDetail = sanitizeSensitiveStrings(detail)
        dao.insertLog(
            AuditLogEntity(
                category = category,
                action = action,
                detail = sanitizedDetail,
                outcome = outcome
            )
        )
    }

    suspend fun clearAll() = dao.clearAll()

    companion object {
        private val KEY_LIKE_PATTERN = Regex("""AIza[0-9A-Za-z\-_]{10,}""")
        private val OTP_PATTERN = Regex("""(?i)(otp|pin|password|token|secret)\s*[:=]\s*\S+""")

        fun sanitizeSensitiveStrings(input: String): String {
            return input
                .replace(KEY_LIKE_PATTERN, "[REDACTED_KEY]")
                .replace(OTP_PATTERN, "$1=[REDACTED]")
        }
    }
}

class CodingWorkspaceRepository(private val dao: CodingFileDao) {
    val allFiles: Flow<List<CodingFileEntity>> = dao.observeAllFiles()

    suspend fun getProjectFiles(projectName: String): List<CodingFileEntity> =
        dao.getProjectFiles(projectName)

    suspend fun saveFile(file: CodingFileEntity): Long =
        dao.upsertFile(file.copy(updatedAt = System.currentTimeMillis()))

    suspend fun deleteFile(id: Long) = dao.deleteFile(id)

    suspend fun deleteProject(projectName: String) = dao.deleteProject(projectName)
}
