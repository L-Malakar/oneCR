package com.lmalakar.onecr.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.MarkdownText
import com.lmalakar.onecr.core.designsystem.component.PillChip
import com.lmalakar.onecr.core.designsystem.component.rememberCredentialGate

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
    /**
     * The release body (markdown as written on GitHub) — v0.3.12: the row's
     * **More** button renders it instead of making the user leave the app.
     */
    val releaseNotes: String,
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
    /** v0.3.12: which version the bar is streaming — "Downloading v0.3.9…". */
    val version: String?,
    val running: Boolean,
    val bytes: Long,
    val totalBytes: Long?,
    val done: Boolean,
    val failed: Boolean,
    val message: String,
)

/** Why the system installer would refuse the rollback, v0.3.12. */
enum class RollbackBlockReasonUi { DOWNGRADE, SIGNATURE }

/**
 * v0.3.16: mirrors :app's BridgeInstallState — the BRIDGE way's
 * `pm install -r -d` step, tracked for the sheet's card.
 */
sealed interface BridgeInstallUi {
    data object Idle : BridgeInstallUi
    data object Installing : BridgeInstallUi
    data object Done : BridgeInstallUi
    data class Failed(val message: String) : BridgeInstallUi
}

/**
 * v0.3.16: mirrors RollbackDataBackup.BackupState — the data lifeline that
 * archives everything into Downloads before an uninstall-first rollback.
 */
sealed interface BackupStateUi {
    data object Idle : BackupStateUi
    data object Creating : BackupStateUi
    data class Done(val fileName: String) : BackupStateUi
    data class Failed(val message: String) : BackupStateUi
}

/**
 * v0.3.16: which slice of the catalog a sheet shows. The user asked for a
 * clean split — the ROLLBACK page lists only versions OLDER than the
 * installed one, the UPDATE page (same layout, same behavior) lists only
 * NEWER ones, and the update-page's "Other versions" keeps the full list.
 */
enum class RollbackSheetFilter { ALL, NEWER_ONLY, OLDER_ONLY }

/**
 * v0.3.13: the way the user picked for this rollback — mirrors :app's
 * RollbackMethod. The chooser only appears for targets Android refuses (an
 * older version): every route then ends in an uninstall, and the user picks
 * WHO runs it and WHO opens the next installer. Forward installs keep the
 * direct flow (no chooser, no uninstall needed).
 *
 * v0.3.14: DIRECT is gone — the raw install of an older APK can only fail
 * (Android's "App not installed"), so the sheet stops offering it. Two
 * testable ways remain: the helper app and the manual Downloads route.
 */
enum class RollbackMethodUi { BRIDGE, HELPER, MANUAL }

/**
 * A rollback Android will refuse in place (older versionCode, or a different
 * signing key). Rendered as the sheet's guided card: what happened, what the
 * uninstall costs, and where the APK waits.
 */
data class RollbackBlockedUi(
    val version: String,
    val reason: RollbackBlockReasonUi,
    /** True when the APK is waiting in the public Downloads folder. */
    val apkInDownloads: Boolean,
    val releaseUrl: String,
)

