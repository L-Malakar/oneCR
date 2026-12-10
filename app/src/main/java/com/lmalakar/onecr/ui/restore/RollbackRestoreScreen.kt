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
import androidx.compose.material.icons.filled.FolderOpen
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
 * v0.3.23 — the restore screen: ONE purpose, ONE primary button.
 *
 * The v0.3.22 wizard framed the post-rollback restore as "steps 2 and 3 of
 * three" — a numbering that made sense only inside the sheet of the version
 * that was just uninstalled, and left the freshly installed user reading
 * instructions about buttons that live somewhere else. The user's verdict
 * on the whole flow was final ("this is the worst version"), so v0.3.23
 * rebuilds it around what the user actually wants NOW: my data, one tap.
 *
 * This screen covers every way a backup can reach a freshly installed
 * oneCR (docs/ROLLBACK-PLAN.md §4):
 *
 *  - PUSHED by the rollback helper (v0.3.23's guided way): the helper
 *    launched oneCR with the backup's content URI in the launch extras —
 *    the screen says the data arrived and one button loads it;
 *  - FOUND in Downloads (the manual way): probed on first launch; readable
 *    archives load directly (Android 8–12 with the grant), unreadable ones
 *    (the usual Android 13+ orphan case) route through the system file
 *    picker, which needs no permission on ANY Android version;
 *  - PICKED any time: Settings → Roll back → "Restore a data backup" opens
 *    this same screen's file-picker route — the door that never closes.
 *
 * The restore itself runs ONLY on a tap. The idempotence marker still
 * guards every path, so a restore that already happened is never offered
 * twice, and a "start fresh" dismissal keeps the archive in Downloads.
 */
private sealed interface RestoreState {
    data object Idle : RestoreState
    data object Running : RestoreState
    data class Success(val fileCount: Int) : RestoreState
    data class Failed(val message: String) : RestoreState
}

/** What the helper pushed into this launch, deduped by MainActivity. */
data class PushedBackup(val uri: Uri, val version: String)

@Composable
fun RollbackRestoreScreen(
    /** The helper's push — the freshest instruction, shown first. */
    pushed: PushedBackup?,
    /** A READABLE archive in Downloads (the direct restore route). */
    pending: RollbackDataBackup.PendingRestore?,
    /** An EXISTING backup this install cannot open yet (the usual Android 10+ reinstall). */
    candidateFileName: String?,
    /** Bumped on every activity resume — forces a fresh permission read. */
    resumeTick: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var restoreState by remember { mutableStateOf<RestoreState>(RestoreState.Idle) }

    // ---- the permission this Android version could still ask for ----
    val neededPermissions = remember {
        when {
            // Android 13+ stopped granting blanket Downloads access on
            // purpose; the restore reads through SAF instead — nothing to ask.
            Build.VERSION.SDK_INT >= 33 -> emptyList<String>()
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

    fun runRestore(source: RollbackDataBackup.PendingRestore?, uri: Uri?) {
        if (restoreState is RestoreState.Running) return
        restoreState = RestoreState.Running
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                when {
                    uri != null -> RollbackDataBackup.restoreBackup(context, uri).map { count ->
                        if (source == null) markRestoredForPick(context, uri)
                        count
                    }

                    source != null -> RollbackDataBackup.restorePending(context, source)
                    else -> Result.failure(IllegalStateException("nothing to restore"))
                }
            }
            result.fold(
                onSuccess = { count ->
                    withContext(Dispatchers.IO) {
                        // v0.3.23: the data is back — the whole backup family
                        // is marked restored and the Downloads copies are
                        // deleted best-effort, so no lingering archive can
                        // raise this screen again on the next launch (the
                        // helper push restores a DIFFERENT name than the
                        // Downloads archive).
                        RollbackDataBackup.finalizeAllBackups(context)
                        // Best-effort: the rollback APK that carried the
                        // install is no longer needed once the data is back.
                        deleteLeftoverRollbackApks(context)
                    }
                    restoreState = RestoreState.Success(count)
                    delay(1200)
                    RollbackDataBackup.restartProcess(context)
                },
                onFailure = {
                    restoreState = RestoreState.Failed(it.message ?: "the archive could not be restored")
                },
            )
        }
    }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) runRestore(null, uri)
    }

    val directLoad: () -> Unit = {
        when {
            pushed != null -> runRestore(null, pushed.uri)
            pending != null -> runRestore(pending, null)
            else -> safLauncher.launch(arrayOf("application/zip"))
        }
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
                        text = if (pushed != null) {
                            "Your data arrived"
                        } else {
                            "Your data is waiting"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "This oneCR was just installed. Your recordings, settings " +
                            "and logs are one tap away — load them and the app restarts " +
                            "into the recovered data, exactly where you left it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- where the backup is, in plain words ----
            val stateNow = restoreState
            if (stateNow !is RestoreState.Running && stateNow !is RestoreState.Success) {
                StepCard(
                    title = when {
                        pushed != null -> "From the rollback helper"
                        pending != null -> "From your Downloads folder"
                        candidateFileName != null -> "In your Downloads folder"
                        else -> "Pick the backup file"
                    },
                    container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                ) {
                    Text(
                        text = when {
                            pushed != null ->
                                "The oneCR Rollback Helper handed over the data backup it " +
                                    "carried through the uninstall" +
                                    (if (pushed.version.isNotEmpty()) " (taken on v${pushed.version})" else "") +
                                    ". The button below loads it into this app right now."
                            pending != null ->
                                "Found: ${pending.fileName}. The button below loads it into " +
                                    "this app right now."
                            candidateFileName != null ->
                                "Found: $candidateFileName — but this fresh install cannot " +
                                    "open it yet (Android orphans a Downloads file when its " +
                                    "app is uninstalled). Grant access below, or simply pick " +
                                    "the file — the picker needs no permission at all."
                            else ->
                                "No backup was found on its own. Pick the " +
                                    "oneCR-data-backup .zip you saved, and it loads straight " +
                                    "into this app."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // ---- the one primary button ----
            when (stateNow) {
                RestoreState.Running -> {
                    StepCard(title = "Loading your data…", container = MaterialTheme.colorScheme.surfaceVariant) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "Unpacking the archive into this app's databases, " +
                                "settings and recordings…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is RestoreState.Success -> {
                    StepCard(title = "Done", container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)) {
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
                                text = "Restored ${stateNow.fileCount} file(s) — restarting " +
                                    "oneCR into the recovered data…",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                is RestoreState.Failed -> {
                    StepCard(title = "The restore failed", container = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)) {
                        Text(
                            text = "${stateNow.message}. The archive was not changed — retry " +
                                "below, or pick the file by hand.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Button(onClick = directLoad, modifier = Modifier.fillMaxWidth()) {
                            Text("Retry — Load my data")
                        }
                    }
                }

                RestoreState.Idle -> {
                    // The permission route only matters when the found
                    // archive is unreadable AND this Android version can
                    // still grant something that would fix it.
                    if (candidateFileName != null && pushed == null && pending == null &&
                        neededPermissions.isNotEmpty() && !permissionsReady
                    ) {
                        StepCard(title = "One permission first", container = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(
                                text = if (permissionDeniedOnce) {
                                    "The permission was refused. Without it the app cannot " +
                                        "read the backup archive from Downloads — grant it " +
                                        "below, or skip straight to the file picker, which " +
                                        "needs no permission."
                                } else {
                                    "A fresh install starts with no permissions, and the " +
                                        "backup archive sits in the shared Downloads folder. " +
                                        "One tap asks Android for the access the direct " +
                                        "load needs — or skip it and pick the file instead."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    permissionLauncher.launch(neededPermissions.toTypedArray())
                                }) {
                                    Icon(
                                        imageVector = Icons.Filled.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Grant access")
                                }
                                if (permissionDeniedOnce) {
                                    OutlinedButton(onClick = {
                                        runCatching {
                                            context.startActivity(
                                                android.content.Intent(
                                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                    Uri.fromParts("package", context.packageName, null),
                                                )
                                            )
                                        }
                                    }) {
                                        Icon(
                                            imageVector = Icons.Filled.Settings,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text("App settings")
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = directLoad,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            when {
                                pushed != null -> "Load my data"
                                pending != null -> "Load my data"
                                else -> "Pick the backup file & load my data"
                            },
                        )
                    }
                    OutlinedButton(
                        onClick = { safLauncher.launch(arrayOf("application/zip")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            if (pushed != null || pending != null) {
                                "Pick a different backup file instead"
                            } else {
                                "Pick the backup file by hand"
                            },
                        )
                    }
                }
            }

            // ---- the honest way out ----
            if (restoreState is RestoreState.Idle) {
                Text(
                    text = "Rolled back on purpose and starting empty? Skip is safe: the " +
                        "backup archive stays in Downloads either way, and you can load " +
                        "it any time from Settings → Roll back → “Restore a data backup”.",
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
}

@Composable
private fun StepCard(
    title: String,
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
                text = title,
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
