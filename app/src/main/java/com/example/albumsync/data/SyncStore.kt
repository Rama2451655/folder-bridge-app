package com.example.albumsync.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class QueuedFolder(
    val uriString: String,
    val displayName: String
)

class SyncStore(context: Context) {
    private val prefs = context.getSharedPreferences("album_sync_prefs", Context.MODE_PRIVATE)

    var targetOneDrivePath: String
        get() = prefs.getString("target_path", "PhoneAlbums") ?: "PhoneAlbums"
        set(value) = prefs.edit().putString("target_path", value.trim('/')).apply()

    var includeVideos: Boolean
        get() = prefs.getBoolean("include_videos", true)
        set(value) = prefs.edit().putBoolean("include_videos", value).apply()

    var lastSyncSummary: String
        get() = prefs.getString("last_sync", "Not synced yet") ?: "Not synced yet"
        set(value) = prefs.edit().putString("last_sync", value).apply()

    fun getSelectedFolders(): List<QueuedFolder> {
        val raw = prefs.getString("selected_folders_json", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val uri = obj.optString("uri")
                    val name = obj.optString("name")
                    if (uri.isNotBlank()) add(QueuedFolder(uri, name.ifBlank { "Folder" }))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun addSelectedFolder(uriString: String, displayName: String) {
        val current = getSelectedFolders().toMutableList()
        if (current.none { it.uriString == uriString }) {
            current.add(QueuedFolder(uriString, displayName))
            saveSelectedFolders(current)
        }
    }

    fun removeSelectedFolder(uriString: String) {
        val updated = getSelectedFolders().filterNot { it.uriString == uriString }
        saveSelectedFolders(updated)
    }

    fun clearSelectedFolders() {
        saveSelectedFolders(emptyList())
    }

    private fun saveSelectedFolders(folders: List<QueuedFolder>) {
        val arr = JSONArray()
        for (folder in folders) {
            arr.put(
                JSONObject()
                    .put("uri", folder.uriString)
                    .put("name", folder.displayName)
            )
        }
        prefs.edit().putString("selected_folders_json", arr.toString()).apply()
    }

    fun isUploaded(mediaKey: String): Boolean {
        val uploaded = prefs.getStringSet("uploaded_keys", emptySet()) ?: emptySet()
        return uploaded.contains(mediaKey)
    }

    fun markUploaded(mediaKey: String) {
        val current = prefs.getStringSet("uploaded_keys", emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(mediaKey)
        prefs.edit().putStringSet("uploaded_keys", current).apply()
    }
}
