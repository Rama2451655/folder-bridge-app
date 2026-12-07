package com.example.albumsync.network

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OneDriveUploader(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val simpleUploadLimitBytes = 4L * 1024 * 1024

    suspend fun uploadToFolder(
        accessToken: String,
        targetRootPath: String,
        albumFolderName: String,
        fileName: String,
        fileUri: Uri,
        mimeType: String,
        sizeBytes: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanRoot = targetRootPath.trim('/')
            val cleanAlbum = albumFolderName.trim('/')
            val remotePath = listOf(cleanRoot, cleanAlbum, fileName)
                .filter { it.isNotEmpty() }
                .joinToString("/")

            if (sizeBytes <= simpleUploadLimitBytes) {
                simpleUpload(accessToken, remotePath, fileUri, mimeType)
            } else {
                chunkedUpload(accessToken, remotePath, fileUri, sizeBytes)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun simpleUpload(
        accessToken: String,
        remotePath: String,
        fileUri: Uri,
        mimeType: String
    ): Result<Unit> {
        val url = "https://graph.microsoft.com/v1.0/me/drive/root:/$remotePath:/content"
        val body = object : RequestBody() {
            override fun contentType() = mimeType.toMediaTypeOrNull()
            override fun writeTo(sink: BufferedSink) {
                context.contentResolver.openInputStream(fileUri)?.use { input ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        sink.write(buffer, 0, read)
                    }
                } ?: throw IOException("Cannot open $fileUri")
            }
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $accessToken")
            .put(body)
            .build()

        client.newCall(request).execute().use { res ->
            return if (res.isSuccessful) Result.success(Unit)
            else Result.failure(IOException("HTTP ${res.code}: ${res.body?.string()}"))
        }
    }

    private fun chunkedUpload(
        accessToken: String,
        remotePath: String,
        fileUri: Uri,
        totalSize: Long
    ): Result<Unit> {
        val sessionUrl = "https://graph.microsoft.com/v1.0/me/drive/root:/$remotePath:/createUploadSession"
        val sessionPayload = JSONObject().put(
            "item",
            JSONObject().put("@microsoft.graph.conflictBehavior", "replace")
        ).toString()

        val sessionReq = Request.Builder()
            .url(sessionUrl)
            .addHeader("Authorization", "Bearer $accessToken")
            .post(sessionPayload.toRequestBody("application/json".toMediaType()))
            .build()

        val uploadUrl = client.newCall(sessionReq).execute().use { res ->
            if (!res.isSuccessful) {
                return Result.failure(IOException("Session failed (${res.code}): ${res.body?.string()}"))
            }
            JSONObject(res.body!!.string()).getString("uploadUrl")
        }

        val chunkSize = 5 * 1024 * 1024
        context.contentResolver.openInputStream(fileUri)?.use { input ->
            val buffer = ByteArray(chunkSize)
            var offset = 0L
            while (offset < totalSize) {
                var bytesRead = 0
                while (bytesRead < chunkSize) {
                    val count = input.read(buffer, bytesRead, chunkSize - bytesRead)
                    if (count == -1) break
                    bytesRead += count
                }
                if (bytesRead <= 0) break

                val end = offset + bytesRead - 1
                val chunkBody = buffer.copyOf(bytesRead).toRequestBody("application/octet-stream".toMediaType())

                val chunkReq = Request.Builder()
                    .url(uploadUrl)
                    .addHeader("Content-Range", "bytes $offset-$end/$totalSize")
                    .put(chunkBody)
                    .build()

                client.newCall(chunkReq).execute().use { chunkRes ->
                    if (!chunkRes.isSuccessful && chunkRes.code != 202) {
                        return Result.failure(IOException("Chunk failed (${chunkRes.code})"))
                    }
                }
                offset += bytesRead
            }
        } ?: return Result.failure(IOException("Cannot open stream for $fileUri"))

        return Result.success(Unit)
    }
}
