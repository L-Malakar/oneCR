package com.lmalakar.onecr.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lmalakar.onecr.AppContainer
import com.lmalakar.onecr.R
import com.lmalakar.onecr.core.designsystem.motion.LocalMotionEnabled
import com.lmalakar.onecr.core.designsystem.motion.MOTION_ENTER_MS
import com.lmalakar.onecr.core.designsystem.motion.MOTION_EXIT_MS
import com.lmalakar.onecr.core.designsystem.theme.AmberAccent
import com.lmalakar.onecr.core.designsystem.theme.BadgeInk
import com.lmalakar.onecr.feature.library.LibraryScreen
import com.lmalakar.onecr.feature.onboarding.FoundPairingService
import com.lmalakar.onecr.feature.onboarding.OnboardingScreen
import com.lmalakar.onecr.feature.settings.AboutScreen
import com.lmalakar.onecr.feature.settings.RollbackCatalogUi
import com.lmalakar.onecr.feature.settings.RollbackProgressUi
import com.lmalakar.onecr.feature.settings.RollbackVersionUi
import com.lmalakar.onecr.feature.settings.RollbackBlockedUi
import com.lmalakar.onecr.feature.settings.RollbackBlockReasonUi
import com.lmalakar.onecr.feature.settings.RollbackMethodUi
import com.lmalakar.onecr.feature.settings.SettingsScreen
import com.lmalakar.onecr.privilege.api.PrivilegeAction
import com.lmalakar.onecr.privilege.api.PrivilegeMode
import com.lmalakar.onecr.service.detection.CallDetectionService
import com.lmalakar.onecr.service.detection.DetectionContract
import com.lmalakar.onecr.ui.dashboard.DashboardScreen
import com.lmalakar.onecr.ui.notifications.NotificationCenterScreen
import com.lmalakar.onecr.ui.notifications.NotifTab
import com.lmalakar.onecr.ui.update.DiscontinuedScreen
import com.lmalakar.onecr.ui.update.UpdateScreen
import com.lmalakar.onecr.feature.settings.RollbackSheet
import com.lmalakar.onecr.feature.settings.BackupStateUi
import com.lmalakar.onecr.feature.settings.UpdateCheckUi
import com.lmalakar.onecr.update.GithubReleases
import com.lmalakar.onecr.update.RollbackDataBackup
import com.lmalakar.onecr.update.DownloadState
import com.lmalakar.onecr.update.ManualCheck
import com.lmalakar.onecr.update.RollbackBlockReason
import com.lmalakar.onecr.update.RollbackCatalog
import com.lmalakar.onecr.update.RollbackMethod
import com.lmalakar.onecr.update.UpdateCheck
import com.lmalakar.onecr.update.UpdateInfo

/** Model imports kept off the hot path; icons come from material-icons-core. */
private enum class TopLevelTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Dashboard", Icons.Filled.Home),
    LIBRARY("Library", Icons.Filled.PlayArrow),
    SETTINGS("Settings", Icons.Filled.Settings),
}

/** Second back press within this window confirms the exit (v0.2.3). */
private const val EXIT_CONFIRM_WINDOW_MS = 2_200L

