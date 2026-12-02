package dev.mitoolkit.app.data.local.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class HashCheckResult(val label: String) {
    PENDING("Not verified"),
    VERIFIED("Hash Verified"),
    SIZE_ONLY("Size Verified (no hash)"),
    MISMATCH("Hash Mismatch!"),
    FAILED("Verification Error")
}

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val url: String,
    val localPath: String,
    val codename: String?,
    val expectedHash: String?,
    val hashResult: String = HashCheckResult.PENDING.name,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: String = DownloadStatus.QUEUED.name,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val statusEnum: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED)

    val hashResultEnum: HashCheckResult
        get() = runCatching { HashCheckResult.valueOf(hashResult) }.getOrDefault(HashCheckResult.PENDING)

    val progressFraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}
