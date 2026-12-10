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
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    /**
     * v0.3.21: overrides the running card's "Downloading…" line — the
     * in-place way's privileged step is an INSTALL, not a download, and
     * the card must say so ("Installing v0.3.7 in place…").
     */
    val statusLine: String? = null,
)

/** Why the system installer would refuse the rollback, v0.3.12. */
enum class RollbackBlockReasonUi { DOWNGRADE, SIGNATURE }

/**
 * v0.3.16: mirrors RollbackDataBackup.BackupState — the data lifeline that
 * archives everything into Downloads before ANY rollback way (v0.3.17: the
 * destructive steps wait for it to land, and a failure stops the rollback).
 * v0.3.20 adds [Skipped]: the user EXPLICITLY chose a backup-less rollback
 * after the data-loss warning — the rollback runs, the sheet shows a warning
 * card instead of a success one.
 */
sealed interface BackupStateUi {
    data object Idle : BackupStateUi
    data object Creating : BackupStateUi
    data class Done(val fileName: String) : BackupStateUi
    data class Failed(val message: String) : BackupStateUi
    data object Skipped : BackupStateUi
}

/**
 * v0.3.20 — which versions can actually LOAD a data backup back in. A
 * rollback archives the data BEFORE the uninstall, but restoring it needs
 * restore code inside the version that is being installed — the archive
 * cannot load itself.
 *
 * v0.3.23 keeps the two thresholds honest (docs/ROLLBACK-PLAN.md §7):
 *  - v0.3.17+ understands the helper's restore push (RESTORE_PUSH_SINCE);
 *  - v0.3.20+ additionally has the hardened manual restore routes
 *    (DATA_BACKUP_SINCE); v0.3.23 completes the set with the one-tap
 *    restore screen and the always-open Settings door;
 *  - anything older has NO restore code at all — the sheet warns BEFORE
 *    the uninstall, and the backup stays safe for a later install.
 */
object RollbackSupport {
    /** First version with the hardened manual restore routes. */
    const val DATA_BACKUP_SINCE = "0.3.20"

    /** First version that has any restore code at all (the helper's push). */
    const val RESTORE_PUSH_SINCE = "0.3.17"

