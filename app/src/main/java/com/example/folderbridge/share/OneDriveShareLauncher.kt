package com.example.folderbridge.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.folderbridge.media.AlbumMediaItem

object OneDriveShareLauncher {

    private const val ONEDRIVE_PACKAGE = "com.microsoft.skydrive"

    fun isOneDriveInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(ONEDRIVE_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    /**
     * Sends one or multiple files directly to the installed Microsoft OneDrive app
     * (without needing any Azure Client ID or API registration), falling back to the
     * Android share sheet if OneDrive is not installed.
     */
    fun sendToOneDrive(
        context: Context,
        items: List<AlbumMediaItem>,
        destinationLabel: String
    ): Result<Int> {
        if (items.isEmpty()) {
            return Result.failure(IllegalArgumentException("No files found in the selected folder(s)."))
        }

        val uris = ArrayList<Uri>(items.map { it.uri })
        val isSingle = uris.size == 1

        val intent = if (isSingle) {
            Intent(Intent.ACTION_SEND).apply {
                type = items.first().mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }

        intent.putExtra(Intent.EXTRA_SUBJECT, "Upload to OneDrive/$destinationLabel")
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val clipData = ClipData.newRawUri("FolderBridge Upload", uris.first())
        for (i in 1 until uris.size) {
            clipData.addItem(ClipData.Item(uris[i]))
        }
        intent.clipData = clipData

        val hasOneDrive = isOneDriveInstalled(context)
        if (hasOneDrive) {
            intent.setPackage(ONEDRIVE_PACKAGE)
        }

        return runCatching {
            val launchIntent = if (hasOneDrive) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                intent
            } else {
                Intent.createChooser(intent, "Upload ${uris.size} file(s) to OneDrive").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(launchIntent)
            uris.size
        }
    }
}
