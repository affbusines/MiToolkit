package dev.mitoolkit.app.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [DownloadEntity::class],
    version = 1,
    exportSchema = false
)
abstract class MiToolkitDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
}