    /** Dotted-version compare: "0.3.9" < "0.3.10" < "0.3.20". */
    fun atLeast(version: String, since: String): Boolean {
        val a = version.split('.').map { it.trim().toIntOrNull() ?: 0 }
        val b = since.split('.').map { it.trim().toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return true
    }

    /** Full restore guarantee (backup + automatic load-back) for [version]. */
    fun supportsDataBackup(version: String): Boolean =
        atLeast(version, DATA_BACKUP_SINCE)

    /** Any restore code at all (the helper's push) for [version]. */
    fun supportsRestorePush(version: String): Boolean =
        atLeast(version, RESTORE_PUSH_SINCE)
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
 * (Android's "App not installed"), so the sheet stops offering it.
 * v0.3.17: the BRIDGE way is gone too (the user asked). v0.3.21: IN_PLACE
 * returns as the LEAD option whenever a privilege bridge is healthy.
 *
 * v0.3.23: HELPER is back — rebuilt as the visible, user-paced guide
 * (Helper 2.0, docs/ROLLBACK-PLAN.md Way A) — and MANUAL carries the
 * step-by-step mechanics with the FULL post-uninstall instructions printed
 * BEFORE step 1 fires (Way B). The v0.3.22 lesson sits in the middle of the
 * design: step buttons that live inside oneCR die with oneCR's uninstall,
 * so the guided way's home had to move OUTSIDE the app again — but this
 * time it is a guide with a launcher icon and one button per step, never
 * the v0.3.17–v0.3.21 silent automaton.
 */
enum class RollbackMethodUi { IN_PLACE, HELPER, MANUAL }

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
 * v0.3.16 gave every uninstall-first way a data backup; v0.3.17 completes
 * that story the way the user asked:
 *
 *  - the **Automatic — keeps your data** bridge way is REMOVED: the chooser
 *    offers exactly two ways, **Helper app (Recommended)** and **Manual —
 *    Downloads folder**;
 *  - EVERY way takes a **data backup** before anything is deleted, and the
 *    destructive steps now WAIT for the backup to land — a failed backup
 *    stops the rollback instead of risking recordings;
 *  - the helper is the data COURIER: it carries the backup back into the
 *    reinstalled app, which restores it automatically and restarts — a
 *    rollback can no longer cost the user their data;
 *  - the final confirmation of an OLDER target still runs the device
 *    credential gate — the phone's own lock screen verifies the user BEFORE
 *    the way chooser even opens;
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
    onLoadVersions: (force: Boolean) -> Unit,
    onRollbackTo: (RollbackVersionUi, RollbackMethodUi?, skipBackup: Boolean) -> Unit,
    onRetryDownload: () -> Unit,
    onOpenInstaller: () -> Unit,
    onUninstall: () -> Unit,
    onOpenDownloads: () -> Unit,
    onDismiss: () -> Unit,
    // ---- v0.3.16 / v0.3.17 ----
    /** Which slice of the catalog this sheet renders (update / rollback / all). */
    filter: RollbackSheetFilter = RollbackSheetFilter.ALL,
    /** The data lifeline's progress for the uninstall-first ways. */
    backup: BackupStateUi? = null,
    // ---- v0.3.18: the Android 8–9 storage grant ----
    /**
     * True when this device needs the legacy storage permission for the
     * Downloads backup and does not have it yet (Android 8–9 only — on
     * Android 10+ MediaStore needs no grant and this stays false).
     */
    needsStorageGrant: Boolean = false,
    /** Asks Android for the storage permission (the sheet's Grant button). */
    onRequestStorageGrant: () -> Unit = {},
    /** True after the user denied the request — shows the App settings escape. */
    storageGrantDenied: Boolean = false,
    /** Opens the system's per-app settings page (the “don't ask again” escape). */
    onOpenAppSettings: () -> Unit = {},
    // ---- v0.3.20 ----
    /**
     * Opens the system file picker so the user can restore a downloaded
     * `oneCR-data-backup-*.zip` by hand — the guaranteed route when the
     * automatic restore never reached the (re)installed app.
     */
    onRestoreBackupFile: () -> Unit = {},
    // ---- v0.3.21 ----
    /**
     * True while the shell bridge can run the in-place downgrade (`pm
     * install -r -d`) — the chooser then LEADS with "In place — keeps
     * everything" (no uninstall, no restore, any old version). Refreshed
     * on every resume; a stale true falls back to the step-by-step way.
     */
    inPlaceAvailable: Boolean = false,
    // ---- v0.3.23 ----
    /** True while Helper 2.0 (the guided way) is installed on this device. */
    helperInstalled: Boolean = false,
    /** True while a guided rollback has landed and waits for the helper. */
    helperHandoffPending: Boolean = false,
    /** Installs Helper 2.0 from the APK bundled inside oneCR. */
    onInstallHelper: () -> Unit = {},
    /** The guided way's hand-off: sends the APK + backup to the helper. */
    onContinueInHelper: () -> Unit = {},
) {
    // The list loads itself the first time the sheet opens (and stays cached
    // in the coordinator afterwards — re-opening never re-fetches).
    LaunchedEffect(Unit) { onLoadVersions(false) }

    // v0.3.18: the Android 8–9 storage grant. The backup zip must land in
    // the public Downloads folder, and on Android 8–9 that write needs the
    // storage permission REQUESTED at runtime — v0.3.17 declared the
    // permission but never asked, so every rollback there died on
    // "Backup failed: … (Permission denied)". The sheet asks the moment it
    // opens (a rollback on this filter always ends destructive, so the ask
    // is never premature); after a denial the row below stays visible with
    // the Grant / App settings buttons, and the coordinator's backup gate
    // keeps stopping the rollback until the grant is in.
    var askedForStorage by rememberSaveable { mutableStateOf(false) }
    // The "Other versions" sheet (filter ALL) can also reach an older
    // release, but the user may just be browsing updates — there the
    // notice row below carries the ask instead of a pop-up on open. The
    // Settings rollback sheet (OLDER_ONLY) always ends destructive, so it
    // asks the moment it opens.
    LaunchedEffect(filter, needsStorageGrant) {
        if (filter == RollbackSheetFilter.OLDER_ONLY &&
            needsStorageGrant &&
            !askedForStorage
        ) {
            askedForStorage = true
            onRequestStorageGrant()
        }
    }

    // Two-step confirmation: the first dialog warns, the second asks again.
    var pending by remember { mutableStateOf<RollbackVersionUi?>(null) }
    var confirmingAgain by remember { mutableStateOf(false) }

    // v0.3.20 item 2: the user may choose to roll back WITHOUT a data
    // backup — the checkbox lives in the first warning dialog, the final
    // confirm dialog turns into the explicit data-loss acknowledgement.
    var skipBackupChosen by remember { mutableStateOf(false) }

    // v0.3.20 item 1: when the media/storage grant for the Downloads backup
    // is missing (first try denied, or "don't ask again" left it off), EVERY
    // tap of a row's Roll back button asks for the permission first — the
    // dialogs open only after the grant is in.
    var storageGateFor by remember { mutableStateOf<RollbackVersionUi?>(null) }

    // v0.3.13: the way-chooser state — only for targets Android refuses.
    var choosingMethod by remember { mutableStateOf<RollbackVersionUi?>(null) }
    // v0.3.17: the helper was THE recommended way. v0.3.21: the in-place
    // downgrade leads whenever the bridge can run it — it is the only way
    // that never uninstalls. v0.3.23: without a bridge the GUIDED way
    // (Helper 2.0) leads — a guide that survives the uninstall is exactly
    // what the manual way can never offer on its own.
    var chosenMethod by remember(inPlaceAvailable) {
        mutableStateOf(if (inPlaceAvailable) RollbackMethodUi.IN_PLACE else RollbackMethodUi.HELPER)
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
            skipBackupInitially = skipBackupChosen,
            inPlaceAvailable = inPlaceAvailable,
            onSkipBackupChange = { skipBackupChosen = it },
            onCancel = {
                pending = null
                skipBackupChosen = false
            },
            onContinue = { confirmingAgain = true },
        )
    }
    if (chosen != null && confirmingAgain) {
        RollbackConfirmDialog(
            version = chosen,
            currentVersion = currentVersion,
            skipBackup = skipBackupChosen,
            inPlaceAvailable = inPlaceAvailable,
            backupUnsupported = !chosen.isNewer && !chosen.isCurrent &&
                !RollbackSupport.supportsRestorePush(chosen.version),
            onCancel = {
                confirmingAgain = false
                pending = null
                skipBackupChosen = false
            },
            onConfirm = {
                confirmingAgain = false
                val target = chosen
                val skip = skipBackupChosen
                pending = null
                skipBackupChosen = false
                // v0.3.13: a target Android will refuse (older version) gets
                // the way-chooser — every route ends in an uninstall, and the
                // user picks who runs it. Forward installs skip the chooser.
                // v0.3.16: an OLDER target first proves the phone's owner
                // through the device credential gate — the destructive
                // rollback never begins unverified.
                if (target.isNewer || target.isCurrent) {
                    onRollbackTo(target, null, skip)
                } else {
                    withCredentialVerification { choosingMethod = target }
                }
            },
        )
    }
    // v0.3.20 item 1: the storage-gate dialog behind a denied first ask —
    // Grant re-fires the permission request, App settings covers the
    // "don't ask again" state, and closing it keeps the sheet untouched.
    storageGateFor?.let { target ->
        StorageGateDialog(
            version = target,
            denied = storageGrantDenied,
            onGrant = {
                storageGateFor = null
                onRequestStorageGrant()
            },
            onOpenSettings = {
                storageGateFor = null
                onOpenAppSettings()
            },
            onDismiss = { storageGateFor = null },
        )
    }
    choosingMethod?.let { target ->
        RollbackMethodChooserDialog(
            version = target,
            currentVersion = currentVersion,
            selected = chosenMethod,
            skipBackup = skipBackupChosen,
            inPlaceAvailable = inPlaceAvailable,
            onSelect = { chosenMethod = it },
            onCancel = {
                choosingMethod = null
                skipBackupChosen = false
            },
            onContinue = {
                choosingMethod = null
                onRollbackTo(target, chosenMethod, skipBackupChosen)
                skipBackupChosen = false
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

            // v0.3.18: the Android 8–9 storage-grant row. While the legacy
            // grant is missing, the rollback cannot write its Downloads
            // backup — the sheet says so plainly and offers both ways back
            // (a fresh request, and the app-settings page for a "don't ask
            // again" denial). It sits directly above the backup state card,
            // so a failed backup and its fix are one glance apart.
            if (filter != RollbackSheetFilter.NEWER_ONLY && needsStorageGrant) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Before anything is deleted, your data backup is written " +
                                "to the Downloads folder. This Android version needs " +
                                "oneCR's storage permission for that.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onRequestStorageGrant) {
                                Text("Grant storage access")
                            }
                            if (storageGrantDenied) {
                                TextButton(onClick = onOpenAppSettings) {
                                    Text("Open app settings")
                                }
                            }
                        }
                    }
                }
            }

            // v0.3.20: the manual restore door — pick a downloaded
            // oneCR-data-backup zip through the system file picker (SAF needs
            // no permission on any Android version) and the app unpacks it,
            // restarts, and lands exactly where the user left off. The
            // guaranteed route when the helper's automatic push missed the
            // reinstalled app.
            if (filter != RollbackSheetFilter.NEWER_ONLY) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Reinstalling or rolled back already?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRestoreBackupFile) {
                        Text("Restore a data backup")
                    }
                }
            }

            // v0.3.16/17: the data lifeline's progress — every rollback way
            // runs it, and nothing destructive starts before it lands. The
            // line rides above the version list so it stays visible no matter
            // which card is showing.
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
                            "Backing up your data before anything is deleted…",
                            style = MaterialTheme.typography.bodySmall,
                            // v0.3.19: fixed line budgets on all three backup
                            // states — the card swaps words in place instead of
                            // resizing while the version list sits under it.
                            minLines = 1,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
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
                            "Data backup saved: $b.fileName (in Downloads) — it restores " +
                                "automatically once the older version is back.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            minLines = 2,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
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
                            "Backup failed: ${b.message} — the rollback is stopped for your " +
                                "data's safety. Retry it to try the backup again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            minLines = 2,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // v0.3.20: the user chose and confirmed a backup-less rollback.
                // Amber warning — visible for the whole attempt, never mistaken
                // for a completed backup.
                BackupStateUi.Skipped -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "Backup skipped at your request — the uninstall deletes every " +
                                "recording, setting and log, and nothing brings them back.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            minLines = 2,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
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
                    onOpenDownloads = onOpenDownloads,
                )
            } else if (progress != null) {
                RollbackProgressCard(
                    progress = progress,
                    method = method,
                    backup = backup,
                    onRetry = onRetryDownload,
                    onOpenInstaller = onOpenInstaller,
                    onStepOne = { withCredentialVerification(onUninstall) },
                    onOpenDownloads = onOpenDownloads,
                    helperInstalled = helperInstalled,
                    helperHandoffPending = helperHandoffPending,
                    onInstallHelper = onInstallHelper,
                    onContinueInHelper = onContinueInHelper,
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
                    storageGateNeeded = needsStorageGrant,
                    onSelect = { pending = it },
                    onSelectThroughStorageGate = { storageGateFor = it },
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
    storageGateNeeded: Boolean,
    onSelect: (RollbackVersionUi) -> Unit,
    onSelectThroughStorageGate: (RollbackVersionUi) -> Unit,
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
                    "You're on the latest version (v$currentVersion) — nothing newer " +
                        "is published, so there is nothing to update."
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
                // v0.3.20 item 1: when the storage grant for the data backup
                // is missing, EVERY tap on a Roll back button asks for the
                // permission first (the warning dialogs wait for the grant).
                // Newer targets install in place — no backup, no gate.
                onClick = {
                    if (!release.isNewer && !release.isCurrent && storageGateNeeded) {
                        onSelectThroughStorageGate(release)
                    } else {
                        onSelect(release)
                    }
                },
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
    // v0.3.19: the wording follows the direction. "What's new in v…" only
    // makes sense for a release AHEAD of the installed one — on the rollback
    // page it read absurdly (nothing is "new" in an older build), so an
    // older target opens as "About v…".
    val older = !version.isNewer && !version.isCurrent
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(imageVector = Icons.Filled.MoreHoriz, contentDescription = null) },
        title = {
            Text(
                if (older) "About v${version.version}" else "What's new in v${version.version}",
            )
        },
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
    /** The data lifeline's state — step 1's card quotes it. */
    backup: BackupStateUi?,
    onRetry: () -> Unit,
    onOpenInstaller: () -> Unit,
    onStepOne: () -> Unit,
    onOpenDownloads: () -> Unit,
    // ---- v0.3.23: the guided way ----
    helperInstalled: Boolean,
    helperHandoffPending: Boolean,
    onInstallHelper: () -> Unit,
    onContinueInHelper: () -> Unit,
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
                    // v0.3.12: the bar names its version — six simultaneous
                    // candidates above it make "Downloading…" ambiguous.
                    // v0.3.21: the in-place way's step is an INSTALL, not a
                    // download — the statusLine override says exactly that.
                    Text(
                        text = progress.statusLine ?: when (val v = progress.version) {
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
            // v0.3.23: the GUIDED way's whole payload — the hand-off card.
            // Everything the rollback needs (the APK + the data backup) goes
            // to Helper 2.0, whose checklist — still installed after oneCR's
            // uninstall — owns every step from here (docs/ROLLBACK-PLAN.md
            // Way A). This app's part ends at the hand-off.
            method == RollbackMethodUi.HELPER -> HelperHandoffCard(
                targetVersion = progress.version,
                backup = backup,
                helperInstalled = helperInstalled,
                handoffPending = helperHandoffPending,
                progressMessage = progress.message,
                onInstallHelper = onInstallHelper,
                onContinueInHelper = onContinueInHelper,
                onSwitchToManual = onOpenDownloads,
            )

            // v0.3.23: the MANUAL way — the numbered steps with the FULL
            // post-uninstall instructions printed up front (v0.3.22's panel
            // died with the uninstall; this one tells the user everything
            // BEFORE the destructive tap, because after it this app is gone).
            method == RollbackMethodUi.MANUAL -> RollbackStepsCard(
                targetVersion = progress.version,
                backup = backup,
                progressMessage = progress.message,
                onStepOne = onStepOne,
                onOpenDownloads = onOpenDownloads,
            )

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
 * v0.3.23 — the GUIDED way's hand-off card: the last thing oneCR does.
 *
 * The rollback APK is downloaded and the data backup landed (or was
 * consciously skipped). Nothing destructive happened yet. The card hands
 * BOTH lifelines to Helper 2.0 — the tiny guide app that stays installed
 * while oneCR is uninstalled — and from there the helper's own checklist
 * (uninstall → install → load the data → clean up, one button per step)
 * owns the whole dance.
 *
 * Two states:
 *  - HELPER NOT INSTALLED: the "Install the rollback helper" button stages
 *    the helper APK bundled inside oneCR and opens the system installer
 *    (its own confirm dialog). The moment it lands, the card flips to the
 *    continue state on the next resume.
 *  - HELPER INSTALLED: the "Continue in the helper" button performs the
 *    hand-off and the helper's screen takes over.
 *
 * The card never blocks the manual escape: the Downloads row stays at the
 * bottom, and "Open Downloads" is always one tap away.
 */
@Composable
private fun HelperHandoffCard(
    /** The confirmed rollback target's version name (progress.version). */
    targetVersion: String?,
    backup: BackupStateUi?,
    helperInstalled: Boolean,
    handoffPending: Boolean,
    progressMessage: String,
    onInstallHelper: () -> Unit,
    onContinueInHelper: () -> Unit,
    /** Opens the system Downloads list — the manual escape hatch. */
    onSwitchToManual: () -> Unit,
) {
    val target = targetVersion.orEmpty()
    val backupReady = backup is BackupStateUi.Done || backup is BackupStateUi.Skipped
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Guided rollback to v$target" +
                    if (handoffPending) " — ready in the helper" else "",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = when (backup) {
                    is BackupStateUi.Done ->
                        "Your data backup (${backup.fileName}) is saved, and the v$target APK " +
                            "is downloaded. The rollback helper — a tiny guide app that STAYS " +
                            "installed while oneCR is uninstalled — takes it from here: it " +
                            "holds your backup and the APK safely through the rollback, and " +
                            "walks you through every step with one button at a time."
                    is BackupStateUi.Creating ->
                        "The data backup is still being written — the hand-off waits for " +
                            "it to land."
                    is BackupStateUi.Failed ->
                        "The data backup failed (${backup.message}) — the guided rollback " +
                            "waits for it: retry the rollback to try the backup again."
                    BackupStateUi.Skipped ->
                        "No data backup was made (your choice) — the helper guides the " +
                            "uninstall and install, and there is simply no data to load back."
                    else ->
                        "The v$target APK is downloaded. The rollback helper — a tiny guide " +
                            "app that STAYS installed while oneCR is uninstalled — takes it " +
                            "from here, one button per step."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!backupReady) {
                // Creating / Failed / null: nothing to hand over yet.
            } else if (!helperInstalled) {
                Button(
                    onClick = onInstallHelper,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Step 1 — Install the rollback helper")
                }
                Text(
                    text = "oneCR carries the helper's APK inside itself — Android's own " +
                        "installer opens with it (confirm there; allow installs from oneCR " +
                        "if asked). Once it is in, come back and continue.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Button(
                    onClick = onContinueInHelper,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (handoffPending) {
                            "Continue in the helper — it has everything"
                        } else {
                            "Continue in the rollback helper"
                        },
                    )
                }
                Text(
                    text = "The helper opens with your backup and the v$target APK already " +
                        "in hand, and its checklist shows the steps: uninstall oneCR → " +
                        "install v$target → load your data back → clean up. One button " +
                        "per step — nothing runs behind your back, and the helper is on " +
                        "your home screen the whole time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onSwitchToManual) {
                    Text("Open Downloads")
                }
                Text(
                    text = progressMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * v0.3.23 — the MANUAL way's panel: the numbered steps with the FULL
 * post-uninstall instructions printed BEFORE the destructive tap.
 *
 * v0.3.22's step panel died with step 1 — the moment the user confirmed
 * the uninstall, the app hosting steps 2 and 3 was gone and the user was
 * stranded mid-rollback. This panel assumes exactly that: everything the
 * user needs AFTER the uninstall must be on screen BEFORE it. The steps:
 *
 *  1. DELETE the version already installed — this card's destructive
 *     button. It waits for the data backup (the gate re-runs on tap) and
 *     then opens Android's own uninstall dialog; the v<target> APK and the
 *     backup wait in public Downloads.
 *  2. INSTALL the rollback version — BY HAND: open Downloads, tap
 *     oneCR-v<target>.apk, confirm in Android's installer. Printed here,
 *     step by step, because oneCR will not be there to say it.
 *  3. LOAD the data — the freshly installed v<target> opens its restore
 *     screen on first launch: one tap loads the backup (v0.3.17+ targets;
 *     older targets cannot load data — the warning below says so before
 *     anything is deleted).
 */
@Composable
private fun RollbackStepsCard(
    /** The confirmed rollback target's version name (progress.version). */
    targetVersion: String?,
    backup: BackupStateUi?,
    progressMessage: String,
    onStepOne: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    // Inside the MANUAL branch the target is ALWAYS older than the
    // installed build (the chooser only opens for those), so the restore
    // support check against RESTORE_PUSH_SINCE is the whole story.
    val unsupported = targetVersion != null &&
        !RollbackSupport.supportsRestorePush(targetVersion)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Manual rollback" +
                    (targetVersion?.let { " to v$it" } ?: ""),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Android refuses to install an older version over a newer one, " +
                    "so the rollback runs as numbered steps — read them all NOW, because " +
                    "after step 1 this app is gone and Downloads carries you the rest " +
                    "of the way.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ---- Step 1 — live here, in the current app ----
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "1 · Delete the version already installed",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = when (backup) {
                            is BackupStateUi.Done ->
                                "Your data backup (${backup.fileName}) is saved in Downloads " +
                                    "next to the v${targetVersion.orEmpty()} APK. Tapping the button " +
                                    "opens Android's uninstall dialog — confirm it and the " +
                                    "current version is removed, its data deleted with it."
                            is BackupStateUi.Creating ->
                                "The data backup is still being written — the button waits " +
                                    "for it to land before Android's uninstall dialog opens."
                            is BackupStateUi.Failed ->
                                "The data backup failed (${backup.message}) — the button " +
                                    "will not start the uninstall until a retry succeeds."
                            BackupStateUi.Skipped ->
                                "No data backup — you chose to skip it. The uninstall " +
                                    "deletes every recording, setting and log with the app."
                            else ->
                                "The v${targetVersion.orEmpty()} APK is saved in Downloads. Tapping the " +
                                    "button opens Android's uninstall dialog — confirm it and " +
                                    "the current version is removed."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        minLines = 2,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Button(
                        onClick = onStepOne,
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
                        Text("Step 1 — Delete installed version")
                    }
                }
            }

            // ---- Step 2 — by hand, AFTER the uninstall ----
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "2 · Install oneCR v${targetVersion.orEmpty()} by hand",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "After the uninstall finishes: open the Downloads folder " +
                            "(the notification, or any file manager), tap " +
                            "oneCR-v${targetVersion.orEmpty()}.apk and confirm in Android's installer " +
                            "(allow installs from that source if asked). The APK waits in " +
                            "Downloads from the moment you read this.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // ---- Step 3 — inside the freshly installed old version ----
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "3 · Load your data back",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (backup is BackupStateUi.Skipped) {
                            "You skipped the backup, so there is no .zip to load: the old " +
                                "version starts empty."
                        } else {
                            "Open the freshly installed oneCR — it detects the waiting " +
                                "backup in Downloads and shows its restore screen: one tap " +
                                "loads your recordings, settings and logs back (the file-" +
                                "picker route needs no permission on any Android " +
                                "version). Settings → Roll back → “Restore a data " +
                                "backup” works later too — the archive stays in Downloads."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (unsupported) {
                Text(
                    text = "v${targetVersion.orEmpty()} predates the restore system — step 3 will find " +
                        "nothing to load: THAT version cannot read a data backup. The " +
                        "archive stays in Downloads as the lifeline; installing any " +
                        "version from v0.3.17 up restores it. Prefer the guided way or " +
                        "the in-place way for this target.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onOpenDownloads) {
                    Text("Open Downloads")
                }
                Text(
                    text = progressMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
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
 * no matter what; the user picks who runs it). v0.3.14: the direct-install
 * test option is gone — it could only fail. v0.3.20: when the user chose
 * the no-backup route, both descriptions drop the backup promise and the
 * dialog opens with the data-loss line.
 *
 * v0.3.21: the IN_PLACE way leads whenever the shell bridge can run it —
 * the ONE rollback with no uninstall (an update in reverse): the data
 * never moves, so even a pre-restore-code target keeps everything. The
 * helper stays the recommended route without a bridge.
 */
@Composable
private fun RollbackMethodChooserDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    selected: RollbackMethodUi,
    skipBackup: Boolean,
    inPlaceAvailable: Boolean,
    onSelect: (RollbackMethodUi) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    // v0.3.17: two ways; v0.3.21: three; v0.3.22: two; v0.3.23: three again —
    // the helper returns rebuilt (Helper 2.0, the visible guide) and the
    // descriptions stay honest per way: the in-place row never promises a
    // restore (there is none to do), the guided row says exactly who holds
    // the lifeline, and the manual row prints what happens after the
    // uninstall (docs/ROLLBACK-PLAN.md).
    val options = buildList {
        if (inPlaceAvailable) {
            add(
                Triple(
                    RollbackMethodUi.IN_PLACE,
                    "In place — keeps everything (Recommended)",
                    "The privilege bridge is connected, so Android itself installs " +
                        "v${version.version} OVER the current build without uninstalling — " +
                        "an update in reverse. Recordings, settings and logs simply stay " +
                        "where they are; nothing is uninstalled and nothing is restored. " +
                        "Works with every older version, even ones without the restore " +
                        "system. A backup is still written quietly as insurance.",
                ),
            )
        }
        add(
            Triple(
                RollbackMethodUi.HELPER,
                if (inPlaceAvailable) {
                    "Guided — with the rollback helper"
                } else {
                    "Guided — with the rollback helper (Recommended)"
                },
                if (skipBackup) {
                    "A tiny guide app (installed from inside oneCR) stays on your " +
                        "phone while oneCR is uninstalled, holds the v${version.version} APK " +
                        "through it, and walks you through every step with one button " +
                        "at a time — uninstall, install, clean up. No data backup was " +
                        "made at your request, so there is nothing to load back."
                } else {
                    "A tiny guide app (installed from inside oneCR) stays on your " +
                        "phone while oneCR is uninstalled, holds your data backup and " +
                        "the v${version.version} APK safely through it, and walks you " +
                        "through every step with one button at a time: uninstall oneCR " +
                        "→ install v${version.version} → load your data back → clean " +
                        "up. The restore lands in v0.3.17+ targets; older targets keep " +
                        "the backup safe for a later update."
                },
            ),
        )
        add(
            Triple(
                RollbackMethodUi.MANUAL,
                "Manual — Downloads folder",
                if (skipBackup) {
                    "No second app: the v${version.version} APK lands in Downloads, this " +
                        "sheet walks you through deleting the installed version, and " +
                        "you install the old one by hand from Downloads. No data backup " +
                        "was made at your request — the old version starts empty."
                } else {
                    "No second app: the v${version.version} APK and your data backup land " +
                        "in Downloads, this sheet prints the FULL instructions before " +
                        "anything is deleted, you install the old one by hand from " +
                        "Downloads, and the freshly installed version shows a one-tap " +
                        "restore screen (v0.3.17+ targets; older targets keep the " +
                        "backup for a later update)."
                },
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
                    if (inPlaceAvailable) {
                        "v${version.version} is older than your v$currentVersion. The bridge can " +
                            "install it WITHOUT the uninstall — or pick a guided or manual way:"
                    } else {
                        "v${version.version} is older than your v$currentVersion, so oneCR must be " +
                            "uninstalled before Android accepts it. Guided (the helper walks " +
                            "you through) or manual (you walk it alone):"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                if (skipBackup) {
                    Text(
                        "Backup skipped at your request — the uninstall deletes every " +
                            "recording, setting and log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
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
 *
 * v0.3.20 adds two things for an older target:
 *
 *  - item 2: the "Roll back WITHOUT a data backup" checkbox — off by
 *    default, checked state carried into the final confirm and the way
 *    chooser, and the line says plainly what is lost;
 *  - item 6: when the target is OLDER than the first version that can load
 *    a data backup back in ([RollbackSupport.DATA_BACKUP_SINCE]), a red
 *    warning explains that the backup is still created and kept, but THAT
 *    version cannot restore it automatically — data does not survive.
 */
@Composable
private fun RollbackWarningDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    skipBackupInitially: Boolean,
    inPlaceAvailable: Boolean,
    onSkipBackupChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    val older = !version.isNewer && !version.isCurrent
    val unsupported = older && !RollbackSupport.supportsDataBackup(version.version)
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
                    // v0.3.21: the in-place way is the answer to the case
                    // below — it uninstalls nothing, so the pre-restore-code
                    // target keeps its data with no restore involved.
                    if (inPlaceAvailable) {
                        Text(
                            "Good news: the privilege bridge is connected, so the " +
                                "IN-PLACE way can install v${version.version} WITHOUT " +
                                "uninstalling — your data simply stays where it is, " +
                                "on this and every older version. Pick it in the next step.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (unsupported) {
                        Text(
                            if (RollbackSupport.supportsRestorePush(version.version)) {
                                "v${version.version} restores a data backup only partially — " +
                                    "it can miss files or drop changes made after that release. " +
                                    "The backup is still created and kept in Downloads, but THIS " +
                                    "version cannot load it back completely."
                            } else {
                                "v${version.version} cannot restore a data backup at all — it " +
                                    "predates the restore system. The backup is still created and " +
                                    "kept in Downloads (and inside the helper) as a lifeline, " +
                                    "but an uninstall-first way leaves THIS version empty: " +
                                    "recordings, settings and logs do not come back until you " +
                                    "install any version from v0.3.17 up — which loads it " +
                                    "back."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    // v0.3.17: one contract for every way — a full data
                    // backup is taken BEFORE anything is deleted, and the
                    // helper carries it back into the reinstalled app for
                    // the automatic restore. (v0.3.20: the checkbox below
                    // is the ONE way out of that contract.)
                    if (!unsupported) {
                        Text(
                            if (inPlaceAvailable) {
                                "You will pick HOW in the next step. The in-place way uninstalls " +
                                    "nothing; the helper and manual ways uninstall oneCR first " +
                                    "(Android refuses an older versionCode otherwise) and take " +
                                    "a complete data backup BEFORE anything is deleted — when " +
                                    "the older version is running again, oneCR finds the backup " +
                                    "and restores everything automatically."
                            } else {
                                "You will pick HOW in the next step. Both ways uninstall oneCR first " +
                                    "(Android refuses an older versionCode otherwise) — and BOTH take " +
                                    "a complete data backup BEFORE anything is deleted. When the " +
                                    "older version is running again, oneCR finds the backup and " +
                                    "restores everything automatically."
                            },
                        )
                    }
                } else {
                    Text("v${version.version} is newer than your v$currentVersion.")
                    Text(
                        "The APK downloads from GitHub and installs right over your current " +
                            "build — an update, not a roll back. Your data stays in place; " +
                            "the system installer asks for the final confirmation.",
                    )
                }
                if (older) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSkipBackupChange(!skipBackupInitially) },
                    ) {
                        Checkbox(
                            checked = skipBackupInitially,
                            onCheckedChange = { onSkipBackupChange(it) },
                        )
                        Text(
                            if (inPlaceAvailable) {
                                "For the uninstall-first ways: don't create a data " +
                                    "backup — delete everything (nothing comes back)"
                            } else {
                                "Don't create a data backup — delete everything " +
                                    "(I understand nothing comes back)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (skipBackupInitially) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(start = 2.dp),
                        )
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
 * Warning two of two: the final confirmation. Deliberately plain — one
 * question, one irreversible verb — so the second tap is a decision, not a
 * reflex. v0.3.14: the verb matches the direction ("roll back" vs "update").
 * v0.3.20: when the user chose the backup-less route, the plain line turns
 * into the explicit data-loss acknowledgement and the confirm button says
 * what is actually about to happen.
 */
@Composable
private fun RollbackConfirmDialog(
    version: RollbackVersionUi,
    currentVersion: String,
    skipBackup: Boolean,
    backupUnsupported: Boolean,
    inPlaceAvailable: Boolean,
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (older) {
                    Text(
                        "You are about to download oneCR v${version.version} and replace your " +
                            "v$currentVersion with it. This cannot be undone automatically.",
                    )
                    // v0.3.21: the in-place way needs no scary framing — the
                    // data never moves. Say so next to the way the user is
                    // about to pick in the chooser that follows.
                    if (inPlaceAvailable) {
                        Text(
                            "The recommended IN-PLACE way does this without uninstalling — " +
                                "your recordings, settings and logs simply stay.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (skipBackup) {
                        Text(
                            "NO data backup will be created. Uninstalling oneCR deletes every " +
                                "recording, every setting and every log permanently — nothing " +
                                "can recover them.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    // v0.3.20 item 6: the target cannot load a data backup
                    // back in — the warning from the first dialog stays in
                    // front of the final tap too. v0.3.21: the line now ends
                    // with the lifeline — the update that eventually follows
                    // restores the kept backup automatically.
                    if (backupUnsupported && !skipBackup) {
                        Text(
                            "v${version.version} cannot restore a data backup completely — " +
                                "the archive is still created and kept (Downloads + the " +
                                "helper), but an uninstall-first way leaves THIS version " +
                                "without your recordings, settings and logs until you " +
                                "update to v0.3.20 or newer, which restores it automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Text(
                        "You are about to download oneCR v${version.version} and update your " +
                            "v$currentVersion to it.",
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(
                    when {
                        older && skipBackup -> "Yes, roll back WITHOUT backup"
                        older -> "Yes, roll back"
                        else -> "Yes, update"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Keep v$currentVersion") }
        },
    )
}

/**
 * v0.3.20 item 1 — the storage gate. The first permission ask was denied
 * (or "don't ask again" left it off), so instead of letting a rollback
 * start and die at the backup, EVERY Roll back tap opens this dialog:
 * what the permission is for, Grant to ask again, and — once Android
 * stopped showing its own dialog — the app-settings escape.
 */
@Composable
private fun StorageGateDialog(
    version: RollbackVersionUi,
    denied: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text("Storage access needed first") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Before anything is deleted, the rollback writes your data backup " +
                        "(oneCR-data-backup-*.zip) into the Downloads folder. This Android " +
                        "version needs oneCR's storage permission for that write.",
                )
                Text(
                    "Grant it, then tap Roll back on v${version.version} again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (denied) {
                    Text(
                        "Android stopped asking for this permission — reopen it from oneCR's " +
                            "app settings page if Grant does nothing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onGrant) { Text("Grant storage access") }
        },
        dismissButton = {
            Row {
                if (denied) {
                    TextButton(onClick = onOpenSettings) { Text("App settings") }
                }
                TextButton(onClick = onDismiss) { Text("Not now") }
            }
        },
    )
}