/**
 * The rollback sheet (v0.3.11): every release oneCR has ever published,
 * fetched live from GitHub, with the installed version marked. Picking an
 * older version warns TWICE — the first dialog explains what a downgrade
 * costs (re-introduced bugs, data written by newer versions, and Android's
 * downgrade block), the second asks for the final confirmation — before the
 * download starts.
 *
 * v0.3.12 completes the flow: the APK downloads through the system
 * DownloadManager (its notification, titled "oneCR v<x>", survives the app's
 * own uninstall), the download bar says which version is streaming, every
 * row gains a **More** button that renders that release's notes as markdown,
 * and an install Android would refuse no longer dead-ends on the system's
 * "App not installed" dialog — the sheet explains the uninstall-and-reinstall
 * route and offers the uninstall in one tap.
 *
 * v0.3.13 turns that route into a choice: after the two warnings, a chooser
 * lets the user pick HOW the downgrade is performed — the helper-app dance
 * (a bundled second app uninstalls oneCR, then opens the installer itself,
 * the most automatic way) or the manual Downloads route (oneCR uninstalls,
 * the user taps the APK afterwards). v0.3.14 removes the direct-install
 * test option (it can only fail) and labels every row with its real
 * action: **Update** for newer targets, **Roll back** for older ones.
 *
 * v0.3.15 declutters what had grown organically: every version row now
 * carries exactly one labeled action button (color-coded — blue-toned for
 * an update, red-outlined for a roll back) with the notes behind a single
 * ⓘ-style icon, the blocked card's four stacked actions collapse to one
 * full-width destructive button plus two quiet side-by-side options, and
 * the forced uninstall verifies the phone's main user through the device
 * credential gate before Android is asked anything.
 *
 * v0.3.16 completes the data story and the way list:
 *
 *  - a new **Automatic — keeps your data** way runs `pm install -r -d`
 *    through the privilege bridge: an in-place downgrade, exactly like an
 *    update, with every byte of app data left where it is. It is the
 *    recommended choice whenever the bridge answers;
 *  - the two uninstall-first ways (helper, manual) now take a **data
 *    backup** first — oneCR archives its recordings, settings and logs into
 *    Downloads before anything destructive can run, and the sheet shows the
 *    archive's name so the user knows where it landed;
 *  - the final confirmation of an OLDER target runs the device credential
 *    gate — the phone's own lock screen verifies the user BEFORE the way
 *    chooser even opens, not just before the uninstall;
 *  - the [filter] slices the catalog: NEWER_ONLY renders the update page's
 *    twin (every row "Update"), OLDER_ONLY the rollback page (every row
 *    "Roll back"), ALL the full catalog for "Other versions".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollbackSheet(
    catalog: RollbackCatalogUi,
    progress: RollbackProgressUi?,
    blocked: RollbackBlockedUi?,
    currentVersion: String,
    method: RollbackMethodUi?,
    helperInstalled: Boolean,
    onLoadVersions: (force: Boolean) -> Unit,
    onRollbackTo: (RollbackVersionUi, RollbackMethodUi?) -> Unit,
    onRetryDownload: () -> Unit,
    onOpenInstaller: () -> Unit,
    onUninstall: () -> Unit,
    onInstallHelper: () -> Unit,
    onOpenHelper: () -> Unit,
    onOpenDownloads: () -> Unit,
    onUseHelperInstead: () -> Unit,
    onDismiss: () -> Unit,
    // ---- v0.3.16 ----
    /** Which slice of the catalog this sheet renders (update / rollback / all). */
    filter: RollbackSheetFilter = RollbackSheetFilter.ALL,
    /** The privilege bridge could run the automatic in-place downgrade. */
    bridgeAvailable: Boolean = false,
    /** The BRIDGE way's install step, tracked when that way was picked. */
    bridgeInstall: BridgeInstallUi? = null,
    /** The data lifeline's progress for the uninstall-first ways. */
    backup: BackupStateUi? = null,
) {
    // The list loads itself the first time the sheet opens (and stays cached
    // in the coordinator afterwards — re-opening never re-fetches).
    LaunchedEffect(Unit) { onLoadVersions(false) }

    // Two-step confirmation: the first dialog warns, the second asks again.
    var pending by remember { mutableStateOf<RollbackVersionUi?>(null) }
    var confirmingAgain by remember { mutableStateOf(false) }

    // v0.3.13: the way-chooser state — only for targets Android refuses.
    var choosingMethod by remember { mutableStateOf<RollbackVersionUi?>(null) }
    // v0.3.16: the chooser starts on the recommended way — the bridge when
    // it answers, the helper otherwise.
    var chosenMethod by remember(bridgeAvailable) {
        mutableStateOf(if (bridgeAvailable) RollbackMethodUi.BRIDGE else RollbackMethodUi.HELPER)
    }

    // v0.3.12: the release whose notes the More button opened.
    var notesFor by remember { mutableStateOf<RollbackVersionUi?>(null) }

    // v0.3.15: the device-credential gate — the blocked card's "Uninstall
    // & continue" runs the phone's own verification before anything is
    // handed to Android.
    val credentialGate = rememberCredentialGate()
    fun withCredentialVerification(action: () -> Unit) {
        val gate = credentialGate
        if (gate == null) {
            action()
            return
        }
        gate.authenticate(
            title = "Verify it's you",
            subtitle = "Confirm with your fingerprint, face, PIN or pattern",
            onSuccess = action,
            onUnavailable = action,
            onCancelled = {},
        )
    }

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
                // v0.3.13: a target Android will refuse (older version) gets
                // the way-chooser — every route ends in an uninstall, and the
                // user picks who runs it. Forward installs skip the chooser.
                // v0.3.16: an OLDER target first proves the phone's owner
                // through the device credential gate — the destructive
                // rollback never begins unverified.
                if (target.isNewer || target.isCurrent) {
                    onRollbackTo(target, null)
                } else {
                    withCredentialVerification { choosingMethod = target }
                }
            },
        )
    }
    choosingMethod?.let { target ->
        RollbackMethodChooserDialog(
            version = target,
            currentVersion = currentVersion,
            bridgeAvailable = bridgeAvailable,
            selected = chosenMethod,
            onSelect = { chosenMethod = it },
            onCancel = { choosingMethod = null },
            onContinue = {
                choosingMethod = null
                onRollbackTo(target, chosenMethod)
            },
        )
    }
    notesFor?.let { release ->
        ReleaseNotesDialog(
            version = release,
            onClose = { notesFor = null },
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
                        text = when (filter) {
                            RollbackSheetFilter.NEWER_ONLY -> "Update oneCR"
                            RollbackSheetFilter.OLDER_ONLY -> "Roll back oneCR"
                            RollbackSheetFilter.ALL -> "oneCR versions"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when (filter) {
                            RollbackSheetFilter.NEWER_ONLY ->
                                "Newer releases — installed over the current build, data stays"
                            RollbackSheetFilter.OLDER_ONLY ->
                                "Older releases — current v$currentVersion"
                            RollbackSheetFilter.ALL ->
                                "Every version published on GitHub"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // v0.3.16: the data lifeline's progress — only ever started for
            // older targets (the bridge way never deletes anything, so it
            // never needs one). The line rides above the version list so it
            // stays visible no matter which card is showing.
            when (val b = backup) {
                BackupStateUi.Creating -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            "Backing up your data to Downloads…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                is BackupStateUi.Done -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "Data backup saved: $b.fileName (in Downloads) — restore it any " +
                                "time from Settings → Version.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                is BackupStateUi.Failed -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "Backup failed: ${b.message} — the rollback can still continue.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }

                BackupStateUi.Idle -> Unit

                // The param is nullable; outside a rollback nothing shows.
                null -> Unit
            }

            // The download card for the confirmed rollback — progress, the
            // way's next step, or the failure with a retry. When Android
            // refuses the install, the guided card replaces it: the blind
            // "App not installed" dead end is v0.3.11 history. The version
            // list stays below, so switching versions stays one tap away.
            if (blocked != null) {
                RollbackBlockedCard(
                    blocked = blocked,
                    currentVersion = currentVersion,
                    onUninstall = { withCredentialVerification(onUninstall) },
                    onUseHelperInstead = onUseHelperInstead,
                    onOpenDownloads = onOpenDownloads,
                )
            } else if (progress != null) {
                RollbackProgressCard(
                    progress = progress,
                    method = method,
                    helperInstalled = helperInstalled,
                    bridgeInstall = bridgeInstall,
                    onRetry = onRetryDownload,
                    onOpenInstaller = onOpenInstaller,
                    onInstallHelper = onInstallHelper,
                    onOpenHelper = onOpenHelper,
                    onUseHelperInstead = onUseHelperInstead,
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
                    filter = filter,
                    onSelect = { pending = it },
                    onShowNotes = { notesFor = it },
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
    filter: RollbackSheetFilter,
    onSelect: (RollbackVersionUi) -> Unit,
    onShowNotes: (RollbackVersionUi) -> Unit,
) {
    // v0.3.16: the slice — the update page lists only NEWER releases, the
    // rollback page only OLDER ones, "Other versions" everything. The
    // current build is never an actionable row on the sliced pages.
    val shown = when (filter) {
        RollbackSheetFilter.ALL -> releases
        RollbackSheetFilter.NEWER_ONLY -> releases.filter { it.isNewer }
        RollbackSheetFilter.OLDER_ONLY -> releases.filter { !it.isNewer && !it.isCurrent }
    }
    if (shown.isEmpty()) {
        Text(
            text = when (filter) {
                RollbackSheetFilter.NEWER_ONLY ->
                    "No newer releases — you are on the newest published version."
                RollbackSheetFilter.OLDER_ONLY ->
                    "No older releases — every published version is at least as new as yours."
                RollbackSheetFilter.ALL ->
                    "No published releases carry an installable APK yet."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 24.dp),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(shown, key = { it.version }) { release ->
            RollbackRow(
                release = release,
                newest = release.version == releases.first().version,
                downloading = downloading,
                onClick = { onSelect(release) },
                onShowNotes = { onShowNotes(release) },
            )
        }
        item {
            Text(
                text = when (filter) {
                    RollbackSheetFilter.OLDER_ONLY ->
                        "Versions older than this build re-introduce fixed bugs. Pick one only " +
                            "if the current release misbehaves for you."
                    else ->
                        "Every release is fetched live from GitHub — nothing is stored anywhere else."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
        }
    }
}

/**
 * One release row, v0.3.15's layout: icon, version + date (with the Latest
 * tag inline beside the name), then a trailing column with exactly TWO
 * controls in fixed positions — the row's action button on top, the notes
 * icon under it. The action is color-coded by what it does: a filled tonal
 * blue-toned button for an Update (safe, in place), a red-outlined one for
 * a Roll back (an uninstall is coming), a quiet Installed chip for the
 * running build. Every row reads the same way, so tapping the wrong button
 * is a choice, not an accident.
 */
@Composable
private fun RollbackRow(
    release: RollbackVersionUi,
    newest: Boolean,
    downloading: Boolean,
    onClick: () -> Unit,
    onShowNotes: () -> Unit,
) {
    val enabled = !release.isCurrent && !downloading
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 4.dp),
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
        // The identity column owns the remaining width; the two trailing
        // controls stay fixed-width on the right.
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                // v0.3.15: the Latest tag moved INLINE beside the name —
                // a trailing chip plus an action button plus More was the
                // three-cargo row the old layout had grown into.
                if (newest) PillChip("Latest", emphasized = true)
            }
            if (release.publishedAt.isNotEmpty()) {
                Text(
                    text = "Published ${release.publishedAt.take(10)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // The trailing column: one action, one icon — same order every row.
        Column(horizontalAlignment = Alignment.End) {
            when {
                release.isCurrent -> PillChip("Installed")

                // v0.3.14: the row's action, labeled by what it actually
                // does. v0.3.15: it became a real button in the row's fixed
                // right slot, colored by its direction — tonal for the safe
                // in-place update, red-outlined for the destructive roll
                // back (an uninstall is coming).
                release.isNewer -> FilledTonalButton(
                    onClick = onClick,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 32.dp),
                ) {
                    Text("Update", style = MaterialTheme.typography.labelMedium)
                }

                else -> OutlinedButton(
                    onClick = onClick,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 32.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("Roll back", style = MaterialTheme.typography.labelMedium)
                }
            }
            // v0.3.12 → v0.3.15: the notes control shrank from a labeled
            // text button to a single icon button under the action — always
            // tappable, even on the installed row: reading is free.
            IconButton(
                onClick = onShowNotes,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreHoriz,
                    contentDescription = "Release notes",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * v0.3.12: one release's notes, rendered as GitHub-flavoured markdown —
 * headings, lists, links, code. Empty bodies (the web-page fallback sources
 * carry none) point at the release page instead of showing a blank sheet.
 */
@Composable
private fun ReleaseNotesDialog(
    version: RollbackVersionUi,
    onClose: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(imageVector = Icons.Filled.MoreHoriz, contentDescription = null) },
        title = { Text("What's new in v${version.version}") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (version.releaseNotes.isBlank()) {
                    Text(
                        text = "The notes for this release live on its GitHub page.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    MarkdownText(markdown = version.releaseNotes)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = {
                runCatching { uriHandler.openUri(version.releaseUrl) }
            }) { Text("View on GitHub") }
        },
    )
}

@Composable
private fun RollbackProgressCard(
    progress: RollbackProgressUi,
    method: RollbackMethodUi?,
    helperInstalled: Boolean,
    bridgeInstall: BridgeInstallUi?,
    onRetry: () -> Unit,
    onOpenInstaller: () -> Unit,
    onInstallHelper: () -> Unit,
    onOpenHelper: () -> Unit,
    onUseHelperInstead: () -> Unit,
) {
    val pct = progress.totalBytes?.let { if (it > 0) progress.bytes.toFloat() / it else null }
    // v0.3.16: once the BRIDGE way owns the rollback, its install card takes
    // over the moment the download is done — the shell is the last mile.
    if (method == RollbackMethodUi.BRIDGE && bridgeInstall != null && bridgeInstall != BridgeInstallUi.Idle) {
        BridgeInstallCard(
            state = bridgeInstall,
            version = progress.version.orEmpty(),
            downloading = progress.running,
            pct = pct,
            bytes = progress.bytes,
            totalBytes = progress.totalBytes,
            onUseHelperInstead = onUseHelperInstead,
        )
        return
    }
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
                    // v0.3.12: the bar names its version — six simultaneous
                    // candidates above it make "Downloading…" ambiguous.
                    Text(
                        text = when (val v = progress.version) {
                            null -> if (pct != null) "Downloading… ${(pct * 100).toInt()}%" else "Downloading…"
                            else -> if (pct != null) "Downloading v$v… ${(pct * 100).toInt()}%" else "Downloading v$v…"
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

        progress.done -> when {
            // v0.3.13 helper way, helper missing: the one-time setup card —
            // the helper APK is bundled in this build, no GitHub detour.
            method == RollbackMethodUi.HELPER && !helperInstalled -> Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "One-time setup: install the rollback helper",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "The v${progress.version.orEmpty()} APK is downloaded and waiting. The " +
                            "helper is a tiny companion app that uninstalls oneCR, then " +
                            "opens the v${progress.version.orEmpty()} installer by itself — Android only allows " +
                            "a downgrade when a second app survives the uninstall.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onInstallHelper, modifier = Modifier.fillMaxWidth()) {
                        Text("Install rollback helper")
                    }
                    Text(
                        text = "The moment the helper is installed, the rollback continues " +
                            "automatically — no second tap.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // v0.3.13 helper way, helper present: hand the APK over.
            method == RollbackMethodUi.HELPER -> Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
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
                            text = "Ready — hand off to the rollback helper",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Text(
                        text = "The helper will ask you to uninstall oneCR (Android deletes " +
                            "the current build and all its data), then open the " +
                            "v${progress.version.orEmpty()} installer on its own. You confirm both steps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Button(onClick = onOpenHelper, modifier = Modifier.fillMaxWidth()) {
                        Text("Start rollback via helper")
                    }
                }
            }

            else -> Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                // v0.3.11: the finished state finally renders something — before,
                // the card vanished the instant the download completed and the
                // sheet sat there silently until the installer appeared on top.
                // v0.3.12: a relaunch button, for when the installer was
                // dismissed and the APK needs handing over again.
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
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
                            text = if (progress.version != null) {
                                "v${progress.version} downloaded — opening the installer…"
                            } else {
                                "Downloaded — opening the installer…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    TextButton(onClick = onOpenInstaller) { Text("Open installer") }
                }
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
 * v0.3.16: the BRIDGE way's install card. The shell is running
 * `pm install -r -d` — an in-place downgrade with the data untouched — and
 * Android restarts oneCR by itself when the replace lands. A failure keeps
 * every option open: the same APK can still go the helper or manual route.
 */
@Composable
private fun BridgeInstallCard(
    state: BridgeInstallUi,
    version: String,
    downloading: Boolean,
    pct: Float?,
    bytes: Long,
    totalBytes: Long?,
    onUseHelperInstead: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = when (state) {
            BridgeInstallUi.Done -> MaterialTheme.colorScheme.primaryContainer
            is BridgeInstallUi.Failed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
                BridgeInstallUi.Idle -> Unit

                BridgeInstallUi.Installing -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.size(10.dp))
                        Text(
                            if (downloading) "Downloading v$version…" else "Installing v$version in place…",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    if (downloading) {
                        LinearProgressIndicator(progress = { pct ?: 0f }, modifier = Modifier.fillMaxWidth())
                        Text(
                            if (totalBytes != null && totalBytes > 0) {
                                "$bytes / $totalBytes kB"
                            } else {
                                "$bytes kB"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "The privilege bridge installs the older version OVER this one — no " +
                            "uninstall happens and every recording, setting and log stays " +
                            "exactly where it is. oneCR restarts by itself when it lands.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                BridgeInstallUi.Done -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            "v$version installed — oneCR is restarting",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Text(
                        "The downgrade replaced the app in place: all your data is untouched, " +
                            "exactly like an update — just in the other direction.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                is BridgeInstallUi.Failed -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            "The bridge could not install it — ${state.message}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    Text(
                        "Nothing was changed — the current build and its data are still in place. " +
                            "The downloaded APK is waiting in Downloads; you can still use the " +
                            "helper way (its data backup is taken automatically).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Button(onClick = onUseHelperInstead, modifier = Modifier.fillMaxWidth()) {
                        Text("Use the helper instead")
                    }
                }
            }
        }
    }
}

/**
 * v0.3.12: the guided card for a rollback Android refuses in place. v0.3.11
 * handed the APK to the installer regardless and left the user on the
 * system's bare "App not installed" dialog with nothing but a Done button.
 * This card explains the actual rule, prices the uninstall honestly (all
 * recordings and settings — they live in the app's private storage), and
 * points at the APK waiting in Downloads.
 */
@Composable
private fun RollbackBlockedCard(
    blocked: RollbackBlockedUi,
    currentVersion: String,
    onUninstall: () -> Unit,
    onUseHelperInstead: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = "Android blocks this install",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = when (blocked.reason) {
                    RollbackBlockReasonUi.SIGNATURE ->
                        "v${blocked.version} is signed with a different key than the installed " +
                            "v$currentVersion — Android only replaces an app with a build from " +
                            "the same key."
                    RollbackBlockReasonUi.DOWNGRADE ->
                        "v${blocked.version} is older than the installed v$currentVersion — " +
                            "Android refuses to install an older version over a newer one " +
                            "(the \"App not installed\" error)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = "oneCR must be uninstalled first, which deletes everything the app " +
                    "stores privately — every recording and every setting. Nothing is " +
                    "backed up anywhere, so copy out anything you cannot lose before you " +
                    "continue. Your phone verifies it's you before the uninstall opens.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = if (blocked.apkInDownloads) {
                    "The v${blocked.version} APK is saved as oneCR-v${blocked.version}.apk in your " +
                        "Downloads folder. After the uninstall finishes, tap the oneCR download " +
                        "notification (or the file in Downloads) to install it."
                } else {
                    "After the uninstall, download oneCR-v${blocked.version}.apk from GitHub and " +
                        "install it."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            // v0.3.15: one full-width destructive button, then the two
            // secondary options side by side beneath it — the old card stacked
            // four actions in mixed orders and the taps drifted.
            Button(
                onClick = onUninstall,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text("Uninstall & continue")
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(onClick = onUseHelperInstead, modifier = Modifier.weight(1f)) {
                    Text("Use the helper instead", textAlign = TextAlign.Center)
                }
                TextButton(onClick = onOpenDownloads, modifier = Modifier.weight(1f)) {
                    Text("Open Downloads", textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * v0.3.13: warning one of two — the way chooser. Shown right after the
 * final rollback confirmation when the target is OLDER than the installed
 * build (Android refuses that install outright, so an uninstall is coming
 * no matter what; the user picks who runs it). The two ways mirror the
 * coordinator's RollbackMethod and exist so each can be tested in turn.
 * v0.3.14: the direct-install test option is gone — it could only fail.
 */
@Composable
private fun RollbackMethodChooserDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    bridgeAvailable: Boolean,
    selected: RollbackMethodUi,
    onSelect: (RollbackMethodUi) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    // v0.3.16: three ways. The bridge is offered FIRST and labeled the
    // recommendation whenever the shell answers — it is the only route that
    // keeps every byte of data with no uninstall, no helper and no backup
    // math. The helper and manual routes remain for phones without a bridge.
    val options = buildList {
        if (bridgeAvailable) {
            add(
                Triple(
                    RollbackMethodUi.BRIDGE,
                    "Automatic — keeps your data (recommended)",
                    "Runs through the privilege bridge you set up in onboarding. The older " +
                        "version is installed over this one IN PLACE — like an update, just " +
                        "backwards. No uninstall, no helper: every recording, setting and " +
                        "log stays untouched.",
                ),
            )
        }
        add(
            Triple(
                RollbackMethodUi.HELPER,
                "Helper app (automatic, uninstalls first)",
                "A tiny companion app is installed first (bundled — no download). It saves " +
                    "the APK, uninstalls oneCR, opens the v${version.version} installer by " +
                    "itself and deletes itself afterwards. oneCR backs your data up to " +
                    "Downloads before anything is deleted.",
            ),
        )
        add(
            Triple(
                RollbackMethodUi.MANUAL,
                "Manual — Downloads folder",
                "The v${version.version} APK stays in your Downloads and a data backup is " +
                    "written next to it. oneCR offers the uninstall right here; afterwards " +
                    "you tap the oneCR-v${version.version}.apk notification or the file in " +
                    "Downloads to install.",
            ),
        )
    }
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(imageVector = Icons.Filled.History, contentDescription = null) },
        title = { Text("How should the rollback run?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "v${version.version} is older than your v$currentVersion, so oneCR must be " +
                        "uninstalled before Android accepts it. Pick who handles that:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                options.forEach { (way, title, detail) ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(way) }
                            .padding(vertical = 6.dp),
                    ) {
                        RadioButton(
                            selected = selected == way,
                            onClick = { onSelect(way) },
                        )
                        Column(modifier = Modifier.padding(start = 2.dp)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
 * Warning one of two: what the install actually costs. Shown the moment a
 * user taps a version in the sheet — v0.3.14 says "Update" for a NEWER
 * target (installs in place, data survives) and keeps the full downgrade
 * warning for an older one.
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
        title = {
            Text(
                if (older) "Install oneCR v${version.version}?"
                else "Update to oneCR v${version.version}?",
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (older) {
                    Text("v${version.version} is older than your v$currentVersion.")
                    Text(
                        "Rolling back re-introduces bugs fixed since then. Anything written " +
                            "by newer versions — settings, logs, recordings — may not survive.",
                    )
                    // v0.3.16: the price now depends on the way. The bridge
                    // downgrades in place (data untouched, update semantics);
                    // the uninstall-first routes take a full data backup into
                    // Downloads before anything is deleted, and the archive
                    // can be restored from any newer build's Version page.
                    Text(
                        "You will pick HOW in the next step. The bridge way installs the older " +
                            "version over this one in place — your data stays. The helper and " +
                            "manual ways uninstall oneCR first (Android refuses an older " +
                            "versionCode otherwise); before anything is deleted, oneCR saves a " +
                            "complete data backup into your Downloads folder.",
                    )
                } else {
                    Text("v${version.version} is newer than your v$currentVersion.")
                    Text(
                        "The APK downloads from GitHub and installs right over your current " +
                            "build — an update, not a roll back. Your data stays in place; " +
                            "the system installer asks for the final confirmation.",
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
 * reflex. v0.3.14: the verb matches the direction ("roll back" vs "update").
 */
@Composable
private fun RollbackConfirmDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val older = !version.isNewer && !version.isCurrent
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
                if (older) {
                    "You are about to download oneCR v${version.version} and replace your " +
                        "v$currentVersion with it. This cannot be undone automatically."
                } else {
                    "You are about to download oneCR v${version.version} and update your " +
                        "v$currentVersion to it."
                },
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text(if (older) "Yes, roll back" else "Yes, update") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Keep v$currentVersion") }
        },
    )
}
