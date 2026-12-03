package com.lmalakar.onecr.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.PillChip

/**
 * Plain UI models for the rollback sheet (v0.3.11). Kept in the feature
 * module so :app can map its richer coordinator state onto them without a
 * reverse dependency — the same pattern the About page's [UpdateCheckUi]
 * established in v0.3.5.
 */

/** One published release in the rollback picker. */
data class RollbackVersionUi(
    val version: String,
    /** ISO publish date, shown as the plain first ten characters. */
    val publishedAt: String,
    /** The release page on GitHub, opened by the row's long-press-less link. */
    val releaseUrl: String,
    /** Direct APK download URL — handed back to :app on confirmation. */
    val apkUrl: String,
    /** True when this version is the one currently installed. */
    val isCurrent: Boolean,
    /** True when this version is NEWER than the installed one. */
    val isNewer: Boolean,
)

sealed interface RollbackCatalogUi {
    data object Idle : RollbackCatalogUi
    data object Loading : RollbackCatalogUi
    data class Loaded(val releases: List<RollbackVersionUi>) : RollbackCatalogUi
    /** [noAnswer] true = GitHub never answered; false = answered, nothing installable. */
    data class Failed(val noAnswer: Boolean) : RollbackCatalogUi
}

/** Download progress for the confirmed rollback target. */
data class RollbackProgressUi(
    val running: Boolean,
    val bytes: Long,
    val totalBytes: Long?,
    val done: Boolean,
    val failed: Boolean,
    val message: String,
)

