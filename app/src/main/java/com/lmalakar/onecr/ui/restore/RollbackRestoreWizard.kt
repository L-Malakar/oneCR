package com.lmalakar.onecr.ui.restore

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.update.RollbackDataBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v0.3.22 — the "Finish your rollback" wizard: the visible end of the
 * step-by-step rollback, steps 2 and 3 of the three the user taps one after
 * one. The sheet inside the pre-uninstall app owns step 1 (delete the
 * version already installed); after the rollback version is installed from
 * Downloads and opened, THIS screen takes over when it finds the waiting
 * `oneCR-data-backup-*.zip`:
 *
 *  - Step 2 — CHECK THE PERMISSIONS: a fresh install has no permissions at
 *    all, and reading the Downloads archive is exactly what the old silent
 *    startup sweep kept missing (the "the data can not load" report). One
 *    button asks for the grant; Android 13+ needs none — the restore then
 *    reads through the system file picker instead.
 *  - Step 3 — INSTALL THE SELECTED ROLLBACK VERSION AND LOAD THE DATA FROM
 *    THE .ZIP: one button unpacks the archive into the private directories
 *    (databases, preferences, the whole files tree) and restarts the app
 *    into the recovered data. When no readable archive is found — the usual
 *    Android 13+ case — the button opens the SAF file picker instead, which
 *    needs no permission on any Android version.
 *
 * The restore never runs silently any more: only the step-3 button triggers
 * it, and the idempotence marker still guards every path, so a finished
 * restore is never offered or run twice.
 */
private sealed interface RestoreState {
    data object Idle : RestoreState
    data object Running : RestoreState
    data class Success(val fileCount: Int) : RestoreState
    data class Failed(val message: String) : RestoreState
}

