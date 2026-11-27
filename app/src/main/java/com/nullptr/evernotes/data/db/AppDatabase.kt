package com.nullptr.evernotes.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NotebookEntity::class,
        MemoEntity::class,
        SyncMetaEntity::class,
        IdMappingEntity::class,
        OutboxEntity::class,
        PendingResourceEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun memos(): MemoDao
    abstract fun notebooks(): NotebookDao
    abstract fun syncMeta(): SyncMetaDao
    abstract fun idMappings(): IdMappingDao
    abstract fun outbox(): OutboxDao
    abstract fun pendingResources(): PendingResourceDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_resources` (
                        `scope` TEXT NOT NULL,
                        `id` TEXT NOT NULL,
                        `memo_id` TEXT NOT NULL,
                        `placeholder_url` TEXT NOT NULL,
                        `local_path` TEXT NOT NULL,
                        `filename` TEXT NOT NULL,
                        `mime_type` TEXT NOT NULL,
                        `byte_size` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `remote_resource_id` TEXT,
                        `remote_url` TEXT,
                        `attempt_count` INTEGER NOT NULL,
                        `last_error` TEXT,
                        `next_attempt_at` INTEGER,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_resources_scope_memo_id` ON `pending_resources` (`scope`, `memo_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_resources_scope_status` ON `pending_resources` (`scope`, `status`)",
                )
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "edgenotes.db")
                .addMigrations(MIGRATION_1_2)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
