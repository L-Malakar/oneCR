package com.lmalakar.onecr

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.lmalakar.onecr.core.designsystem.motion.LocalMotionEnabled
import com.lmalakar.onecr.core.designsystem.theme.OneCRTheme
import com.lmalakar.onecr.core.model.ThemeMode
import com.lmalakar.onecr.service.detection.CallDetectionService
import com.lmalakar.onecr.service.detection.DetectionContract
import com.lmalakar.onecr.ui.OneCRApp
import com.lmalakar.onecr.ui.restore.PushedBackup
import com.lmalakar.onecr.ui.restore.RollbackRestoreScreen
import com.lmalakar.onecr.update.RollbackDataBackup
import com.lmalakar.onecr.update.UpdateCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v0.2.4: the host activity is now an AppCompatActivity carrying a DayNight
 * theme, and the platform night mode is synced to the in-app theme setting.
 *
 * v0.3.3: singleTask + the show-update-page intent extra, so a tap on the
 * update notification (or its Update action) brings this activity forward
 * on the update page instead of stacking a second copy. The update check
 * runs on every app open.
 *
 * v0.3.23: the restore is visible on every route and one tap deep. The
 * helper's PUSH (the same launch extras v0.3.17–v0.3.21 spoke —
 * [RollbackDataBackup.RESTORE_EXTRA_URI]) no longer restores silently: it
 * raises the "Your data arrived" screen with one Load-my-data button. The
 * first-launch probe (a readable backup in Downloads loads directly; an
 * unreadable one names itself and routes through the file picker) raises
 * the same screen. Nothing restores behind the user's back, nothing that
 * fails can fail silently, and the Settings → Roll back → "Restore a data
 * backup" door stays open forever (docs/ROLLBACK-PLAN.md §6).
 */
class MainActivity : AppCompatActivity() {

    private var handledIntentHash: Int = 0

    /**
     * v0.3.23: the restore screen's three triggers, freshest first —
     * `pushed` (the helper's hand-off), `pending` (a READABLE archive in
     * Downloads), `candidateName` (a backup that EXISTS but this install
     * cannot read yet — the usual Android 10+ reinstall). Any of them gates
     * the shell behind the restore screen.
     */
    private val pushedBackup = mutableStateOf<PushedBackup?>(null)
    private val wizardPending = mutableStateOf<RollbackDataBackup.PendingRestore?>(null)
    private val wizardCandidateName = mutableStateOf<String?>(null)

    /** A "start fresh" dismissal must survive re-probes until the next launch. */
    private var restoreDismissed = false

