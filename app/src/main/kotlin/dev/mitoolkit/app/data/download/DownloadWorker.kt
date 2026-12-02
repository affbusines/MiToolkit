package dev.mitoolkit.app.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.mitoolkit.app.data.local.db.DownloadDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WorkManager foreground worker that runs ROM downloads through [DownloadEngine].
 */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val downloadDao: DownloadDao,
    private val downloadEngine: DownloadEngine
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        private const val CHANNEL_ID = "mitoolkit_downloads"
        private const val CHANNEL_NAME = "ROM Downloads"
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        ensureNotificationChannel()
        val id = inputData.getString(KEY_DOWNLOAD_ID)
        val title = id?.let { downloadDao.getById(it)?.fileName } ?: "ROM Download"
        val notifId = (id ?: "mitoolkit_dl").hashCode()
        return createForegroundInfo(notifId, title, -1)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val downloadId = inputData.getString(KEY_DOWNLOAD_ID) ?: return@withContext Result.failure()
        val entity = downloadDao.getById(downloadId) ?: return@withContext Result.failure()

        ensureNotificationChannel()
        val notifId = downloadId.hashCode()
        runCatching {
            setForeground(createForegroundInfo(notifId, entity.fileName, 0))
        }

        val ok = downloadEngine.execute(
            downloadId = downloadId,
            isExternalStop = { isStopped },
            onProgressNotification = { fileName, pct ->
                runCatching {
                    setForeground(createForegroundInfo(notifId, fileName, pct))
                }
            }
        )

        if (ok) Result.success() else Result.failure()
    }

    private fun ensureNotificationChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(notifId: Int, fileName: String, progressPct: Int): ForegroundInfo {
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $fileName")
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (progressPct in 0..100) {
            builder.setProgress(100, progressPct, false)
            builder.setContentText("$progressPct%")
        } else {
            builder.setProgress(0, 0, true)
        }

        val notification = builder.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notification)
        }
    }
}
