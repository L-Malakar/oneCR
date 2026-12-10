package com.lmalakar.onecr.feature.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.IconTile
import com.lmalakar.onecr.core.designsystem.component.PillChip
import com.lmalakar.onecr.core.designsystem.component.SectionHeader
import com.lmalakar.onecr.core.designsystem.component.rememberCredentialGate
import com.lmalakar.onecr.core.designsystem.motion.LocalMotionEnabled
import com.lmalakar.onecr.core.designsystem.motion.MOTION_ENTER_MS
import com.lmalakar.onecr.core.designsystem.motion.MOTION_EXIT_MS
import com.lmalakar.onecr.core.model.PermissionSnapshot
import com.lmalakar.onecr.core.model.ThemeMode
import com.lmalakar.onecr.data.files.EventLogEntry
import com.lmalakar.onecr.privilege.api.CaptureCapability
import com.lmalakar.onecr.privilege.api.PrivilegeAction
import com.lmalakar.onecr.privilege.api.PrivilegeHealth
import com.lmalakar.onecr.privilege.api.PrivilegeState
import com.lmalakar.onecr.privilege.api.ShellCommandResult
import com.lmalakar.onecr.service.recorder.RecordingEngine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class SettingsPage { ROOT, PERMISSIONS, EVENT_LOG }

/** Leading icon for each theme choice (v0.2.4 — icons over words where possible). */
private fun themeIcon(mode: ThemeMode): ImageVector = when (mode) {
    ThemeMode.SYSTEM -> Icons.Filled.Contrast
    ThemeMode.DARK -> Icons.Filled.DarkMode
    ThemeMode.LIGHT -> Icons.Filled.LightMode
}

/** Short labels for the segmented theme picker (the full label is too wide). */
private fun themeSegmentLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "System"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
}

/**
 * v0.2.2 settings: theme, bridge, permissions and event log grouped under
 * section headers, with a live permission summary on the Permission center
 * link.
 *
 * v0.2.6: the panel grew a modern look — every card leads with a colored icon
 * tile, the theme choice became a three-way segmented control with icons, and
 * a new Animations switch (default ON) gates every transition in the app. A
 * battery-optimization card under "Keep alive" protects the 24×7 watcher, and
 * the Permission center / Event log pages slide in and out.
 *
 * v0.3.4: the About section moved out — it is now a standalone page behind
 * the ⓘ icon in the top bar (see AboutScreen). The remaining copy was
 * trimmed to a minimal one-line-per-control style.
 */