    /** Bumped on every resume so the restore screen re-reads permission state. */
    private val resumeTick = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as OneCRApplication).container

        // Auto-start detection after onboarding when the user opted in.
        if (container.settings.onboardingCompleted && container.settings.detectionAutostart) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, CallDetectionService::class.java)
                        .setAction(DetectionContract.ACTION_START),
                )
            }
        }

        // v0.3.3: check GitHub for a newer release on every app open.
        container.updateCoordinator.checkOnLaunch()
        // Skip on recreation (rotation, dark-mode toggle): the notification
        // that started a dead activity becomes the launch intent, and a fresh
        // instance's handledIntentHash is 0 — so a CANCELLED update page would
        // re-open itself on every recreation (v0.3.9).
        handleUpdateIntent(intent, isRestore = savedInstanceState != null)
        // v0.3.23: the helper's push — same dedupe rules as the update extra.
        handleRestorePush(intent, isRestore = savedInstanceState != null)

        setContent {
            // v0.2.1 theme setting: SYSTEM follows the OS, LIGHT/DARK are pinned.
            val themeMode by container.themeMode
            // v0.2.6 motion setting: provided once here so every transition,
            // crossfade and pulse in the app honors the Animations switch.
            val animationsEnabled by container.animationsEnabled
            OneCRTheme(
                darkTheme = when (themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                },
            ) {
                CompositionLocalProvider(LocalMotionEnabled provides animationsEnabled) {
                    // v0.3.23: the restore screen gates the shell while a
                    // backup waits — pushed, found or pickable.
                    val pushedNow = pushedBackup.value
                    val pendingNow = wizardPending.value
                    if (pushedNow != null || pendingNow != null ||
                        wizardCandidateName.value != null
                    ) {
                        RollbackRestoreScreen(
                            pushed = pushedNow,
                            pending = pendingNow,
                            candidateFileName = wizardCandidateName.value,
                            resumeTick = resumeTick.value,
                            onDismiss = { restoreDismissed = true },
                        )
                    } else {
                        OneCRApp(container = container)
                    }
                }
            }
        }

        // The probe for the rollback's waiting data backup — the screen
        // shows when one exists and was never restored or dismissed.
        probeForPendingRestore()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTask: the notification tap lands here while we are alive.
        handleUpdateIntent(intent)
        // And so does a re-delivered helper push (a replayed step 3).
        handleRestorePush(intent)
    }

    private fun handleUpdateIntent(intent: Intent?, isRestore: Boolean = false) {
        if (isRestore) return
        if (intent?.getBooleanExtra(UpdateCoordinator.EXTRA_SHOW_UPDATE_PAGE, false) == true) {
            val hash = intent.hashCode()
            if (hash != handledIntentHash) {
                handledIntentHash = hash
                (application as OneCRApplication).container.updateCoordinator.openFromNotification()
            }
        }
    }

    /**
     * v0.3.23: the helper's push, made visible. The v0.3.17–v0.3.21 app
     * restored this silently; the v0.3.22 app could not receive it at all
     * (the handler was retired with the helper). Now the extras raise the
     * "Your data arrived" screen and the user loads with one tap — the
     * wire format is the old one, so a helper of any vintage (v1.x
     * included) hands data to this version, and Helper 2.0 hands data to
     * any of those versions too. Deduped by intent hash like the update
     * extra: a recreated activity must not re-raise a push the marker or
     * the dismissal already handled.
     */
    private fun handleRestorePush(intent: Intent?, isRestore: Boolean = false) {
        val pushedUri = intent?.getStringExtra(RollbackDataBackup.RESTORE_EXTRA_URI) ?: return
        if (isRestore) return
        val hash = intent.hashCode()
        if (hash == handledIntentHash) return
        handledIntentHash = hash
        restoreDismissed = false
        pushedBackup.value = PushedBackup(
            uri = android.net.Uri.parse(pushedUri),
            version = intent.getStringExtra(RollbackDataBackup.RESTORE_EXTRA_VERSION).orEmpty(),
        )
    }

    /**
     * The restore probe — two questions on the IO dispatcher, both cheap
     * and idempotent:
     *
     *  1. is there a backup archive the CURRENT install can READ and has not
     *     restored yet? ([RollbackDataBackup.pendingRestore] — loads with no
     *     file picker);
     *  2. if not, does one EXIST at all? ([RollbackDataBackup
     *     .backupCandidate] — a fresh install on Android 10+ usually cannot
     *     read the pre-uninstall archive; the screen names it and the user
     *     grants access or picks the file, which needs no permission on any
     *     Android version).
     *
     * The restore itself runs ONLY from the screen's button — never
     * silently. The marker file guards every path, so a restore that
     * already happened is never offered twice.
     */
    private fun probeForPendingRestore() {
        if (restoreDismissed || pushedBackup.value != null) return
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) {
                RollbackDataBackup.pendingRestore(this@MainActivity)
            }
            if (pending != null) {
                wizardPending.value = pending
                wizardCandidateName.value = null
                return@launch
            }
            val candidate = withContext(Dispatchers.IO) {
                RollbackDataBackup.backupCandidate(this@MainActivity)
            }
            wizardCandidateName.value = candidate
        }
    }

    override fun onResume() {
        super.onResume()
        val container = (application as OneCRApplication).container
        // Returning from Shizuku / system permission screens: re-read the OS state
        // and refresh the bridge health + notification center right away.
        container.refreshPermissions()
        container.notificationCenter.refresh()
        container.resumeTick.intValue++
        container.privilegeMonitor.refreshAsync()
        // v0.3.3: back from the "Install unknown apps" grant screen with the
        // grant in hand → the requested download continues on its own.
        container.updateCoordinator.onAppResumed()
        // v0.3.23: the guided way's helper state re-reads on every resume —
        // installed, not yet, or just now.
        container.updateCoordinator.refreshHelperState()
        container.updateCoordinator.refreshInPlaceDowngrade()
        // The restore screen re-evaluates its permission route on every
        // resume too (returning from the app-settings page with the grant).
        resumeTick.value++
        probeForPendingRestore()
    }
}
