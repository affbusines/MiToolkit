package dev.mitoolkit.app.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status = :status")
    suspend fun getByStatus(status: String): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProgress(
        id: String,
        downloaded: Long,
        total: Long,
        status: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE downloads SET status = :status, errorMessage = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(
        id: String,
        status: String,
        error: String? = null,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE downloads SET url = :newUrl, errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateUrl(
        id: String,
        newUrl: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE downloads SET fileName = :newName, localPath = :newPath, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateFileName(
        id: String,
        newName: String,
        newPath: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE downloads SET hashResult = :result, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateHashResult(
        id: String,
        result: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)
}