@Composable
fun SettingsScreen(
    privilegeHealth: StateFlow<PrivilegeHealth>,
    recentEvents: StateFlow<List<EventLogEntry>>,
    permissions: StateFlow<PermissionSnapshot>,
    onRefreshPermissions: () -> Unit,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    animationsEnabled: Boolean,
    onAnimationsChange: (Boolean) -> Unit,
    onGrantShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onInstallShizuku: () -> Unit,
    onVerifyBridge: suspend () -> ShellCommandResult,
    selectedPrivilegeMode: String,
    onSelectPrivilegeMode: (String) -> Unit,
    recorderState: StateFlow<RecordingEngine.UiState>,
    liveLevel: StateFlow<Float>,
    autoRecordEnabled: Boolean,
    onAutoRecordChange: (Boolean) -> Unit,
    onRunCaptureProbe: suspend () -> CaptureCapability,
    voipCaptureEnabled: Boolean,
    onVoipCaptureChange: (Boolean) -> Unit,
    voipArmed: Boolean,
    onArmVoip: (Int, Intent) -> Unit,
    onDisarmVoip: () -> Unit,
    onClearEventLog: () -> Unit,
    onRerunOnboarding: () -> Unit,
    // v0.3.11: the rollback area — catalog + progress live in :app's
    // UpdateCoordinator and arrive here as mapped UI models. v0.3.12 adds
    // the blocked-install card and its two callbacks. v0.3.13 adds the
    // rollback way-chooser and the step-by-step callbacks.
    rollbackCatalog: RollbackCatalogUi,
    rollbackProgress: RollbackProgressUi?,
    rollbackBlocked: RollbackBlockedUi?,
    rollbackMethod: RollbackMethodUi?,
    // v0.3.23: the guided way's helper state.
    helperInstalled: Boolean,
    helperHandoffPending: Boolean,
    onLoadRollbackVersions: (force: Boolean) -> Unit,
    onRollbackTo: (RollbackVersionUi, RollbackMethodUi?, skipBackup: Boolean) -> Unit,
    onRetryRollback: () -> Unit,
    onOpenRollbackInstaller: () -> Unit,
    onUninstallForRollback: () -> Unit,
    onOpenRollbackDownloads: () -> Unit,
    // v0.3.23: install Helper 2.0 from the bundled APK / the hand-off.
    onInstallHelper: () -> Unit,
    onContinueInHelper: () -> Unit,
    // v0.3.20: the manual restore door (SAF pick of a downloaded backup).
    onRestoreBackupFile: () -> Unit,
    // v0.3.21: the in-place downgrade's availability (a live privilege
    // bridge) — forwarded to the sheet's way chooser.
    inPlaceDowngradeAvailable: Boolean,
    // v0.3.16/17: the data lifeline, mapped for the sheet.
    rollbackBackup: BackupStateUi?,
    // v0.3.13: the standalone uninstaller (Danger zone section). v0.3.15
    // adds the factory-reset entry beside it.
    onUninstallApp: () -> Unit,
    // v0.3.15: erase everything and restart fresh (Danger zone section).
    onResetApp: () -> Unit,
    // v0.3.17: the Version section's Auto Remind toggle — the way back from
    // the update page's "Do not remind me again".
    autoRemindEnabled: Boolean,
    onAutoRemindChange: (Boolean) -> Unit,
    currentVersion: String,
    // v0.3.18: the Version section's update availability + the Android 8–9
    // storage grant — forwarded to the root page verbatim.
    updateAvailableVersion: String?,
    needsStorageGrant: Boolean,
    onRequestStorageGrant: () -> Unit,
    storageGrantDenied: Boolean = false,
    onOpenAppSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
    // v0.3.17 (the user's scroll-memory fix): the scroll states are OWNED BY
    // THE APP SHELL — OneCRApp keeps them alive across its tab switches
    // (AnimatedContent removes this whole screen from composition when
    // another tab shows, and a screen-owned rememberSaveable did not survive
    // that round trip in practice). Same proven pattern as the dashboard and
    // About scroll states.
    rootScrollState: ScrollState,
    permissionScrollState: ScrollState,
    eventLogListState: androidx.compose.foundation.lazy.LazyListState,
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.ROOT) }

    // System back returns from the sub-pages to the settings root instead of
    // leaving the app (v0.2.3).
    BackHandler(enabled = page != SettingsPage.ROOT) { page = SettingsPage.ROOT }

    // v0.2.6: sub-pages slide in the direction of travel; instant when the
    // Animations switch is off.
    val motion = LocalMotionEnabled.current
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (motion) {
                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                (
                    slideInHorizontally(tween(MOTION_ENTER_MS)) { dir * it / 5 } +
                        fadeIn(tween(MOTION_ENTER_MS))
                    ) togetherWith (
                    slideOutHorizontally(tween(MOTION_EXIT_MS)) { -dir * it / 5 } +
                        fadeOut(tween(MOTION_EXIT_MS))
                    )
            } else {
                EnterTransition.None togetherWith ExitTransition.None
            }
        },
        label = "settingsPage",
    ) { target ->
        when (target) {
            SettingsPage.ROOT -> RootSettings(
                privilegeHealth = privilegeHealth,
                recentEvents = recentEvents,
                permissions = permissions,
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                animationsEnabled = animationsEnabled,
                onAnimationsChange = onAnimationsChange,
                onGrantShizukuPermission = onGrantShizukuPermission,
                onOpenShizuku = onOpenShizuku,
                onInstallShizuku = onInstallShizuku,
                onVerifyBridge = onVerifyBridge,
                selectedPrivilegeMode = selectedPrivilegeMode,
                onSelectPrivilegeMode = onSelectPrivilegeMode,
                recorderState = recorderState,
                liveLevel = liveLevel,
                autoRecordEnabled = autoRecordEnabled,
                onAutoRecordChange = onAutoRecordChange,
                onRunCaptureProbe = onRunCaptureProbe,
                voipCaptureEnabled = voipCaptureEnabled,
                onVoipCaptureChange = onVoipCaptureChange,
                voipArmed = voipArmed,
                onArmVoip = onArmVoip,
                onDisarmVoip = onDisarmVoip,
                onRerunOnboarding = onRerunOnboarding,
                onOpenPermissions = { page = SettingsPage.PERMISSIONS },
                onOpenEventLog = { page = SettingsPage.EVENT_LOG },
                rollbackCatalog = rollbackCatalog,
                rollbackProgress = rollbackProgress,
                rollbackBlocked = rollbackBlocked,
                rollbackMethod = rollbackMethod,
                helperInstalled = helperInstalled,
                helperHandoffPending = helperHandoffPending,
                onLoadRollbackVersions = onLoadRollbackVersions,
                onRollbackTo = onRollbackTo,
                onRetryRollback = onRetryRollback,
                onOpenRollbackInstaller = onOpenRollbackInstaller,
                onUninstallForRollback = onUninstallForRollback,
                onOpenRollbackDownloads = onOpenRollbackDownloads,
                onInstallHelper = onInstallHelper,
                onContinueInHelper = onContinueInHelper,
                onRestoreBackupFile = onRestoreBackupFile,
                inPlaceDowngradeAvailable = inPlaceDowngradeAvailable,
                onUninstallApp = onUninstallApp,
                onResetApp = onResetApp,
                autoRemindEnabled = autoRemindEnabled,
                onAutoRemindChange = onAutoRemindChange,
                rollbackBackup = rollbackBackup,
                currentVersion = currentVersion,
                updateAvailableVersion = updateAvailableVersion,
                needsStorageGrant = needsStorageGrant,
                onRequestStorageGrant = onRequestStorageGrant,
                storageGrantDenied = storageGrantDenied,
                onOpenAppSettings = onOpenAppSettings,
                scrollState = rootScrollState,
                modifier = modifier,
            )

            SettingsPage.PERMISSIONS -> PermissionCenterScreen(
                permissions = permissions,
                onRefreshPermissions = onRefreshPermissions,
                scrollState = permissionScrollState,
                onBack = { page = SettingsPage.ROOT },
                modifier = modifier,
            )

            SettingsPage.EVENT_LOG -> EventLogScreen(
                events = recentEvents,
                listState = eventLogListState,
                onClear = onClearEventLog,
                onBack = { page = SettingsPage.ROOT },
                modifier = modifier,
            )
        }
    }
}

