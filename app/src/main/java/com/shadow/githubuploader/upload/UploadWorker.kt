package com.shadow.githubuploader.upload

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.shadow.githubuploader.R
import com.shadow.githubuploader.ShadowApp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

object UploadNotifications {
    const val CHANNEL = "uploads"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, ctx.getString(R.string.upload_channel_name), NotificationManager.IMPORTANCE_LOW)
                        .apply { description = ctx.getString(R.string.upload_channel_desc) },
                )
            }
        }
    }

    fun progress(ctx: Context, job: UploadJob?): android.app.Notification {
        ensureChannel(ctx)
        val pct = ((job?.overallProgress ?: 0f) * 100).toInt()
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Uploading to ${job?.fullName ?: "GitHub"}")
            .setContentText(job?.statusNote ?: "$pct%")
            .setProgress(100, pct, job == null || job.totalBytes == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    fun finished(ctx: Context, job: UploadJob) {
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        ensureChannel(ctx)
        val (title, text) = when (job.status) {
            JobStatus.COMPLETED -> "Upload finished" to (job.statusNote ?: job.fullName)
            JobStatus.NEEDS_RESOLUTION -> "Upload needs your decision" to (job.statusNote ?: "Conflicts found")
            else -> "Upload failed" to (job.error ?: job.fullName)
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title).setContentText(text)
            .setAutoCancel(true).build()
        try {
            NotificationManagerCompat.from(ctx).notify(job.id.hashCode(), n)
        } catch (_: SecurityException) {
        }
    }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null)

    private fun foregroundInfo(job: UploadJob?): ForegroundInfo {
        val n = UploadNotifications.progress(applicationContext, job)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, n)
    }

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return Result.failure()
        val container = (applicationContext as ShadowApp).container
        try {
            setForeground(foregroundInfo(container.uploads.get(jobId)))
        } catch (_: Exception) {
            // Not allowed to start a foreground service right now; keep going as a normal worker.
        }
        val outcome = coroutineScope {
            val ticker = launch {
                while (true) {
                    delay(1500)
                    try {
                        setForeground(foregroundInfo(container.uploads.get(jobId)))
                    } catch (_: Exception) {
                    }
                }
            }
            try {
                container.engine.run(jobId)
            } finally {
                ticker.cancel()
            }
        }
        if (outcome !is Outcome.Retry) {
            container.uploads.get(jobId)?.let { UploadNotifications.finished(applicationContext, it) }
        }
        return when (outcome) {
            Outcome.Completed, Outcome.NeedsResolution -> Result.success()
            is Outcome.Failed -> Result.failure()
            is Outcome.Retry -> if (runAttemptCount < MAX_RETRIES) Result.retry() else {
                container.uploads.update(jobId) {
                    it.copy(status = JobStatus.FAILED, error = outcome.message, statusNote = null, finishedAt = System.currentTimeMillis())
                }
                Result.failure()
            }
        }
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
        private const val NOTIFICATION_ID = 4201
        private const val MAX_RETRIES = 8
    }
}

/** WorkManager glue: one unique work item per upload job. */
object UploadScheduler {
    private fun name(jobId: String) = "upload-$jobId"

    fun enqueue(ctx: Context, jobId: String, wifiOnly: Boolean, replace: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString(UploadWorker.KEY_JOB_ID, jobId).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            name(jobId), if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req,
        )
    }

    fun stop(ctx: Context, jobId: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork(name(jobId))
    }
}