/** Walk up the context wrappers to the hosting Activity (for a controlled exit). */
private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * v0.2.3 shell: branded top app bar (logo + tab + version) with a notification
 * bell on the top-right; the bell opens the notification center — one place for
 * everything the app needs, its errors and its activity log.
 *
 * v0.2.6: the logo + name block in the top bar is a home button — tapping it
 * always returns to the Dashboard, from wherever the user is. Tabs and the
 * notification center animate (slide + fade) when the Animations setting is
 * on (default), and swap instantly when it is off.
 *
 * v0.3.1 (restoring the v0.2.6 shell on top of the v0.3.0 bridge): the wizard
 * carries a privilege-mode route (embedded ADB / Shizuku) and shows the Skip
 * button ONLY when it is re-run from Settings — first launches walk through
 * setup once, as requested.
 *
 * Back navigation (v0.2.3): system back now walks the user back through the
 * screens they visited instead of killing the app. Sub-screens (notification
 * center, settings pages, onboarding steps) intercept back first via their own
 * BackHandlers; the shell then pops the visited-tab history, and only when no
 * history is left does it ask for a second press within a short window before
 * finishing the activity.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneCRApp(container: AppContainer) {
    val context = LocalContext.current
    var showOnboarding by rememberSaveable {
        mutableStateOf(!container.settings.onboardingCompleted)
    }
    // True only when the wizard was opened again from Settings (or the
    // notification center's repair action). First launch never offers Skip —
    // the user must walk through setup once; re-runs do.
    var onboardingIsRerun by rememberSaveable { mutableStateOf(false) }
    // Privilege route chosen inside the wizard (embedded ADB on Android 11+,
    // Shizuku otherwise as the initial suggestion).
    var wizardMode by rememberSaveable {
        mutableStateOf(
            container.settings.privilegeMode
                ?: if (android.os.Build.VERSION.SDK_INT >= 30) {
                    PrivilegeMode.EMBEDDED_ADB.name
                } else {
                    PrivilegeMode.SHIZUKU.name
                },
        )
    }
    var showNotificationCenter by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    val notificationModel by container.notificationCenter.model.collectAsState()

    // Update state is collected once at the shell level: the update page reads
    // it at the bottom of the composition, and the About page's manual
    // "Check for updates" row reads it here (v0.3.5).
    val updateInfo by container.updateCoordinator.available.collectAsState()
    val updateManualCheck by container.updateCoordinator.manualCheck.collectAsState()
    // v0.3.10: the install grant as state — the update page's helper line
    // updates the moment the user returns from the grant screen instead of
    // sticking until an unrelated recomposition.
    val canInstallApks by container.updateCoordinator.canInstall.collectAsState()

    // v0.3.11: the rollback catalog + the confirmed rollback target, mapped
    // onto the feature module's UI models for the Settings rollback sheet.
    // v0.3.12 adds the blocked-install card (Android refusing the APK).
    val rollbackCatalogRaw by container.updateCoordinator.rollbackCatalog.collectAsState()
    val rollbackTarget by container.updateCoordinator.rollbackTarget.collectAsState()
    val rollbackBlockedRaw by container.updateCoordinator.rollbackBlocked.collectAsState()
    val rollbackMethodRaw by container.updateCoordinator.rollbackMethod.collectAsState()
    // v0.3.22: the retired helper's presence drives the cleanup card.
    val helperInstalled by container.updateCoordinator.helperInstalled.collectAsState()
    val helperHandoffPending by container.updateCoordinator.helperHandoffPending.collectAsState()
    // v0.3.21: the in-place downgrade's availability — the way-chooser leads
    // with it while the privilege bridge can run `pm install -r -d`.
    val inPlaceDowngradeAvailable by container.updateCoordinator
        .inPlaceDowngradeAvailable.collectAsState()
    val updateDownloadState by container.updateCoordinator.download.collectAsState()

    // v0.3.16/17: the data lifeline, mapped for the sheets (the feature
    // module cannot see the coordinator types).
    val backupStateRaw by container.updateCoordinator.backupState.collectAsState()
    // Mapped onto the feature module's plain UI models — :feature:settings
    // cannot see the coordinator types (no reverse :app dependency).
    val backupUi = when (val b = backupStateRaw) {
        RollbackDataBackup.BackupState.Idle -> BackupStateUi.Idle
        RollbackDataBackup.BackupState.Creating -> BackupStateUi.Creating
        is RollbackDataBackup.BackupState.Done -> BackupStateUi.Done(b.fileName)
        is RollbackDataBackup.BackupState.Failed -> BackupStateUi.Failed(b.message)
        // v0.3.20: the user-confirmed backup-less rollback — the sheet shows
        // the amber "skipped at your request" warning card.
        RollbackDataBackup.BackupState.Skipped -> BackupStateUi.Skipped
    }

    // v0.3.14: the Later probe, the forced discontinued page and the update
    // page opened FROM it — plus the "Other versions" sheet the update page
    // can now raise from anywhere (discontinued mode included).
    val laterProbe by container.updateCoordinator.laterProbe.collectAsState()
    // v0.3.17: the "Auto Remind" toggle's live mirror of the suppression.
    val remindersSuppressedNow by container.updateCoordinator.remindersSuppressedState.collectAsState()
    val discontinued by container.updateCoordinator.discontinued.collectAsState()
    val discontinuedUpdateVisible by container.updateCoordinator.discontinuedUpdateVisible.collectAsState()
    var showVersionsSheet by rememberSaveable { mutableStateOf(false) }

    // v0.3.18: the legacy storage grant (Android 8–9). The rollback's data
    // backup zip needs a runtime WRITE grant to land in the public Downloads
    // folder — v0.3.17 declared the permission but never asked for it, which
    // made every rollback on Android 8–9 die on "Backup failed: … (Permission
    // denied)" and stop. The rollback sheet asks on open and keeps an
    // actionable row until the grant lands; the tick invalidates the derived
    // state the moment the system dialog answers.
    //
    // v0.3.20 item 1: after a FIRST-TRY DENIAL the ask comes back on every
    // Roll back tap (the sheet's storage gate re-fires this launcher), and
    // the launcher asks for READ alongside WRITE — the same grant the
    // post-rollback restore sweep needs to FIND the archive a fresh install
    // no longer owns (Android 10–12: READ widens the MediaStore query).
    var storageGrantTick by remember { mutableIntStateOf(0) }
    var storageGrantDenied by remember { mutableStateOf(false) }
    val storageGrantLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        storageGrantDenied = grants.values.any { !it }
        storageGrantTick++
    }
    val needsLegacyStorageGrant = remember(storageGrantTick) {
        Build.VERSION.SDK_INT < 29 &&
            !RollbackDataBackup.legacyStorageGranted(context)
    }

    // v0.3.20: the manual restore door — the system file picker (SAF) needs
    // NO permission on any Android version, so a rolled-back install can
    // always load its data back by picking the Downloads archive by hand.
    val restoreBackupPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            container.updateCoordinator.restoreFromPickedBackup(uri)
        }
    }

    // Mapped onto the feature module's plain UI models — :feature:settings
    // cannot see the coordinator types (no reverse :app dependency).
    val rollbackCatalogUi = when (val rc = rollbackCatalogRaw) {
        RollbackCatalog.Idle -> RollbackCatalogUi.Idle
        RollbackCatalog.Loading -> RollbackCatalogUi.Loading
        is RollbackCatalog.Loaded -> RollbackCatalogUi.Loaded(
            rc.releases.map { info -> info.toRollbackUi(container.appInfo.versionName) },
        )
        is RollbackCatalog.Failed -> RollbackCatalogUi.Failed(noAnswer = rc.noAnswer)
    }
    val rollbackProgressUi = rollbackTarget?.let { target ->
        val running = updateDownloadState as? DownloadState.Running
        // v0.3.21: the in-place step rides the same card with a status line
        // that says INSTALL, not download — no bytes move during it.
        val installing = updateDownloadState as? DownloadState.InstallingInPlace
        RollbackProgressUi(
            version = running?.versionName ?: installing?.versionName ?: target.versionName,
            running = updateDownloadState is DownloadState.Running || installing != null,
            bytes = running?.bytes ?: 0L,
            totalBytes = running?.totalBytes,
            done = updateDownloadState is DownloadState.Done,
            failed = updateDownloadState is DownloadState.Failed,
            message = (updateDownloadState as? DownloadState.Failed)?.message.orEmpty(),
            statusLine = installing?.let {
                "Installing v${it.versionName} in place — nothing is deleted…"
            },
        )
    }
    val rollbackBlockedUi = rollbackBlockedRaw?.let { blocked ->
        RollbackBlockedUi(
            version = blocked.targetVersion,
            reason = when (blocked.reason) {
                RollbackBlockReason.DOWNGRADE -> RollbackBlockReasonUi.DOWNGRADE
                RollbackBlockReason.SIGNATURE -> RollbackBlockReasonUi.SIGNATURE
            },
            apkInDownloads = blocked.apkInDownloads,
            releaseUrl = rollbackTarget?.releaseUrl
                ?: "https://github.com/${GithubReleases.REPO}/releases",
        )
    }
    // v0.3.13: the chosen rollback way, mapped for the sheet's cards.
    val rollbackMethodUi = rollbackMethodRaw.toUiMethod()

    // v0.3.7: the VoIP arm state drives the Settings capture card.
    val voipArmed by container.recorder.voipArmed.collectAsState()

    // Visited-tab history (most recent last, never contains the current tab).
    var tabHistory by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selectedTabName by rememberSaveable { mutableStateOf(TopLevelTab.DASHBOARD.name) }
    // valueOf is guarded so an older persisted name can never crash a new build.
    val currentTab = runCatching { TopLevelTab.valueOf(selectedTabName) }
        .getOrDefault(TopLevelTab.DASHBOARD)
    var lastBackAt by remember { mutableLongStateOf(0L) }

    // v0.3.16 (the user's scroll-memory request): every scrolling surface
    // keeps its exact position across tab switches, overlay open/close and
    // process death. The states live HERE — above every AnimatedContent /
    // AnimatedVisibility that would otherwise dispose them — and each screen
    // just receives the one it scrolls with.
    val dashboardScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val aboutScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val notifListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    var notifTabIndex by rememberSaveable { mutableIntStateOf(0) }
    // v0.3.17 (the user's scroll-memory fix): the Settings page's states join
    // the shell-owned set. SettingsScreen used to own them internally, but its
    // whole composition is disposed by the tab switch above and the position
    // reset to the top on every return — the exact bug the user reported.
    // Owned here, they survive every tab switch, sub-page jump, overlay and
    // process death, exactly like the dashboard and About states do.
    val settingsRootScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val settingsPermissionScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val settingsEventLogList = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }

    fun openTab(tab: TopLevelTab) {
        if (tab.name == selectedTabName) return
        tabHistory = (tabHistory + selectedTabName).distinct()
        selectedTabName = tab.name
    }

    fun startDetectionService() {
        runCatching {
            ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, CallDetectionService::class.java)
                    .setAction(DetectionContract.ACTION_START),
            )
        }
    }

    // Shell-level back handling — sub-screens register their own BackHandler
    // later in the composition, so they intercept first when composed.
    BackHandler {
        when {
            showAbout -> showAbout = false

            showNotificationCenter -> showNotificationCenter = false

            tabHistory.isNotEmpty() -> {
                selectedTabName = tabHistory.last()
                tabHistory = tabHistory.dropLast(1)
            }

            currentTab != TopLevelTab.DASHBOARD -> selectedTabName = TopLevelTab.DASHBOARD.name

            else -> {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBackAt < EXIT_CONFIRM_WINDOW_MS) {
                    context.findHostActivity()?.finish()
                } else {
                    lastBackAt = now
                    Toast.makeText(context, "Press back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    if (showOnboarding) {
        OnboardingScreen(
            privilegeHealth = container.privilegeMonitor.health,
            permissions = container.permissions,
            versionName = container.appInfo.versionName,
            isShizukuInstalled = container.shizukuProvider::isShizukuInstalled,
            onInstallShizuku = {
                runCatching { context.startActivity(container.shizukuProvider.shizukuInstallIntent()) }
            },
            onOpenShizuku = {
                val launch = container.shizukuProvider.shizukuLaunchIntent()
                if (launch != null) runCatching { context.startActivity(launch) }
            },
            onRequestShizukuPermission = container.shizukuProvider::requestPermission,
            onVerifyBridge = { container.privilegeProvider.runShellCommand("id") },
            onRefreshPermissions = container::refreshPermissions,
            onDiscoverPairingServices = {
                container.embeddedAdbProvider.discoverPairingServices().map {
                    FoundPairingService(name = it.name, host = it.host, port = it.port)
                }
            },
            onPairEmbedded = { code, host, port ->
                container.embeddedAdbProvider.pairWithDevice(code, host, port)
            },
            selectedPrivilegeMode = wizardMode,
            onSelectPrivilegeMode = { modeName ->
                wizardMode = modeName
                // Switch the live monitor too, so the health readouts inside
                // the wizard already describe the route being configured.
                container.setPrivilegeMode(modeName)
            },
            onComplete = { selectedMode, autostart ->
                container.setPrivilegeMode(selectedMode)
                container.settings.onboardingCompleted = true
                container.settings.detectionAutostart = autostart
                container.refreshPermissions()
                showOnboarding = false
                if (autostart) startDetectionService()
            },
            // v0.3.1: the Skip escape hatch exists only on a re-run of the
            // wizard — leave everything as it was configured before.
            onSkip = {
                container.settings.onboardingCompleted = true
                showOnboarding = false
            },
            allowSkip = onboardingIsRerun,
        )
    } else {

    val badgeCount = notificationModel.badgeCount

    // Opening the center clears the unread badge immediately; the items stay
    // visible until they are actually resolved.
    LaunchedEffect(showNotificationCenter) {
        if (showNotificationCenter) container.notificationCenter.markAllSeen()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // v0.2.6: logo + name is a home button — tap to go to the
                    // Dashboard from any tab. A clipped ripple keeps the
                    // touch target honest without changing the bar's look.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { openTab(TopLevelTab.DASHBOARD) },
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_brand_logo),
                            contentDescription = "oneCR logo",
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        )
                        Column {
                            Text(
                                text = "oneCR",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${currentTab.label} · v${container.appInfo.versionName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    // v0.3.4: the About page — an ⓘ beside the bell, its own
                    // standalone page like the notification center.
                    IconButton(onClick = { showAbout = true }) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = "About",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // The bell: unread badge counts needs + errors + unseen activity.
                    IconButton(onClick = { showNotificationCenter = true }) {
                        BadgedBox(
                            badge = {
                                if (badgeCount > 0) {
                                    Badge(containerColor = AmberAccent) {
                                        Text(
                                            text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                                            color = BadgeInk,
                                        )
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Notifications,
                                contentDescription = "Notifications",
                                tint = if (badgeCount > 0) {
                                    AmberAccent
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            // Container pinned to `surface` — the default baseline surfaceContainer
            // is plain grey and clashed with the navy palette (v0.2.2 fix).
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                TopLevelTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = tab == currentTab,
                        onClick = { openTab(tab) },
                        icon = { Icon(imageVector = tab.icon, contentDescription = tab.label) },
                        label = { Text(text = tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        // v0.2.6: tabs slide + fade in the direction of travel when Animations
        // is on; with the switch off they swap instantly.
        val motion = LocalMotionEnabled.current
        AnimatedContent(
            targetState = currentTab,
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
            label = "tabSwitch",
        ) { tab ->
            when (tab) {
                TopLevelTab.DASHBOARD ->
                    DashboardScreen(
                        container = container,
                        onOpenNotifications = { showNotificationCenter = true },
                        scrollState = dashboardScroll,
                        modifier = Modifier.padding(innerPadding),
                    )

                TopLevelTab.LIBRARY ->
                    LibraryScreen(modifier = Modifier.padding(innerPadding))

                TopLevelTab.SETTINGS ->
                    SettingsScreen(
                        privilegeHealth = container.privilegeMonitor.health,
                        recentEvents = container.detection.recentEvents,
                        permissions = container.permissions,
                        onRefreshPermissions = container::refreshPermissions,
                        themeMode = container.themeMode.value,
                        onThemeChange = container::setThemeMode,
                        animationsEnabled = container.animationsEnabled.value,
                        onAnimationsChange = container::setAnimationsEnabled,
                        onGrantShizukuPermission = container.shizukuProvider::requestPermission,
                        onOpenShizuku = {
                            val launch = container.shizukuProvider.shizukuLaunchIntent()
                            if (launch != null) runCatching { context.startActivity(launch) }
                        },
                        onInstallShizuku = {
                            runCatching { context.startActivity(container.shizukuProvider.shizukuInstallIntent()) }
                        },
                        onVerifyBridge = { container.privilegeProvider.runShellCommand("id") },
                        selectedPrivilegeMode = container.privilegeProvider.mode.name,
                        onSelectPrivilegeMode = { modeName -> container.setPrivilegeMode(modeName) },
                        recorderState = container.recorder.state,
                        liveLevel = container.recorder.liveLevel,
                        autoRecordEnabled = container.autoRecordEnabled.value,
                        onAutoRecordChange = container::setAutoRecordEnabled,
                        onRunCaptureProbe = { container.recorder.probeNow() },
                        voipCaptureEnabled = container.voipCaptureEnabled.value,
                        onVoipCaptureChange = container::setVoipCaptureEnabled,
                        voipArmed = voipArmed,
                        onArmVoip = { resultCode, data -> container.recorder.armVoip(resultCode, data) },
                        onDisarmVoip = container.recorder::disarmVoip,
                        onClearEventLog = container.detection::clearLog,
                        onRerunOnboarding = {
                            onboardingIsRerun = true
                            showOnboarding = true
                        },
                        rollbackCatalog = rollbackCatalogUi,
                        rollbackProgress = rollbackProgressUi,
                        rollbackBlocked = rollbackBlockedUi,
                        rollbackMethod = rollbackMethodUi,
                        helperInstalled = helperInstalled,
                        helperHandoffPending = helperHandoffPending,
                        onLoadRollbackVersions = { force ->
                            container.updateCoordinator.loadReleases(force)
                        },
                        onRollbackTo = { version, method, skipBackup ->
                            container.updateCoordinator.beginRollback(
                                version.toUpdateInfo(),
                                method.toCoordinatorMethod(),
                                skipBackup,
                            )
                        },
                        onRetryRollback = container.updateCoordinator::retryRollback,
                        onOpenRollbackInstaller = container.updateCoordinator::launchInstaller,
                        onUninstallForRollback = container.updateCoordinator::uninstallForRollback,
                        onOpenRollbackDownloads = container.updateCoordinator::openDownloads,
                        onInstallHelper = container.updateCoordinator::installHelper,
                        onContinueInHelper = container.updateCoordinator::continueInHelper,
                        onRestoreBackupFile = {
                            restoreBackupPicker.launch(arrayOf("application/zip"))
                        },
                        // v0.3.21: the in-place way leads the chooser while
                        // the bridge can run `pm install -r -d`.
                        inPlaceDowngradeAvailable = inPlaceDowngradeAvailable,
                        rollbackBackup = backupUi,
                        onUninstallApp = container.updateCoordinator::uninstallCurrentVersion,
                        // v0.3.15: the Danger zone's factory reset — wipes all
                        // data and restarts the app fresh (after the dialogs
                        // and the device-credential gate).
                        onResetApp = container::resetAppData,
                        // v0.3.17: the Version section's Auto Remind toggle —
                        // the same suppression pref the update page's
                        // "Do not remind me again" writes, flipped from here
                        // and OBSERVED (the flow makes the switch move when
                        // the checkbox on the update page changed it too).
                        autoRemindEnabled = !remindersSuppressedNow,
                        onAutoRemindChange = { remind ->
                            container.updateCoordinator.setRemindersSuppressed(!remind)
                        },
                        currentVersion = container.appInfo.versionName,
                        // v0.3.18: the Version section's update row goes dull
                        // and unclickable while no newer release is known.
                        updateAvailableVersion = updateInfo?.versionName,
                        // v0.3.18: the Android 8–9 storage grant the rollback
                        // backup needs — the sheet surfaces it until it lands.
                        needsStorageGrant = needsLegacyStorageGrant,
                        onRequestStorageGrant = {
                            storageGrantLauncher.launch(
                                arrayOf(
                                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                                ),
                            )
                        },
                        storageGrantDenied = storageGrantDenied,
                        onOpenAppSettings = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            }
                        },
                        modifier = Modifier.padding(innerPadding),
                        // v0.3.17: the shell-owned scroll states (item 7).
                        rootScrollState = settingsRootScroll,
                        permissionScrollState = settingsPermissionScroll,
                        eventLogListState = settingsEventLogList,
                    )
            }
        }
    }

    // The notification center slides in from the right edge and slides back
    // out on close (v0.2.6, honors the Animations switch).
    val motionNow = LocalMotionEnabled.current
    AnimatedVisibility(
        visible = showNotificationCenter,
        enter = if (motionNow) {
            slideInHorizontally(tween(MOTION_ENTER_MS)) { it } + fadeIn(tween(MOTION_ENTER_MS))
        } else {
            EnterTransition.None
        },
        exit = if (motionNow) {
            slideOutHorizontally(tween(MOTION_EXIT_MS)) { it } + fadeOut(tween(MOTION_EXIT_MS))
        } else {
            ExitTransition.None
        },
    ) {
        NotificationCenterScreen(
            model = notificationModel,
            listState = notifListState,
            selectedTab = NotifTab.entries[notifTabIndex.coerceIn(0, NotifTab.entries.size - 1)],
            onSelectTab = { notifTabIndex = it.ordinal },
            onRefreshPermissions = container::refreshPermissions,
            onStartDetection = { startDetectionService() },
            onBridgeAction = {
                when (container.privilegeMonitor.health.value.action) {
                    PrivilegeAction.INSTALL_SHIZUKU ->
                        runCatching { context.startActivity(container.shizukuProvider.shizukuInstallIntent()) }

                    PrivilegeAction.START_SHIZUKU -> {
                        val launch = container.shizukuProvider.shizukuLaunchIntent()
                        if (launch != null) runCatching { context.startActivity(launch) }
                    }

                    PrivilegeAction.GRANT_PERMISSION -> container.shizukuProvider.requestPermission()

                    PrivilegeAction.REPAIR -> {
                        showNotificationCenter = false
                        // Repairing is a wizard re-run: Skip stays available.
                        onboardingIsRerun = true
                        showOnboarding = true
                    }

                    PrivilegeAction.NONE -> Unit
                }
            },
            onBack = { showNotificationCenter = false },
            modifier = Modifier.fillMaxSize(),
        )
    }

    // The About page (v0.3.4) slides in from the right like the notification
    // center — a standalone page behind the ⓘ next to the bell.
    val motionAbout = LocalMotionEnabled.current
    AnimatedVisibility(
        visible = showAbout,
        enter = if (motionAbout) {
            slideInHorizontally(tween(MOTION_ENTER_MS)) { it } + fadeIn(tween(MOTION_ENTER_MS))
        } else {
            EnterTransition.None
        },
        exit = if (motionAbout) {
            slideOutHorizontally(tween(MOTION_EXIT_MS)) { it } + fadeOut(tween(MOTION_EXIT_MS))
        } else {
            ExitTransition.None
        },
    ) {
        AboutScreen(
            appInfo = container.appInfo,
            logoRes = R.drawable.ic_brand_logo,
            onRerunOnboarding = {
                showAbout = false
                onboardingIsRerun = true
                showOnboarding = true
            },
            onBack = { showAbout = false },
            updateAvailableVersion = updateInfo?.versionName,
            updateCheck = when (val mc = updateManualCheck) {
                ManualCheck.Checking -> UpdateCheckUi(checking = true)
                ManualCheck.UpToDate -> UpdateCheckUi(upToDate = true)
                // v0.3.8: the checker now says WHY it failed — a reachable
                // GitHub with no published release is advice, not an error.
                is ManualCheck.Failed -> UpdateCheckUi(
                    failed = mc.reason != UpdateCheck.REASON_NO_RELEASE,
                    noRelease = mc.reason == UpdateCheck.REASON_NO_RELEASE,
                )
                ManualCheck.Idle -> UpdateCheckUi()
            },
            onCheckForUpdates = { container.updateCoordinator.checkNow() },
            onOpenUpdatePage = { container.updateCoordinator.showPageIfAvailable() },
            scrollState = aboutScroll,
            modifier = Modifier.fillMaxSize(),
        )
    }
    } // not-onboarding branch

    // The update page (v0.3.3) renders above EVERYTHING — onboarding, tabs,
    // the notification center, About. It is composed LAST on purpose:
    // Compose draws later siblings on top, and an update outranks whatever
    // screen is showing — including the wizard.
    //
    // v0.3.14: the page also renders in FORCED mode, opened from the
    // discontinued choices (no checkbox, no Later, an Other versions
    // button); a probe running under Later greys the actions and spins the
    // button while GitHub answers; and the "Do not remind me again"
    // checkbox starts at the persisted choice.
    val updatePageVisible by container.updateCoordinator.pageVisible.collectAsState()
    val motionUpdate = LocalMotionEnabled.current
    // v0.3.17: the update-available page renders ONLY for a genuinely newer
    // release (the coordinator guards every write too — this is the render
    // side of the same rule). The discontinued flow keeps its forced page:
    // there the target is chosen by the user from the whole catalog.
    val updateInfoNewerOnly = updateInfo?.takeIf {
        GithubReleases.isNewer(container.appInfo.versionName, it.versionName)
    }
    updateInfoNewerOnly?.let { info ->
        AnimatedVisibility(
            visible = updatePageVisible || discontinuedUpdateVisible,
            enter = if (motionUpdate) {
                slideInHorizontally(tween(MOTION_ENTER_MS)) { it } + fadeIn(tween(MOTION_ENTER_MS))
            } else {
                EnterTransition.None
            },
            exit = if (motionUpdate) {
                slideOutHorizontally(tween(MOTION_EXIT_MS)) { it } + fadeOut(tween(MOTION_EXIT_MS))
            } else {
                ExitTransition.None
            },
        ) {
            UpdateScreen(
                info = info,
                currentVersion = container.appInfo.versionName,
                downloadState = updateDownloadState,
                canInstallApks = canInstallApks,
                logoRes = R.drawable.ic_brand_logo,
                onUpdate = { container.updateCoordinator.onUpdatePressed() },
                onLater = { dontRemindAgain ->
                    container.updateCoordinator.onLaterPressed(dontRemindAgain)
                },
                onRetry = { container.updateCoordinator.retryDownload() },
                onOpenReleasePage = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(info.releaseUrl),
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxSize(),
                laterCheckInFlight = laterProbe,
                discontinuedMode = discontinuedUpdateVisible,
                onBackToChoices = { container.updateCoordinator.backToDiscontinuedChoices() },
                onOpenOtherVersions = { showVersionsSheet = true },
                remindersAlreadySuppressed = container.updateCoordinator.remindersSuppressed,
            )
        }
    }

    // v0.3.14: the forced discontinued page — the installed version is gone
    // from GitHub, so Later is not on offer: delete oneCR (three warning
    // gates, then Android's own uninstall dialog) or update to any
    // still-published release. Rendered above the shell but below the update
    // page it can raise, which covers it while the forced update is showing.
    if (discontinued && !discontinuedUpdateVisible) {
        DiscontinuedScreen(
            currentVersion = container.appInfo.versionName,
            onUninstall = { container.updateCoordinator.uninstallCurrentVersion() },
            onUpdate = { container.updateCoordinator.showDiscontinuedUpdate() },
            onRecheck = { container.updateCoordinator.recheckDiscontinued() },
            recheckInFlight = laterProbe,
            modifier = Modifier.fillMaxSize(),
        )
    }

    // v0.3.14: the update page's "Other versions" — the same rollback sheet
    // the Settings page raises, lifted to the shell so it opens from the
    // discontinued flow (and from the plain update page) anywhere in the app.
    // A ModalBottomSheet draws in its own window, so it sits above both.
    if (showVersionsSheet) {
        RollbackSheet(
            catalog = rollbackCatalogUi,
            progress = rollbackProgressUi,
            blocked = rollbackBlockedUi,
            currentVersion = container.appInfo.versionName,
            method = rollbackMethodUi,
            onLoadVersions = { force -> container.updateCoordinator.loadReleases(force) },
            onRollbackTo = { version, method, skipBackup ->
                container.updateCoordinator.beginRollback(
                    version.toUpdateInfo(),
                    method.toCoordinatorMethod(),
                    skipBackup,
                )
            },
            onRetryDownload = container.updateCoordinator::retryRollback,
            onOpenInstaller = container.updateCoordinator::launchInstaller,
            onUninstall = container.updateCoordinator::uninstallForRollback,
            onOpenDownloads = container.updateCoordinator::openDownloads,
            onInstallHelper = container.updateCoordinator::installHelper,
            onContinueInHelper = container.updateCoordinator::continueInHelper,
            onDismiss = { showVersionsSheet = false },
            backup = backupUi,
            // v0.3.20: the manual restore door rides on this sheet too.
            onRestoreBackupFile = {
                restoreBackupPicker.launch(arrayOf("application/zip"))
            },
            // v0.3.21: the in-place way leads the chooser while the bridge
            // can run `pm install -r -d`.
            inPlaceAvailable = inPlaceDowngradeAvailable,
            // v0.3.23: the guided way's helper state.
            helperInstalled = helperInstalled,
            helperHandoffPending = helperHandoffPending,
            // v0.3.18: the Android 8–9 storage grant — the same lift the
            // Settings sheet gets, for rollbacks started from the update
            // page's "Other versions".
            needsStorageGrant = needsLegacyStorageGrant,
            onRequestStorageGrant = {
                storageGrantLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    ),
                )
            },
            storageGrantDenied = storageGrantDenied,
            onOpenAppSettings = {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                }
            },
        )
    }
}

// -------------------------------------------------------------------------
// v0.3.11 — rollback mapping helpers. The feature module's UI models carry
// enough state to reconstruct exactly what the download pipeline needs.
// v0.3.12: releaseNotes ride along both ways — the sheet's More button
// renders them, and a confirmed rollback keeps its notes intact.
// -------------------------------------------------------------------------

private fun UpdateInfo.toRollbackUi(currentVersion: String) = RollbackVersionUi(
    version = versionName,
    publishedAt = publishedAt,
    releaseUrl = releaseUrl,
    apkUrl = apkUrl,
    releaseNotes = releaseNotes,
    isCurrent = versionName == currentVersion,
    isNewer = GithubReleases.isNewer(currentVersion, versionName),
)

private fun RollbackVersionUi.toUpdateInfo() = UpdateInfo(
    versionName = version,
    releaseNotes = releaseNotes,
    apkUrl = apkUrl,
    releaseUrl = releaseUrl,
    publishedAt = publishedAt,
)

// v0.3.13 — the rollback way's mapping between :app's coordinator
// enum and the feature module's UI enum (no reverse dependency).
// v0.3.21: IN_PLACE joins (the in-place shell downgrade).
// v0.3.23: HELPER (Helper 2.0, the visible guide) and MANUAL return.

private fun RollbackMethod?.toUiMethod(): RollbackMethodUi? = when (this) {
    RollbackMethod.IN_PLACE -> RollbackMethodUi.IN_PLACE
    RollbackMethod.HELPER -> RollbackMethodUi.HELPER
    RollbackMethod.MANUAL -> RollbackMethodUi.MANUAL
    null -> null
}

private fun RollbackMethodUi?.toCoordinatorMethod(): RollbackMethod? = when (this) {
    RollbackMethodUi.IN_PLACE -> RollbackMethod.IN_PLACE
    RollbackMethodUi.HELPER -> RollbackMethod.HELPER
    RollbackMethodUi.MANUAL -> RollbackMethod.MANUAL
    null -> null
}
