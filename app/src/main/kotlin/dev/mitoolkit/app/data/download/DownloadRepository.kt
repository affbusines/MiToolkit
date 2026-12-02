package dev.mitoolkit.app.data.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.local.db.DownloadDao
import dev.mitoolkit.app.data.local.db.DownloadEntity
import dev.mitoolkit.app.data.local.db.DownloadStatus
import dev.mitoolkit.app.data.local.db.HashCheckResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadSpeedTracker @Inject constructor() {
    private val _speeds = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speeds: StateFlow<Map<String, Long>> = _speeds.asStateFlow()

    fun update(id: String, bytesPerSec: Long) {
        _speeds.value = _speeds.value + (id to bytesPerSec)
    }

    fun clear(id: String) {
        _speeds.value = _speeds.value - id
    }
}

@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val speedTracker: DownloadSpeedTracker,
    private val downloadEngine: DownloadEngine
) {
    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }
    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val downloads: Flow<List<DownloadEntity>> = downloadDao.observeAll()
    val speeds: StateFlow<Map<String, Long>> = speedTracker.speeds

    val firmwareDir: File by lazy {
        File(context.filesDir, "firmware").apply { mkdirs() }
    }

    suspend fun enqueue(
        url: String,
        fileName: String,
        codename: String? = null,
        expectedHash: String? = null,
        totalBytesHint: Long = 0L
    ): String {
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val id = UUID.randomUUID().toString()
        val destFile = File(firmwareDir, safeName)

        val entity = DownloadEntity(
            id = id,
            fileName = safeName,
            url = url.trim(),
            localPath = destFile.absolutePath,
            codename = codename,
            expectedHash = expectedHash?.takeIf { it.isNotBlank() },
            totalBytes = totalBytesHint,
            status = DownloadStatus.QUEUED.name
        )
        downloadDao.upsert(entity)
        scheduleWorker(id)
        return id
    }

    suspend fun pause(id: String) {
        downloadEngine.requestStop(id)
        workManager.cancelUniqueWork(workName(id))
        speedTracker.clear(id)
        downloadDao.updateStatus(id, DownloadStatus.PAUSED.name)
    }

    suspend fun resume(id: String) {
        downloadDao.updateStatus(id, DownloadStatus.QUEUED.name)
        scheduleWorker(id)
    }

    suspend fun resumeStuckQueued() {
        val queued = downloadDao.getByStatus(DownloadStatus.QUEUED.name)
        for (item in queued) {
            if (!downloadEngine.isRunning(item.id)) {
                scheduleWorker(item.id)
            }
        }
    }

    suspend fun cancel(id: String) {
        downloadEngine.requestStop(id)
        workManager.cancelUniqueWork(workName(id))
        speedTracker.clear(id)
        downloadDao.updateStatus(id, DownloadStatus.CANCELLED.name)
    }

    suspend fun updateExpiredLinkAndResume(id: String, newUrl: String) {
        downloadDao.updateUrl(id, newUrl.trim())
        resume(id)
    }

    suspend fun renameFile(id: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val entity = downloadDao.getById(id) ?: return@withContext false
        val safeName = newName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (safeName.isBlank()) return@withContext false

        val oldFile = File(entity.localPath)
        val newFile = File(firmwareDir, safeName)
        if (oldFile.exists() && !oldFile.renameTo(newFile)) {
            return@withContext false
        }
        downloadDao.updateFileName(id, safeName, newFile.absolutePath)
        true
    }

    suspend fun delete(id: String, deleteFile: Boolean = true) = withContext(Dispatchers.IO) {
        downloadEngine.requestStop(id)
        workManager.cancelUniqueWork(workName(id))
        speedTracker.clear(id)
        val entity = downloadDao.getById(id)
        if (deleteFile && entity != null) {
            runCatching { File(entity.localPath).delete() }
        }
        downloadDao.deleteById(id)
    }

    suspend fun verifyIntegrity(id: String): HashCheckResult = withContext(Dispatchers.IO) {
        val entity = downloadDao.getById(id) ?: return@withContext HashCheckResult.FAILED
        val file = File(entity.localPath)
        if (!file.exists()) {
            downloadDao.updateHashResult(id, HashCheckResult.FAILED.name)
            return@withContext HashCheckResult.FAILED
        }

        val expected = entity.expectedHash?.trim()?.lowercase()
        val result = if (expected.isNullOrBlank()) {
            if (entity.totalBytes <= 0L || file.length() == entity.totalBytes) {
                HashCheckResult.SIZE_ONLY
            } else {
                HashCheckResult.MISMATCH
            }
        } else {
            val algo = if (expected.length == 64) "SHA-256" else "MD5"
            val actual = computeHash(file, algo)
            Timber.i("Hash check (%s): expected=%s actual=%s", algo, expected, actual)
            if (actual.equals(expected, ignoreCase = true)) {
                HashCheckResult.VERIFIED
            } else {
                HashCheckResult.MISMATCH
            }
        }

        downloadDao.updateHashResult(id, result.name)
        result
    }

    private fun scheduleWorker(id: String) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(constraints)
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to id))
            .build()

        workManager.enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, request)

        // Fallback: if WorkManager stays queued >1s (e.g. HyperOS battery/JobScheduler delay),
        // DownloadEngine deduplicates and starts downloading immediately.
        fallbackScope.launch {
            delay(1000L)
            val current = downloadDao.getById(id)
            if (current?.statusEnum == DownloadStatus.QUEUED && !downloadEngine.isRunning(id)) {
                Timber.i("WorkManager delayed for %s; starting via DownloadEngine fallback", id)
                downloadEngine.execute(id)
            }
        }
    }

    private fun workName(id: String) = "download_$id"

    private fun computeHash(file: File, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
