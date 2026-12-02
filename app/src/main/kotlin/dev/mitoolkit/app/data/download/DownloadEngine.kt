package dev.mitoolkit.app.data.download

import dev.mitoolkit.app.data.local.db.DownloadDao
import dev.mitoolkit.app.data.local.db.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared HTTP ROM download engine used by [DownloadWorker] and direct fallback runner
 * so downloads never remain stuck in QUEUED on background-restricted devices.
 */
@Singleton
class DownloadEngine @Inject constructor(
    private val downloadDao: DownloadDao,
    private val okHttpClient: OkHttpClient,
    private val speedTracker: DownloadSpeedTracker
) {
    private val activeDownloads = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    fun isRunning(id: String): Boolean = activeDownloads.contains(id)

    fun requestStop(id: String) {
        cancelledIds.add(id)
    }

    suspend fun execute(
        downloadId: String,
        isExternalStop: () -> Boolean = { false },
        onProgressNotification: suspend (fileName: String, percent: Int) -> Unit = { _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        if (!activeDownloads.add(downloadId)) {
            Timber.d("Download %s already active, skipping duplicate runner", downloadId)
            return@withContext true
        }
        cancelledIds.remove(downloadId)

        val entity = downloadDao.getById(downloadId) ?: run {
            activeDownloads.remove(downloadId)
            return@withContext false
        }

        val outFile = File(entity.localPath).apply { parentFile?.mkdirs() }
        var existingBytes = if (outFile.exists()) outFile.length() else 0L

        try {
            downloadDao.updateProgress(
                id = downloadId,
                downloaded = existingBytes,
                total = entity.totalBytes,
                status = DownloadStatus.DOWNLOADING.name
            )
            runCatching { onProgressNotification(entity.fileName, 0) }

            var call = buildCall(entity.url, existingBytes)
            var response = okHttpClient.newCall(call).execute()

            // Handle HTTP 416 Range Not Satisfiable (e.g., partial file size mismatch or already complete)
            if (response.code == 416 && existingBytes > 0L) {
                response.close()
                if (entity.totalBytes > 0L && existingBytes >= entity.totalBytes) {
                    downloadDao.updateProgress(
                        id = downloadId,
                        downloaded = existingBytes,
                        total = existingBytes,
                        status = DownloadStatus.COMPLETED.name
                    )
                    return@withContext true
                }
                existingBytes = 0L
                outFile.delete()
                call = buildCall(entity.url, 0L)
                response = okHttpClient.newCall(call).execute()
            }

            response.use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    val errMsg = "HTTP ${resp.code}: ${resp.message}"
                    downloadDao.updateStatus(downloadId, DownloadStatus.FAILED.name, errMsg)
                    return@withContext false
                }

                val isPartial = resp.code == 206
                val startOffset = if (isPartial) existingBytes else 0L
                val body = resp.body ?: error("Empty response body")
                val contentLength = body.contentLength()
                val totalBytes = if (contentLength > 0L) startOffset + contentLength else entity.totalBytes

                downloadDao.updateProgress(
                    id = downloadId,
                    downloaded = startOffset,
                    total = totalBytes,
                    status = DownloadStatus.DOWNLOADING.name
                )

                val buffer = ByteArray(128 * 1024)
                var downloaded = startOffset
                var lastUiUpdate = System.currentTimeMillis()
                var bytesSinceLastTick = 0L

                FileOutputStream(outFile, isPartial).use { fos ->
                    body.byteStream().use { input ->
                        while (true) {
                            if (isExternalStop() || cancelledIds.contains(downloadId)) {
                                speedTracker.clear(downloadId)
                                return@withContext true
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            downloaded += read
                            bytesSinceLastTick += read

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastUiUpdate
                            if (elapsed >= 500L) {
                                val speedBps = (bytesSinceLastTick * 1000L) / elapsed.coerceAtLeast(1L)
                                speedTracker.update(downloadId, speedBps)
                                downloadDao.updateProgress(
                                    id = downloadId,
                                    downloaded = downloaded,
                                    total = totalBytes,
                                    status = DownloadStatus.DOWNLOADING.name,
                                    updatedAt = now
                                )
                                val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                                runCatching { onProgressNotification(entity.fileName, pct) }
                                lastUiUpdate = now
                                bytesSinceLastTick = 0L
                            }
                        }
                    }
                }

                speedTracker.clear(downloadId)
                downloadDao.updateProgress(
                    id = downloadId,
                    downloaded = downloaded,
                    total = if (totalBytes > 0L) totalBytes else downloaded,
                    status = DownloadStatus.COMPLETED.name
                )
                Timber.i("Download completed: %s (%d bytes)", entity.fileName, downloaded)
                true
            }
        } catch (ce: CancellationException) {
            speedTracker.clear(downloadId)
            throw ce
        } catch (e: Exception) {
            speedTracker.clear(downloadId)
            Timber.e(e, "Download failed: %s", entity.fileName)
            downloadDao.updateStatus(downloadId, DownloadStatus.FAILED.name, e.message ?: "Network error")
            false
        } finally {
            activeDownloads.remove(downloadId)
            cancelledIds.remove(downloadId)
        }
    }

    private fun buildCall(url: String, existingBytes: Long): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Mobile")
            .header("Accept-Encoding", "identity")
        if (existingBytes > 0L) {
            builder.header("Range", "bytes=$existingBytes-")
        }
        return builder.build()
    }
}