// ---------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------

@Composable
private fun RootSettings(
    privilegeHealth: StateFlow<PrivilegeHealth>,
    recentEvents: StateFlow<List<EventLogEntry>>,
    permissions: StateFlow<PermissionSnapshot>,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    animationsEnabled: Boolean,
    onAnimationsChange: (Boolean) -> Unit,
    onGrantShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onInstallShizuku: () -> Unit,
    onVerifyBridge: suspend () -> ShellCommandResult,
    selectedPrivilegeMode: String,
    onSelectPrivilegeMode: (String) -> Unit,
    recorderState: StateFlow<RecordingEngine.UiState>,
    liveLevel: StateFlow<Float>,
    autoRecordEnabled: Boolean,
    onAutoRecordChange: (Boolean) -> Unit,
    onRunCaptureProbe: suspend () -> CaptureCapability,
    voipCaptureEnabled: Boolean,
    onVoipCaptureChange: (Boolean) -> Unit,
    voipArmed: Boolean,
    onArmVoip: (Int, Intent) -> Unit,
    onDisarmVoip: () -> Unit,
    onRerunOnboarding: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenEventLog: () -> Unit,
    rollbackCatalog: RollbackCatalogUi,
    rollbackProgress: RollbackProgressUi?,
    rollbackBlocked: RollbackBlockedUi?,
    rollbackMethod: RollbackMethodUi?,
    // v0.3.23: the guided way's helper state.
    helperInstalled: Boolean,
    helperHandoffPending: Boolean,
    onLoadRollbackVersions: (force: Boolean) -> Unit,
    onRollbackTo: (RollbackVersionUi, RollbackMethodUi?, skipBackup: Boolean) -> Unit,
    onRetryRollback: () -> Unit,
    onOpenRollbackInstaller: () -> Unit,
    onUninstallForRollback: () -> Unit,
    onOpenRollbackDownloads: () -> Unit,
    // v0.3.23: install Helper 2.0 from the bundled APK / the hand-off.
    onInstallHelper: () -> Unit,
    onContinueInHelper: () -> Unit,
    // v0.3.20: the manual restore door (SAF pick of a downloaded backup).
    onRestoreBackupFile: () -> Unit,
    // v0.3.21: the in-place downgrade's availability (a live privilege
    // bridge) — forwarded to the sheet's way chooser.
    inPlaceDowngradeAvailable: Boolean,
    // v0.3.13: the standalone uninstaller (Danger zone section). v0.3.15
    // adds the factory-reset entry beside it.
    onUninstallApp: () -> Unit,
    // v0.3.15: erase everything and restart fresh (Danger zone section).
    onResetApp: () -> Unit,
    // v0.3.17: the data lifeline + the Version section's Auto Remind toggle.
    autoRemindEnabled: Boolean,
    onAutoRemindChange: (Boolean) -> Unit,
    rollbackBackup: BackupStateUi?,
    currentVersion: String,
    // v0.3.18: the Version section knows whether an update exists — the
    // "Update oneCR" row goes dull and unclickable while none is known
    // (null = the coordinator has no newer release at hand).
    updateAvailableVersion: String?,
    // v0.3.18: the Android 8–9 storage grant the rollback backup needs —
    // surfaced by the rollback sheet (notice row + Grant button) until it
    // is in; v0.3.17 declared the permission but never asked for it, which
    // made every rollback on Android 8–9 stop with "Permission denied".
    needsStorageGrant: Boolean,
    onRequestStorageGrant: () -> Unit,
    storageGrantDenied: Boolean = false,
    onOpenAppSettings: () -> Unit = {},
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val health by privilegeHealth.collectAsState()
    val events by recentEvents.collectAsState()
    val recorderUiState by recorderState.collectAsState()
    val permissionSnapshot by permissions.collectAsState()
    val verifyScope = rememberCoroutineScope()
    var verifyResult by remember { mutableStateOf<ShellCommandResult?>(null) }
    // v0.3.11: the version sheet opens from the Version section at the end
    // of the list; the sheet itself self-loads the release catalog.
    // v0.3.16: the single sheet became TWO entries with a clean split — the
    // user asked for a rollback page that shows ONLY old versions and an
    // update page (same layout) that shows ONLY new ones. The filter value
    // is the sheet state: null = closed.
    var versionSheetFilter by rememberSaveable { mutableStateOf<RollbackSheetFilter?>(null) }

    // v0.3.13: the uninstaller's staged confirmations — 1 warning, 2 the
    // reminder, 3 the final ask. 0 means the dialogs are all closed.
    var uninstallStep by rememberSaveable { mutableStateOf(0) }

    // v0.3.15: the same staging for the factory reset — and the device
    // credential gate both destructive actions run through before anything
    // actually happens.
    var resetStep by rememberSaveable { mutableStateOf(0) }

    // v0.3.19: "Re-run startup" confirms itself before it fires — the user
    // asked to be asked again. It is not destructive (nothing is deleted;
    // the wizard offers Skip on a re-run), so one plain confirm dialog is
    // the right weight — not the three-gate dance the danger zone uses.
    var rerunStartupConfirm by rememberSaveable { mutableStateOf(false) }
    val credentialGate = rememberCredentialGate()

    /** Runs [action] only after the phone's own lock screen vouches for the user. */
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
            // No secure lock screen on this phone: there is nothing to verify
            // against, and every warning dialog has already been walked.
            onUnavailable = action,
            onCancelled = {},
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("Appearance")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconTile(Icons.Filled.Palette)
                    Text(
                        "Theme",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "Follows the phone's dark mode",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = mode == themeMode,
                            onClick = { onThemeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ThemeMode.entries.size,
                            ),
                            icon = {
                                Icon(
                                    imageVector = themeIcon(mode),
                                    contentDescription = null,
                                    modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                                )
                            },
                            label = { Text(themeSegmentLabel(mode)) },
                        )
                    }
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )

                // v0.2.6: the master motion switch — ON by default. Gates every
                // screen transition, crossfade and pulse in the app.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Animation,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Animations",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Screen and control motion",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = animationsEnabled,
                        onCheckedChange = onAnimationsChange,
                    )
                }
            }
        }

        SectionHeader("Privilege bridge")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconTile(
                        if (health.state == PrivilegeState.OK) Icons.Filled.CheckCircle else Icons.Filled.Key,
                        containerColor = if (health.state == PrivilegeState.OK) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        iconColor = if (health.state == PrivilegeState.OK) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    )
                    Text(
                        "Privilege bridge — ${health.mode.name.lowercase().replaceFirstChar { it.uppercase() }}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // v0.3.1: the v0.3.0 mode picker, restyled into the modern card.
                // Switching routes persists the choice and restarts the live
                // health monitor on the new bridge.
                // v0.3.19: the embedded-ADB route now also reads as OFF where
                // the OS cannot support it — Android 10 and older have no
                // wireless-debugging pairing API, so the row renders dimmed,
                // says why, and ignores taps (the onboarding wizard has gated
                // its twin since v0.3.0; the Settings card now matches).
                ModeRow(
                    title = "Embedded ADB",
                    detail = "Wireless debugging · no extra app · Android 11+",
                    selected = selectedPrivilegeMode == "EMBEDDED_ADB",
                    enabled = Build.VERSION.SDK_INT >= 30,
                    onClick = { onSelectPrivilegeMode("EMBEDDED_ADB") },
                )
                ModeRow(
                    title = "Shizuku",
                    detail = "Separate app · Android 8+",
                    selected = selectedPrivilegeMode == "SHIZUKU",
                    onClick = { onSelectPrivilegeMode("SHIZUKU") },
                )

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )

                Text(
                    health.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // v0.3.19: the health line sits in a fixed four-line area —
                    // connect/disconnect messages re-word it in place instead
                    // of reflowing everything below the card.
                    minLines = 1,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )

                when (health.action) {
                    PrivilegeAction.INSTALL_SHIZUKU ->
                        OutlinedButton(onClick = onInstallShizuku) { Text("Install Shizuku") }

                    PrivilegeAction.START_SHIZUKU ->
                        OutlinedButton(onClick = onOpenShizuku) { Text("Open Shizuku and start it") }

                    PrivilegeAction.GRANT_PERMISSION ->
                        OutlinedButton(onClick = onGrantShizukuPermission) { Text("Grant permission in Shizuku") }

                    PrivilegeAction.REPAIR ->
                        OutlinedButton(onClick = onRerunOnboarding) { Text("Re-run setup") }

                    PrivilegeAction.NONE -> Unit
                }

                if (health.state == PrivilegeState.OK) {
                    if (verifyResult == null) {
                        OutlinedButton(onClick = {
                            verifyScope.launch { verifyResult = onVerifyBridge() }
                        }) { Text("Verify bridge") }
                    } else {
                        val result = verifyResult
                        Text(
                            if (result?.ok == true) {
                                "Shell check: ${result.combinedOutput.lineSequence().firstOrNull().orEmpty()}"
                            } else {
                                "Shell check failed: ${result?.combinedOutput.orEmpty()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            // v0.3.19: fixed two-line budget (ellipsis) so the
                            // shell's reply cannot stretch the card.
                            minLines = 1,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { verifyResult = null }) { Text("Re-run check") }
                    }
                }
            }
        }

        // Capture (M3, v0.3.6): the shell recorder lives here
        SectionHeader("Capture")
        CaptureCard(
            recorderState = recorderUiState,
            liveLevel = liveLevel,
            autoRecordEnabled = autoRecordEnabled,
            onAutoRecordChange = onAutoRecordChange,
            onRunProbe = onRunCaptureProbe,
            voipCaptureEnabled = voipCaptureEnabled,
            onVoipCaptureChange = onVoipCaptureChange,
            voipArmed = voipArmed,
            onArmVoip = onArmVoip,
            onDisarmVoip = onDisarmVoip,
        )

        SectionHeader("Keep alive")
        BatteryCard()

        SectionHeader("Permissions and diagnostics")
        SettingsLink(
            icon = Icons.Filled.Notifications,
            title = "Permission center",
            // v0.3.11: counts derive from the snapshot — a sixth grant can
            // never leave this row saying "5" again.
            detail = if (permissionSnapshot.allGranted) {
                "All ${permissionSnapshot.grantTotal} grants in place"
            } else {
                "${permissionSnapshot.grantedCount} of ${permissionSnapshot.grantTotal} granted"
            },
            onClick = onOpenPermissions,
        )

        SettingsLink(
            icon = Icons.AutoMirrored.Filled.List,
            title = "Event log",
            detail = "${events.size} events · local only",
            onClick = onOpenEventLog,
        )

        // v0.3.18: the user asked for an always-reachable way back into the
        // startup wizard. The privilege card's "Re-run setup" only appears
        // when the bridge needs repair; this row re-runs the wizard any
        // time — and the wizard offers Skip on a re-run, so nothing is
        // forced (first launches still walk through every step).
        // v0.3.19: the row confirms before it opens the wizard.
        SectionHeader("Maintenance")
        SettingsLink(
            icon = Icons.Filled.RestartAlt,
            title = "Re-run startup",
            detail = "Walk through the setup wizard again — Skip stays available",
            onClick = { rerunStartupConfirm = true },
        )

        SectionHeader("Coming next")
        FutureCard(
            icon = Icons.Filled.PlayArrow,
            title = "Recordings library",
            detail = "Player, tags, full-text search, export",
            milestone = "M4",
        )
        FutureCard(
            icon = Icons.Filled.Star,
            title = "On-device AI",
            detail = "Whisper transcription + llama.cpp summaries, fully offline",
            milestone = "M5",
        )

        // v0.3.11: the rollback area — the last stop on the page. Opens the
        // bottom sheet that lists every GitHub release, warns twice about a
        // downgrade, then downloads through the system DownloadManager and
        // walks a blocked install through the uninstall route (v0.3.12).
        // v0.3.13: the way-chooser (helper / manual — v0.3.14 dropped the
        // direct test option) renders inside the sheet after the confirmations.
        //
        // v0.3.16: the user asked for a clean split — a ROLLBACK page that
        // lists only old versions and an UPDATE page (same layout) that
        // lists only new ones. v0.3.17: the separate "Restore a data backup"
        // entry is GONE — rollback backups restore themselves automatically
        // now (the helper couriers the archive back after the reinstall) —
        // and an **Auto Remind** toggle joins the section as the way back
        // from the update page's "Do not remind me again" checkbox.
        SectionHeader("Version")
        // v0.3.18: dull and unclickable while no newer release is known —
        // opening the update page just to read "nothing newer is published"
        // is a dead end. About → "Check for updates" still runs a real
        // check and lights this row again the moment one lands.
        SettingsLink(
            icon = Icons.Filled.RocketLaunch,
            title = "Update oneCR",
            detail = if (updateAvailableVersion != null) {
                "v$updateAvailableVersion is ready to install"
            } else {
                "No updates found · current v$currentVersion"
            },
            enabled = updateAvailableVersion != null,
            onClick = { versionSheetFilter = RollbackSheetFilter.NEWER_ONLY },
        )
        SettingsLink(
            icon = Icons.Filled.History,
            title = "Roll back oneCR",
            detail = "Older releases · your data is backed up and restored automatically",
            onClick = { versionSheetFilter = RollbackSheetFilter.OLDER_ONLY },
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                IconTile(Icons.Filled.Notifications)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Auto Remind",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (autoRemindEnabled) {
                            "New updates announce themselves when oneCR opens"
                        } else {
                            "Update reminders are off — turned off from the update page"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // v0.3.19: one two-line area for both states — flipping
                        // the toggle swaps words, not the card's height.
                        minLines = 1,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = autoRemindEnabled, onCheckedChange = onAutoRemindChange)
            }
        }

        // v0.3.13: the danger zone — a real uninstaller. Three stages of
        // warnings (what is deleted, a reminder that nothing can be
        // recovered, the final ask) before Android's own uninstall dialog
        // opens; the system dialog is the last gate and does the deletion.
        //
        // v0.3.15: the section wears the error color end to end — header,
        // tiles, borders — so dangerous controls can never be mistaken for
        // ordinary settings. A Reset entry joins the uninstaller, and both
        // actions end with the phone's own lock screen (fingerprint, face,
        // PIN, pattern or password) verifying the device's main user before
        // Android is asked to do anything. The most destructive action sits
        // at the very bottom of the page.
        SectionHeader("Danger zone", color = MaterialTheme.colorScheme.error)
        DangerLink(
            icon = Icons.Filled.RestartAlt,
            title = "Reset oneCR",
            detail = "Delete all data and restart fresh — the app stays installed",
            onClick = { resetStep = 1 },
        )
        DangerLink(
            icon = Icons.Filled.DeleteForever,
            title = "Uninstall oneCR",
            detail = "Remove the app with all recordings and data",
            onClick = { uninstallStep = 1 },
        )
    }

    if (versionSheetFilter != null) {
        RollbackSheet(
            catalog = rollbackCatalog,
            progress = rollbackProgress,
            blocked = rollbackBlocked,
            currentVersion = currentVersion,
            method = rollbackMethod,
            onLoadVersions = onLoadRollbackVersions,
            onRollbackTo = onRollbackTo,
            onRetryDownload = onRetryRollback,
            onOpenInstaller = onOpenRollbackInstaller,
            onUninstall = onUninstallForRollback,
            onOpenDownloads = onOpenRollbackDownloads,
            onInstallHelper = onInstallHelper,
            onContinueInHelper = onContinueInHelper,
            onDismiss = { versionSheetFilter = null },
            filter = versionSheetFilter ?: RollbackSheetFilter.ALL,
            backup = rollbackBackup,
            // v0.3.18: the Android 8–9 storage grant — the sheet asks on
            // open and keeps an actionable row until the grant is in.
            needsStorageGrant = needsStorageGrant,
            onRequestStorageGrant = onRequestStorageGrant,
            storageGrantDenied = storageGrantDenied,
            onOpenAppSettings = onOpenAppSettings,
            // v0.3.20: the manual restore door (SAF pick of a downloaded
            // oneCR-data-backup zip).
            onRestoreBackupFile = onRestoreBackupFile,
            // v0.3.21: the in-place way leads the chooser while the bridge
            // can run `pm install -r -d`.
            inPlaceAvailable = inPlaceDowngradeAvailable,
            // v0.3.23: the guided way's helper state.
            helperInstalled = helperInstalled,
            helperHandoffPending = helperHandoffPending,
        )
    }

    // v0.3.19: the "Re-run startup" confirmation — a re-run replays the
    // wizard over live settings, so the dialog says what that means and
    // what it never does (delete anything) before the wizard opens.
    if (rerunStartupConfirm) {
        AlertDialog(
            onDismissRequest = { rerunStartupConfirm = false },
            icon = { Icon(imageVector = Icons.Filled.RestartAlt, contentDescription = null) },
            title = { Text("Re-run the startup wizard?") },
            text = {
                Text(
                    "oneCR replays the setup steps you walked on first launch — device " +
                        "check, privilege bridge, permissions. Nothing is deleted and you " +
                        "can Skip at any step; only choices you actively change are " +
                        "updated.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    rerunStartupConfirm = false
                    onRerunOnboarding()
                }) { Text("Re-run startup") }
            },
            dismissButton = {
                TextButton(onClick = { rerunStartupConfirm = false }) { Text("Cancel") }
            },
        )
    }

    // v0.3.13: the uninstaller's three gates. Each dialog is a full stop —
    // Cancel is always equally reachable, and the destructive action only
    // ever fires from the third, after two full screens of warnings.
    when (uninstallStep) {
        1 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = { Icon(imageVector = Icons.Filled.DeleteForever, contentDescription = null) },
            title = { Text("Uninstall oneCR?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This removes oneCR completely, the way an app uninstaller does:")
                    Text("\u2022 The app itself\n\u2022 Every recording — they live in oneCR's private storage\n\u2022 Settings, the event log, downloaded models and update files")
                    Text(
                        "Recordings you already exported elsewhere and APKs in your " +
                            "Downloads folder survive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { Button(onClick = { uninstallStep = 2 }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { uninstallStep = 0 }) { Text("Cancel") } },
        )

        2 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Are you absolutely sure?") },
            text = {
                Text(
                    "This is the last reminder before the point of no return. Uninstalling " +
                        "permanently deletes every recording, every setting and the whole " +
                        "event log. Nothing is backed up anywhere — once oneCR is gone, " +
                        "none of it can be recovered.",
                )
            },
            confirmButton = {
                Button(onClick = { uninstallStep = 3 }) { Text("Yes, I understand") }
            },
            dismissButton = {
                TextButton(onClick = { uninstallStep = 0 }) { Text("Keep oneCR") }
            },
        )

        3 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Final confirmation") },
            text = {
                // v0.3.15: the dialog now says what the next screen is — the
                // phone's own verification — so the system sheet after it is
                // never a surprise.
                Text(
                    "Tap \"Uninstall now\" and your phone asks you to verify it's you " +
                        "(fingerprint, face, PIN or pattern). After that Android's own " +
                        "uninstall dialog appears — confirm it there, and oneCR plus all " +
                        "of its data is deleted. If you only meant to try an older " +
                        "version, use Roll back oneCR above instead.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        uninstallStep = 0
                        withCredentialVerification(onUninstallApp)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Uninstall now") }
            },
            dismissButton = {
                TextButton(onClick = { uninstallStep = 0 }) { Text("Cancel") }
            },
        )
    }

    // v0.3.15: the factory reset's three gates — the same rhythm as the
    // uninstaller (what is erased, the point of no return, the final ask),
    // then the phone verifies its main user, then everything is wiped and
    // oneCR restarts from zero.
    when (resetStep) {
        1 -> AlertDialog(
            onDismissRequest = { resetStep = 0 },
            icon = { Icon(imageVector = Icons.Filled.RestartAlt, contentDescription = null) },
            title = { Text("Reset oneCR?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This erases everything oneCR has stored and restarts it as if freshly installed:")
                    Text(
                        "\u2022 Every recording\n" +
                            "\u2022 Settings, the event log and downloaded models\n" +
                            "\u2022 The setup you completed on first launch",
                    )
                    Text(
                        "The app itself stays installed. Recordings you already exported " +
                            "elsewhere survive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { Button(onClick = { resetStep = 2 }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { resetStep = 0 }) { Text("Cancel") } },
        )

        2 -> AlertDialog(
            onDismissRequest = { resetStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Are you absolutely sure?") },
            text = {
                Text(
                    "This is the last reminder before the point of no return. Resetting " +
                        "permanently deletes every recording, every setting and the whole " +
                        "event log. Nothing is backed up anywhere — once oneCR is reset, " +
                        "none of it can be recovered. The app then restarts from zero and " +
                        "walks you through setup again.",
                )
            },
            confirmButton = {
                Button(onClick = { resetStep = 3 }) { Text("Yes, I understand") }
            },
            dismissButton = {
                TextButton(onClick = { resetStep = 0 }) { Text("Keep my data") }
            },
        )

        3 -> AlertDialog(
            onDismissRequest = { resetStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.RestartAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Final confirmation") },
            text = {
                Text(
                    "Tap \"Reset now\" and your phone asks you to verify it's you " +
                        "(fingerprint, face, PIN or pattern). After that everything is " +
                        "erased and oneCR restarts fresh. If you would rather remove the " +
                        "app completely, use Uninstall oneCR below instead.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        resetStep = 0
                        withCredentialVerification(onResetApp)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Reset now") }
            },
            dismissButton = {
                TextButton(onClick = { resetStep = 0 }) { Text("Cancel") }
            },
        )
    }
}

// ---------------------------------------------------------------------
// Capture — the M3 diagnostics card
// ---------------------------------------------------------------------

/**
 * The capture diagnostics card (M3, v0.3.6): the auto-record switch, the live
 * recorder state and the audio-source probe — which privileged sources really
 * return audio on this device, i.e. the fallback chain the recorder follows.
 *
 * v0.3.19 — the zone now opens COLLAPSED: one "Call capture" header row with
 * a chevron (the user asked: the two toggles must not sit wide open on page
 * load). Tapping the header expands the zone and reveals the toggles, the
 * arming flow and the probe inside; tapping again folds it back. The
 * expansion is remembered across recompositions (not process death — a
 * settings page rebuilds folded).
 *
 * Same release, the layout-stability pass: every dynamic text in the card
 * carries a fixed line budget with ellipsis (status 1–2 lines, VoIP status
 * exactly 2, probe result 3), so state changes replace words inside a
 * constant area instead of reflowing the whole Settings page.
 */
@Composable
private fun CaptureCard(
    recorderState: RecordingEngine.UiState,
    liveLevel: StateFlow<Float>,
    autoRecordEnabled: Boolean,
    onAutoRecordChange: (Boolean) -> Unit,
    onRunProbe: suspend () -> CaptureCapability,
    voipCaptureEnabled: Boolean,
    onVoipCaptureChange: (Boolean) -> Unit,
    voipArmed: Boolean,
    onArmVoip: (Int, Intent) -> Unit,
    onDisarmVoip: () -> Unit,
) {
    val probeScope = rememberCoroutineScope()
    var probeResult by remember { mutableStateOf<CaptureCapability?>(null) }
    var probing by remember { mutableStateOf(false) }

    // v0.3.19: folded at open — "Call capture ›" only, toggles hidden inside.
    var expanded by rememberSaveable { mutableStateOf(false) }

    // v0.3.9 — the M3 diagnostics completion: a live input-level meter fed by
    // the recording engine's pump loop (RMS of the stream, ~10 updates/s).
    // While recording it proves the capture chain is actually delivering
    // audio — the "working sources" probe alone cannot show that.
    val level by liveLevel.collectAsState()

    // v0.3.7 arming flow: ask for the microphone first (the second capture
    // path is optional and degrades gracefully when declined), then the
    // system MediaProjection consent dialog. The engine's armVoip parks the
    // consent and satisfies the Android 14 foreground-type order.
    val context = LocalContext.current
    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            onArmVoip(result.resultCode, data)
        }
    }
    fun requestProjection() {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm != null) projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { requestProjection() }
    fun armFlow() {
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (micGranted) requestProjection() else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // v0.3.19: the header is the toggle — the whole row expands and
            // folds the zone, with the chevron mirroring the state (› folded,
            // ⌄ expanded). The status line under the title stays visible in
            // both states: a collapsed card still says whether it records.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
            ) {
                val recording = recorderState is RecordingEngine.UiState.Recording
                IconTile(
                    if (recording) Icons.Filled.CheckCircle else Icons.Filled.Mic,
                    containerColor = if (recording) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    iconColor = if (recording) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Call capture",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when (val rs = recorderState) {
                            is RecordingEngine.UiState.Recording ->
                                "Recording now — ${rs.sourceLabel.lowercase().replace('_', ' ')}"

                            is RecordingEngine.UiState.Finalizing -> "Saving the file…"
                            is RecordingEngine.UiState.Failed -> "Last attempt failed: ${rs.message}"
                            RecordingEngine.UiState.Idle -> "Idle — ready to record"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // v0.3.19: the status lives in a fixed 1–2-line area —
                        // a long failure message can never stretch the row.
                        minLines = 1,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = if (expanded) {
                        Icons.Filled.KeyboardArrowDown
                    } else {
                        Icons.Filled.KeyboardArrowRight
                    },
                    contentDescription = if (expanded) {
                        "Collapse call capture"
                    } else {
                        "Expand call capture"
                    },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // v0.3.19: the toggles, arming flow, live meter and probe live
            // INSIDE the zone — rendered only while it is expanded.
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Live input level (v0.3.9): only meaningful while a session runs.
            if (recorderState is RecordingEngine.UiState.Recording) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Live input level",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${(level * 100).toInt().coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (level > 0.01f) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                LinearProgressIndicator(
                    progress = { level.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                if (level <= 0.01f) {
                    Text(
                        "Meter is flat — the source may be silent on this device. " +
                            "Run the audio probe below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            // Auto-record: start the shell recorder when a cellular call connects.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.PhoneInTalk,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Auto-record calls",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Start recording automatically when a call connects. " +
                            "The Dashboard's Record-now button works regardless.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = autoRecordEnabled, onCheckedChange = onAutoRecordChange)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // VoIP dual-path capture (v0.3.7): armed MediaProjection + mic mix.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Forum,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "VoIP call capture",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (voipArmed) {
                            "Armed — internet calls (WhatsApp, Telegram…) will be recorded"
                        } else {
                            "Not armed. Arm once per app session to record internet calls."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // v0.3.19: both states share one two-line area — arming
                        // swaps the words without moving anything around it.
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = voipCaptureEnabled, onCheckedChange = onVoipCaptureChange)
            }

            if (Build.VERSION.SDK_INT >= 29) {
                if (voipArmed) {
                    OutlinedButton(onClick = onDisarmVoip, modifier = Modifier.fillMaxWidth()) {
                        Text("Disarm VoIP capture")
                    }
                } else {
                    Button(onClick = { armFlow() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Arm VoIP capture")
                    }
                }
                Text(
                    "Android hides other apps' call audio. oneCR mixes the playback it is " +
                        "allowed to capture with your microphone — speakerphone keeps the " +
                        "other side audible.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "VoIP capture needs Android 10 or newer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Text(
                "Audio probe — opens the privileged capture sources for a moment " +
                    "and reports which ones really return audio on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val result = probeResult
            if (result == null) {
                OutlinedButton(
                    onClick = {
                        probing = true
                        probeScope.launch {
                            probeResult = runCatching { onRunProbe() }.getOrNull()
                            probing = false
                        }
                    },
                    enabled = !probing,
                ) {
                    Text(if (probing) "Probing sources…" else "Run audio probe")
                }
            } else {
                Text(
                    text = buildString {
                        append(result.notes)
                        if (result.workingSources.isNotEmpty()) {
                            append(" · ")
                            append("${result.sampleRateHz} Hz")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result.workingSources.isEmpty()) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    // v0.3.19: the probe report is capped at three lines so a
                    // chatty device cannot push the page around.
                    minLines = 1,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { probeResult = null }) { Text("Re-run probe") }
            }
            } // v0.3.19: end of the expanded capture zone — folded shows header only
        }
    }
}

/**
 * The battery-exemption card (v0.2.6): many OEM ROMs pause background apps
 * unless they are exempt from battery optimization. Exempting oneCR is what
 * keeps the watcher (and its notification) alive when the app itself is
 * closed. The state is re-read on every recomposition, so coming back from
 * the system dialog updates the card instantly.
 */
@Composable
private fun BatteryCard() {
    val context = LocalContext.current
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val exempt = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true

    if (exempt) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(Icons.Filled.CheckCircle)
                Column {
                    Text(
                        "Battery optimization",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Exempt — the watcher survives app close",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.BatteryChargingFull,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "Battery optimization",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        "Your ROM may pause the watcher when oneCR is closed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                    .setData(Uri.parse("package:${context.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }
                        },
                    ) {
                        Text("Allow")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Reusable pieces
// ---------------------------------------------------------------------

// IconTile lives in core/designsystem since v0.3.11 — shared with the
// permission center's status rows instead of a private copy per screen.

@Composable
private fun SettingsLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
    // v0.3.18: the no-update state — the row renders dimmed and ignores
    // taps ("Update oneCR" is the only caller that uses this today).
    enabled: Boolean = true,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon)
            Column(modifier = Modifier.weight(1f)) {
                // v0.3.11: SemiBold — every other card title in the app is.
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                // v0.3.19: the detail sits in a fixed two-line area with
                // ellipsis — a state change re-words it without ever
                // stretching the row and shifting the page below.
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * v0.3.15: the Danger zone's row style. Same shape as [SettingsLink] so the
 * page stays coherent, but everything that carries meaning is drawn in the
 * theme's error color — a tinted tile, a red title, a red outline — so a
 * destructive entry reads as dangerous at a glance and cannot be mistaken
 * for an ordinary setting.
 */
@Composable
private fun DangerLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
) {
    val error = MaterialTheme.colorScheme.error
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, error.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                icon,
                containerColor = error.copy(alpha = 0.16f),
                iconColor = error,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = error,
                )
                // v0.3.19: fixed two-line budget, like SettingsLink above.
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = error.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
private fun FutureCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    milestone: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                icon,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                iconColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                // v0.3.11: SemiBold — matching the SettingsLink titles.
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                // v0.3.19: fixed two-line budget, like the rest of the page.
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PillChip(milestone)
        }
    }
}

/**
 * One privilege route in the Settings mode picker (v0.3.0, restyled v0.3.1).
 * A radio row inside the Privilege bridge card — tapping it switches the live
 * bridge and restarts the health monitor on the new route.
 *
 * v0.3.19: an OS-unsupported route renders dull (dimmed, with the reason
 * appended to its detail) and ignores taps — same contract as the
 * onboarding wizard's ModeOption.
 */
@Composable
private fun ModeRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Column {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                detail + if (!enabled) " — unavailable on this Android version" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

