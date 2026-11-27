package com.nullptr.evernotes.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        NotebookEntity::class,
        MemoEntity::class,
        SyncMetaEntity::class,
        IdMappingEntity::class,
        OutboxEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun memos(): MemoDao
    abstract fun notebooks(): NotebookDao
    abstract fun syncMeta(): SyncMetaDao
    abstract fun idMappings(): IdMappingDao
    abstract fun outbox(): OutboxDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "edgenotes.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
