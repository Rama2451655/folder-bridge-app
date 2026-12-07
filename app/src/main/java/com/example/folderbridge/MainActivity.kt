package com.example.folderbridge

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.example.folderbridge.data.QueuedFolder
import com.example.folderbridge.data.SyncStore
import com.example.folderbridge.media.AlbumScanner
import com.example.folderbridge.share.OneDriveShareLauncher
import com.example.folderbridge.worker.AlbumWatchWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FolderBridgeScreen()
                }
            }
        }
    }
}

@Composable
fun FolderBridgeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { SyncStore(context) }
    val scanner = remember { AlbumScanner(context) }

    var targetFolder by remember { mutableStateOf(store.targetOneDriveNote) }
    var includeVideos by remember { mutableStateOf(store.includeVideos) }
    var selectedFolders by remember { mutableStateOf<List<QueuedFolder>>(store.getSelectedFolders()) }
    var newAlbumCount by remember { mutableStateOf(0) }
    var detectedAlbumNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var statusText by remember { mutableStateOf(store.lastStatusSummary) }
    val oneDriveInstalled = remember { OneDriveShareLauncher.isOneDriveInstalled(context) }

    fun refreshAlbumScan() {
        scope.launch {
            val pending = withContext(Dispatchers.IO) {
                scanner.scanAlbumFolders(includeVideos).filterNot { store.isSynced(it.uniqueKey) }
            }
            newAlbumCount = pending.size
            detectedAlbumNames = pending.map { it.albumFolderName }.distinct()
        }
    }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            AlbumWatchWorker.schedule(context)
            refreshAlbumScan()
        }
    }

    val addFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val pickedName = DocumentFile.fromTreeUri(context, treeUri)?.name ?: "SelectedFolder"
            store.addSelectedFolder(treeUri.toString(), pickedName)
            selectedFolders = store.getSelectedFolders()
            statusText = "Added '$pickedName' (${selectedFolders.size} folder(s) queued)"
        }
    }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(requiredPermissions)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("FolderBridge • OneDrive Uploader", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (oneDriveInstalled)
                        "OneDrive App: Ready (No Azure login required)"
                    else
                        "OneDrive App not detected (will open Android Share Sheet)",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = if (detectedAlbumNames.isEmpty())
                        "No new album folders pending"
                    else
                        "New album folders: ${detectedAlbumNames.joinToString(", ")} ($newAlbumCount files)",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        OutlinedTextField(
            value = targetFolder,
            onValueChange = {
                targetFolder = it
                store.targetOneDriveNote = it
            },
            label = { Text("Target OneDrive Folder Label") },
            placeholder = { Text("e.g. Work/SitePhotos") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Include Videos")
            Switch(
                checked = includeVideos,
                onCheckedChange = {
                    includeVideos = it
                    store.includeVideos = it
                    refreshAlbumScan()
                }
            )
        }

        Button(
            onClick = {
                scope.launch {
                    val pending = withContext(Dispatchers.IO) {
                        scanner.scanAlbumFolders(includeVideos).filterNot { store.isSynced(it.uniqueKey) }
                    }
                    if (pending.isEmpty()) {
                        statusText = "All album folders are already sent."
                    } else {
                        OneDriveShareLauncher.sendToOneDrive(context, pending, targetFolder)
                            .onSuccess { count ->
                                store.markAllSynced(pending.map { it.uniqueKey })
                                statusText = "Sent $count album file(s) to OneDrive"
                                store.lastStatusSummary = statusText
                                refreshAlbumScan()
                            }
                            .onFailure { statusText = "Upload error: ${it.message}" }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Upload New Album Folders ($newAlbumCount)")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { addFolderLauncher.launch(null) },
                modifier = Modifier.weight(1f)
            ) {
                Text("+ Add Folder")
            }

            Button(
                onClick = {
                    scope.launch {
                        val uris = selectedFolders.mapNotNull {
                            runCatching { Uri.parse(it.uriString) }.getOrNull()
                        }
                        val items = withContext(Dispatchers.IO) {
                            scanner.scanMultiplePickedFolders(uris)
                        }
                        OneDriveShareLauncher.sendToOneDrive(context, items, targetFolder)
                            .onSuccess { count ->
                                statusText = "Sent $count file(s) from ${uris.size} folder(s) to OneDrive"
                                store.lastStatusSummary = statusText
                            }
                            .onFailure { statusText = "Upload error: ${it.message}" }
                    }
                },
                enabled = selectedFolders.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Upload (${selectedFolders.size})")
            }
        }

        if (selectedFolders.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Selected Folders:", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = {
                    store.clearSelectedFolders()
                    selectedFolders = emptyList()
                }) {
                    Text("Clear All")
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(selectedFolders, key = { it.uriString }) { folder ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${folder.displayName} → OneDrive/${targetFolder.trim('/')}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                store.removeSelectedFolder(folder.uriString)
                                selectedFolders = store.getSelectedFolders()
                            }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }

        Text(text = statusText, style = MaterialTheme.typography.bodySmall)
    }
}