/**
 * The rollback sheet (v0.3.11): every release oneCR has ever published,
 * fetched live from GitHub, with the installed version marked. Picking an
 * older version warns TWICE — the first dialog explains what a downgrade
 * costs (re-introduced bugs, data written by newer versions, and Android's
 * downgrade block), the second asks for the final confirmation — before the
 * download starts. The sheet shows live progress and hands the APK to the
 * system installer exactly like the update page does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollbackSheet(
    catalog: RollbackCatalogUi,
    progress: RollbackProgressUi?,
    currentVersion: String,
    onLoadVersions: (force: Boolean) -> Unit,
    onRollbackTo: (RollbackVersionUi) -> Unit,
    onRetryDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    // The list loads itself the first time the sheet opens (and stays cached
    // in the coordinator afterwards — re-opening never re-fetches).
    LaunchedEffect(Unit) { onLoadVersions(false) }

    // Two-step confirmation: the first dialog warns, the second asks again.
    var pending by remember { mutableStateOf<RollbackVersionUi?>(null) }
    var confirmingAgain by remember { mutableStateOf(false) }

    val chosen = pending
    if (chosen != null && !confirmingAgain) {
        RollbackWarningDialog(
            version = chosen,
            currentVersion = currentVersion,
            onCancel = { pending = null },
            onContinue = { confirmingAgain = true },
        )
    }
    if (chosen != null && confirmingAgain) {
        RollbackConfirmDialog(
            version = chosen,
            currentVersion = currentVersion,
            onCancel = {
                confirmingAgain = false
                pending = null
            },
            onConfirm = {
                confirmingAgain = false
                val target = chosen
                pending = null
                onRollbackTo(target)
            },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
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
                )
                Column {
                    Text(
                        "Roll back oneCR",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Every version published on GitHub",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // The download card for the confirmed rollback — progress, the
            // installer hand-off, or the failure with a retry. The version
            // list stays below it, so switching versions stays one tap away.
            if (progress != null) {
                RollbackProgressCard(
                    progress = progress,
                    onRetry = onRetryDownload,
                )
            }

            when (val state = catalog) {
                RollbackCatalogUi.Idle, RollbackCatalogUi.Loading -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.size(12.dp))
                    Text(
                        "Fetching the release list…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }

                is RollbackCatalogUi.Failed -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (state.noAnswer) {
                                    "Couldn't reach GitHub — check your connection."
                                } else {
                                    "GitHub answered, but no published release carries an APK."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        TextButton(onClick = { onLoadVersions(true) }) { Text("Try again") }
                    }
                }

                is RollbackCatalogUi.Loaded -> VersionList(
                    releases = state.releases,
                    currentVersion = currentVersion,
                    downloading = progress?.running == true,
                    onSelect = { pending = it },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun VersionList(
    releases: List<RollbackVersionUi>,
    currentVersion: String,
    downloading: Boolean,
    onSelect: (RollbackVersionUi) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(releases, key = { it.version }) { release ->
            RollbackRow(
                release = release,
                newest = release.version == releases.first().version,
                downloading = downloading,
                onClick = { onSelect(release) },
            )
        }
        item {
            Text(
                text = "Versions older than this build re-introduce fixed bugs. " +
                    "Pick one only if the current release misbehaves for you.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun RollbackRow(
    release: RollbackVersionUi,
    newest: Boolean,
    downloading: Boolean,
    onClick: () -> Unit,
) {
    val enabled = !release.isCurrent && !downloading
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Icon(
            imageVector = if (release.isCurrent) {
                Icons.Filled.CheckCircle
            } else {
                Icons.Filled.Download
            },
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = when {
                release.isCurrent -> MaterialTheme.colorScheme.primary
                enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            },
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "v${release.version}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled || release.isCurrent) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (release.publishedAt.isNotEmpty()) {
                Text(
                    text = "Published ${release.publishedAt.take(10)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (newest) PillChip("Latest", emphasized = true)
        if (release.isCurrent) PillChip("Installed")
    }
}

@Composable
private fun RollbackProgressCard(
    progress: RollbackProgressUi,
    onRetry: () -> Unit,
) {
    val pct = progress.totalBytes?.let { if (it > 0) progress.bytes.toFloat() / it else null }
    when {
        progress.running -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = if (pct != null) {
                            "Downloading… ${(pct * 100).toInt()}%"
                        } else {
                            "Downloading…"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = if (progress.totalBytes != null && progress.totalBytes > 0) {
                            "${progress.bytes / 1_000} kB / ${progress.totalBytes / 1_000} kB"
                        } else {
                            "${progress.bytes / 1_000} kB"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { pct ?: 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        progress.done -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            // v0.3.11: the finished state finally renders something — before,
            // the card vanished the instant the download completed and the
            // sheet sat there silently until the installer appeared on top.
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Downloaded — opening the installer…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        progress.failed -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = "Download failed — ${progress.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                TextButton(onClick = onRetry) { Text("Try again") }
            }
        }
    }
}

/**
 * Warning one of two: what rolling back actually costs. Shown the moment a
 * user taps an older version in the rollback sheet.
 */
@Composable
private fun RollbackWarningDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    val older = !version.isNewer && !version.isCurrent
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(imageVector = Icons.Filled.History, contentDescription = null) },
        title = { Text("Install oneCR v${version.version}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (older) {
                    Text("v${version.version} is older than your v$currentVersion.")
                    Text(
                        "Rolling back re-introduces bugs fixed since then. Anything written " +
                            "by newer versions — settings, logs, recordings — may not survive.",
                    )
                    Text(
                        "Android also usually refuses to install an older version over a newer " +
                            "one. If the install is blocked, uninstall oneCR first — that " +
                            "deletes all local data — then install this version again.",
                    )
                } else {
                    Text("You are about to install a different version of oneCR.")
                    Text(
                        "The APK downloads from GitHub and opens in the system installer. " +
                            "Your data usually survives, but a backup habit never hurts.",
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onContinue) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}

/**
 * Warning two of two: the final confirmation. Deliberately plain — one
 * question, one irreversible verb — so the second tap is a decision, not a
 * reflex.
 */
@Composable
private fun RollbackConfirmDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text("Are you sure?") },
        text = {
            Text(
                "You are about to download oneCR v${version.version} and replace your " +
                    "v$currentVersion with it. This cannot be undone automatically.",
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text("Yes, roll back") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Keep v$currentVersion") }
        },
    )
}