@Composable
fun RollbackRestoreWizard(
    /** A READABLE archive (the direct restore route); null on Android 10+ reinstalls. */
    pending: RollbackDataBackup.PendingRestore?,
    /**
     * The name of an EXISTING backup this install cannot open yet (the usual
     * Android 10+ reinstall) — the wizard names it and marks it when the user
     * starts fresh, so a skipped archive never nags again.
     */
    candidateFileName: String?,
    /** Bumped on every activity resume — forces a fresh permission read. */
    resumeTick: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- Step 2 state: the exact grants this Android version needs ----
    val neededPermissions = remember {
        when {
            // Android 13+ stopped granting blanket Downloads access on
            // purpose; the restore reads through SAF instead — nothing to ask.
            Build.VERSION.SDK_INT >= 33 -> emptyList()
            // Android 10–12: the READ grant widens the MediaStore query
            // beyond this install's own contributions.
            Build.VERSION.SDK_INT >= 29 -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            // Android 8–9: the legacy write grant covers reading too.
            else -> listOf(
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            )
        }
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    // resumeTick in the key: recomputed when the user returns from Settings.
    val permissionsReady = remember(resumeTick) {
        neededPermissions.isEmpty() || RollbackDataBackup.canReadSharedDownloads(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        permissionDeniedOnce = grants.values.any { !it }
    }

    // ---- Step 3 state ----
    var restoreState by remember { mutableStateOf<RestoreState>(RestoreState.Idle) }

    fun runRestore(source: RollbackDataBackup.PendingRestore?, uri: Uri?) {
        if (restoreState is RestoreState.Running) return
        restoreState = RestoreState.Running
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                when {
                    source != null -> RollbackDataBackup.restorePending(context, source)
                    uri != null -> RollbackDataBackup.restoreBackup(context, uri).map { count ->
                        markRestoredForPick(context, uri)
                        count
                    }
                    else -> Result.failure(IllegalStateException("nothing to restore"))
                }
            }
            result.fold(
                onSuccess = { count ->
                    // Best-effort: the rollback APK that carried the install
                    // is no longer needed once the data is back (v0.3.21
                    // item 1's promise, kept for the manual way too).
                    withContext(Dispatchers.IO) { deleteLeftoverRollbackApks(context) }
                    restoreState = RestoreState.Success(count)
                    delay(1200)
                    RollbackDataBackup.restartProcess(context)
                },
                onFailure = {
                    restoreState = RestoreState.Failed(
                        it.message ?: "the archive could not be restored",
                    )
                },
            )
        }
    }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) runRestore(null, uri)
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Column {
                    Text(
                        text = "Finish your rollback",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "This oneCR was just installed from the rollback APK. " +
                            "Two steps remain — each with its own button, one after one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- Step 2 — check the permissions ----
            StepCard(
                stepTitle = "2 · Check the permissions",
                container = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = when {
                        neededPermissions.isEmpty() ->
                            "This Android version keeps the Downloads folder private " +
                                "from every app on purpose, and grants no blanket access " +
                                "any more — so there is nothing to ask for here. The " +
                                "restore below reads your backup through the system " +
                                "file picker, which needs no permission at all."
                        permissionsReady ->
                            "Storage access is granted — this app can read the data " +
                                "backup that waited in your Downloads folder through " +
                                "the uninstall."
                        permissionDeniedOnce ->
                            "The permission was refused. Without it the app cannot read " +
                                "the backup archive from Downloads — grant it below, or " +
                                "use the file-picker route in step 3, which needs no " +
                                "permission."
                        else ->
                            "A fresh install starts with no permissions, and the backup " +
                                "archive sits in the shared Downloads folder. One tap asks " +
                                "Android for the storage access the restore needs."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (neededPermissions.isEmpty() || permissionsReady) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (neededPermissions.isEmpty()) {
                                "Nothing to grant on this Android version"
                            } else {
                                "Permissions ready"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    Button(
                        onClick = { permissionLauncher.launch(neededPermissions.toTypedArray()) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Step 2 — Check the permissions")
                    }
                    if (permissionDeniedOnce) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null),
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Open app settings")
                        }
                    }
                }
            }

            // ---- Step 3 — install the rollback version & load the data ----
            StepCard(
                stepTitle = "3 · Install the rollback version & load the data",
                container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            ) {
                val stateNow = restoreState
                Text(
                    text = when (stateNow) {
                        RestoreState.Running ->
                            "Restoring your data — unpacking the archive into this " +
                                "app's databases, settings and recordings…"
                        is RestoreState.Success ->
                            "Restored ${stateNow.fileCount} file(s) — restarting " +
                                "oneCR into the recovered data…"
                        is RestoreState.Failed ->
                            "The restore failed: ${stateNow.message} The archive " +
                                "was not changed — retry, or pick it by hand from " +
                                "Downloads."
                        RestoreState.Idle ->
                            when {
                                pending != null ->
                                    "Your backup was found: ${pending.fileName} (in " +
                                        "Downloads). This app is the version you installed " +
                                        "from the APK — the button below loads the .zip " +
                                        "backup into it: recordings, settings and logs come " +
                                        "back, and the app restarts into the recovered data."
                                candidateFileName != null ->
                                    "Your backup is waiting: $candidateFileName (in " +
                                        "Downloads) — but this fresh install cannot open it " +
                                        "yet (the pre-uninstall archive belongs to nobody " +
                                        "after the uninstall). Step 2's grant may be enough; " +
                                        "if it is not, the button below opens the system " +
                                        "file picker — pick the .zip, and it loads straight " +
                                        "into this app."
                                else ->
                                    "No backup was found in Downloads. The button opens " +
                                        "the system file picker: pick the oneCR-data-backup " +
                                        ".zip you saved, and it loads straight into this " +
                                        "app — recordings, settings and logs come back."
                            }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 2,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
                when (stateNow) {
                    RestoreState.Running -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    is RestoreState.Success -> Unit

                    is RestoreState.Failed -> Unit

                    RestoreState.Idle -> {
                        Button(
                            onClick = {
                                if (pending != null) {
                                    runRestore(pending, null)
                                } else {
                                    safLauncher.launch(arrayOf("application/zip"))
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.History,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                if (pending != null) {
                                    "Step 3 — Load data from the .zip backup"
                                } else {
                                    "Step 3 — Pick the backup .zip & load the data"
                                },
                            )
                        }
                        if (pending != null) {
                            TextButton(onClick = {
                                safLauncher.launch(arrayOf("application/zip"))
                            }) {
                                Text("Pick a different backup file instead")
                            }
                        }
                    }
                }
            }

            // ---- the honest way out ----
            Text(
                text = "Rolled back on purpose and starting empty? Skip is safe: the " +
                    "backup archive stays in your Downloads folder either way, and " +
                    "you can load it any time from Settings → Roll back → " +
                    "\u201cRestore a data backup\u201d.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        val markName = pending?.fileName ?: candidateFileName
                        markName?.let { RollbackDataBackup.markRestored(context, it) }
                    }
                    onDismiss()
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Start fresh instead")
            }
        }
    }
}

@Composable
private fun StepCard(
    stepTitle: String,
    container: Color,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = container,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stepTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

/**
 * Marks a SAF-picked archive restored (the marker only — the file itself
 * stays in Downloads, because the picker granted a stream, not ownership).
 */
private fun markRestoredForPick(context: Context, uri: Uri) {
    val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: return
    RollbackDataBackup.markRestored(context, name)
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

/**
 * v0.3.22: once the data is back, the rollback APK in Downloads has done its
 * job — delete the leftover rows best-effort (the user's "APK file saved in
 * the device" complaint). On Android 10+ a fresh install rarely owns those
 * rows (DownloadManager contributed them), so this is quiet best-effort; the
 * file simply stays where a ROM refuses the delete.
 */
private fun deleteLeftoverRollbackApks(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.delete(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${android.provider.MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
                arrayOf("oneCR-v%.apk"),
            )
        } else {
            @Suppress("DEPRECATION")
            val downloads = android.os.Environment
                .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            downloads?.listFiles { f -> f.isFile && f.name.startsWith("oneCR-v") }
                ?.forEach { it.delete() }
        }
    }
}
