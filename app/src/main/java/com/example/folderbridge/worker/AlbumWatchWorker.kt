package com.example.folderbridge.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.folderbridge.MainActivity
import com.example.folderbridge.R
import com.example.folderbridge.data.SyncStore
import com.example.folderbridge.media.AlbumScanner
import java.util.concurrent.TimeUnit

class AlbumWatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = SyncStore(applicationContext)
        val scanner = AlbumScanner(applicationContext)
        val newItems = scanner.scanAlbumFolders(store.includeVideos)
            .filterNot { store.isSynced(it.uniqueKey) }

        if (newItems.isNotEmpty()) {
            val folders = newItems.map { it.albumFolderName }.distinct()
            store.lastStatusSummary =
                "${newItems.size} new file(s) detected in ${folders.joinToString(", ")} — tap 'Upload New Albums'"
            showNewAlbumNotification(folders, newItems.size)
        }
        return Result.success()
    }

    private fun showNewAlbumNotification(folders: List<String>, count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "New Album Alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        manager.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("New album folder ready for OneDrive")
            .setContentText("$count file(s) in ${folders.joinToString(", ")} — tap to send to OneDrive")
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(1001, notification)
    }

    companion object {
        private const val CHANNEL_ID = "folderbridge_album_alerts"
        private const val WORK_NAME = "folderbridge_album_watcher"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<AlbumWatchWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
