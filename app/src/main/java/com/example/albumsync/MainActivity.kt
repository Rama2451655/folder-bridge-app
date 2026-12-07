package com.example.albumsync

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
import com.example.albumsync.auth.MsalAuthManager
import com.example.albumsync.data.QueuedFolder
import com.example.albumsync.data.SyncStore
import com.example.albumsync.worker.AlbumSyncWorker
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AlbumSyncScreen(this)
                }
            }
        }
    }
}

@Composable
fun AlbumSyncScreen(activity: ComponentActivity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { SyncStore(context) }
    val authManager = remember { MsalAuthManager(context) }

    var accountEmail by remember { mutableStateOf<String?>(null) }
    var targetFolder by remember { mutableStateOf(store.targetOneDrivePath) }
    var includeVideos by remember { mutableStateOf(store.includeVideos) }
    var selectedFolders by remember { mutableStateOf<List<QueuedFolder>>(store.getSelectedFolders()) }
    var statusText by remember { mutableStateOf(store.lastSyncSummary) }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) {
            AlbumSyncWorker.schedulePeriodicSync(context)
            AlbumSyncWorker.triggerImmediateSync(context)
            statusText = "Permissions granted. Auto-sync started..."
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
        accountEmail = authManager.getCurrentAccount()?.username
        permissionLauncher.launch(requiredPermissions)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("FolderBridge • OneDrive Sync", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (accountEmail != null) "Connected: $accountEmail" else "Not signed in to Microsoft",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = {
                    scope.launch {
                        runCatching { authManager.signIn(activity) }
                            .onSuccess {
                                accountEmail = it.account.username
                                AlbumSyncWorker.schedulePeriodicSync(context)
                                AlbumSyncWorker.triggerImmediateSync(context)
                            }
                            .onFailure { statusText = "Sign-in error: ${it.message}" }
                    }
                }) {
                    Text(if (accountEmail == null) "Sign In to OneDrive" else "Switch Account")
                }
            }
        }

        OutlinedTextField(
            value = targetFolder,
            onValueChange = {
                targetFolder = it
                store.targetOneDrivePath = it
            },
            label = { Text("OneDrive Destination Folder Path") },
            placeholder = { Text("e.g. Backups/MobileAlbums") },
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
                }
            )
        }

        Button(
            onClick = {
                store.targetOneDrivePath = targetFolder
                AlbumSyncWorker.schedulePeriodicSync(context)
                AlbumSyncWorker.triggerImmediateSync(context)
                statusText = "Auto-sync queued for folder: /${targetFolder.trim('/')}"
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save & Auto-Sync Now")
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
                    store.targetOneDrivePath = targetFolder
                    val uris = selectedFolders.mapNotNull { runCatching { Uri.parse(it.uriString) }.getOrNull() }
                    if (uris.isEmpty()) {
                        statusText = "Tap '+ Add Folder' to select one or more folders first."
                    } else {
                        AlbumSyncWorker.triggerMultipleFoldersUpload(context, uris)
                        statusText = "Uploading ${uris.size} folder(s) to /${targetFolder.trim('/')}..."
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
                                text = "${folder.displayName} → /${targetFolder.trim('/')}/${folder.displayName}",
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
