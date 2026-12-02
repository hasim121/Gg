package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        AuditLogEntity::class,
        CodingFileEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MayraDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun codingFileDao(): CodingFileDao

    companion object {
        @Volatile
        private var INSTANCE: MayraDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Placeholder migration preserved for forward schema compatibility
            }
        }

        fun getInstance(context: Context): MayraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MayraDatabase::class.java,
                    "mayra_ai_database.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = false)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
