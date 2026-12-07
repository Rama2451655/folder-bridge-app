package com.example.albumsync.worker

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.albumsync.auth.MsalAuthManager
import com.example.albumsync.data.SyncStore
import com.example.albumsync.media.AlbumScanner
import com.example.albumsync.network.OneDriveUploader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class AlbumSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = SyncStore(applicationContext)
        val authManager = MsalAuthManager(applicationContext)
        val token = authManager.acquireTokenSilently() ?: return Result.retry()

        val scanner = AlbumScanner(applicationContext)
        val uploader = OneDriveUploader(applicationContext)

        val uriListRaw = inputData.getStringArray(KEY_MANUAL_TREE_URIS)
            ?.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            .orEmpty()
        val isManualMultiUpload = uriListRaw.isNotEmpty()

        val itemsToUpload = if (isManualMultiUpload) {
            scanner.scanMultiplePickedFolders(uriListRaw)
        } else {
            scanner.scanAlbumFolders(store.includeVideos)
                .filterNot { store.isUploaded(it.uniqueKey) }
        }

        var uploadedCount = 0
        for (item in itemsToUpload) {
            val result = uploader.uploadToFolder(
                accessToken = token,
                targetRootPath = store.targetOneDrivePath,
                albumFolderName = item.albumFolderName,
                fileName = item.fileName,
                fileUri = item.uri,
                mimeType = item.mimeType,
                sizeBytes = item.sizeBytes
            )
            if (result.isSuccess) {
                store.markUploaded(item.uniqueKey)
                uploadedCount++
            }
        }

        val timestamp = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date())
        store.lastSyncSummary = if (isManualMultiUpload) {
            "Multi-folder upload (${uriListRaw.size} folder(s)): $uploadedCount/${itemsToUpload.size} file(s) → /${store.targetOneDrivePath} • $timestamp"
        } else {
            "Auto-sync: uploaded $uploadedCount new file(s) • Last check: $timestamp"
        }
        return Result.success()
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "album_onedrive_periodic_sync"
        private const val IMMEDIATE_WORK_NAME = "album_onedrive_immediate_sync"
        private const val MANUAL_WORK_NAME = "album_onedrive_manual_folder_upload"
        const val KEY_MANUAL_TREE_URIS = "manual_tree_uris"

        fun schedulePeriodicSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<AlbumSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun triggerImmediateSync(context: Context) {
            val request = OneTimeWorkRequestBuilder<AlbumSyncWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun triggerMultipleFoldersUpload(context: Context, treeUris: List<Uri>) {
            if (treeUris.isEmpty()) return
            val uriStrings = treeUris.map { it.toString() }.toTypedArray()
            val request = OneTimeWorkRequestBuilder<AlbumSyncWorker>()
                .setInputData(workDataOf(KEY_MANUAL_TREE_URIS to uriStrings))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                MANUAL_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
