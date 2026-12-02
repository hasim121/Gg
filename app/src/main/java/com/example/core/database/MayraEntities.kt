package com.example.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String, // "user", "model", "tool", "system"
    val content: String,
    val modelUsed: String = "",
    val tokenEstimate: Int = 0,
    val isVoiceInput: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String, // "TOOL", "SHIZUKU", "ROOT", "SCREEN", "AUTH", "DIAGNOSTIC"
    val action: String,
    val detail: String,
    val outcome: String, // "SUCCESS", "DENIED", "ERROR", "CONFIRMED"
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "coding_files")
data class CodingFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectName: String,
    val fileName: String,
    val languageId: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)
