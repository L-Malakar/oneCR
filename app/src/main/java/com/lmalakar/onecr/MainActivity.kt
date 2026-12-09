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
import com.lmalakar.onecr.ui.restore.RollbackRestoreWizard
import com.lmalakar.onecr.update.RollbackDataBackup
import com.lmalakar.onecr.update.UpdateCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v0.2.4: the host activity is now an AppCompatActivity carrying a DayNight
 * theme, and the platform night mode is synced to the in-app theme setting.
 * Before this release the Compose palette followed the theme switch, but the
 * window behind it (the setup wizard draws no background of its own), the
 * system bars and platform dialogs kept the OS day/night configuration —
 * which is why pinning Dark still showed light surfaces on some screens.
 *
 * v0.3.3: singleTask + the show-update-page intent extra, so a tap on the
 * update notification (or its Update action) brings this activity forward
 * on the update page instead of stacking a second copy. The update check
 * runs on every app open; if the user just came back from the "Install
 * unknown apps" screen with the grant, the APK download they asked for
 * continues automatically (see UpdateCoordinator.onAppResumed).
 *
 * v0.3.17: the rollback's automatic data restore landed here — the helper's
 * push first, then a startup sweep, both silent.
 *
 * v0.3.22: the helper is retired and the silent restore is replaced by the
 * RESTORE WIZARD — the visible end of the step-by-step rollback. The three
 * sheet buttons end with "install the rollback version and load the data",
 * and this is where that finishes: a freshly installed app that finds a
 * waiting `oneCR-data-backup-*.zip` in Downloads no longer tries to restore
 * behind the user's back (the sweep failed silently on every device where
 * the fresh install lacked the Downloads read grant — the exact "the data
 * can not load" report). Instead the wizard takes over the screen with the
 * two remaining step buttons: 2. check the permissions, 3. install the
 * selected rollback version and load the data from the .zip. Each runs only
 * when the user taps it, exactly like step 1 did in the sheet.
 */
class MainActivity : AppCompatActivity() {

    private var handledIntentHash: Int = 0

    /**
     * v0.3.22: the restore wizard's state. `pending != null` means a READABLE
     * archive was found (step 3 can load it directly); `candidateName != null`
     * means a backup EXISTS but this install cannot read it yet (a fresh
     * install on Android 10+ without the Downloads grant) — the wizard still
     * opens, names the file, and step 3 falls back to the SAF file picker,
     * which needs no permission on any Android version. The name is what the
     * "start fresh" dismissal marks, so a skipped archive never nags again.
     */
    private val wizardPending = mutableStateOf<RollbackDataBackup.PendingRestore?>(null)
    private val wizardCandidateName = mutableStateOf<String?>(null)

    /** A "start fresh" dismissal must survive re-probes until the next launch. */
    private var restoreDismissed = false

    /** Bumped on every resume so the wizard re-reads permission state. */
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

        setContent {
            // v0.2.1 theme setting: SYSTEM follows the OS, LIGHT/DARK are pinned.
            // Reading container.themeMode here recomposes the whole tree on change.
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
                    // v0.3.22: the restore wizard gates the shell — while a
                    // rollback backup waits, the two step buttons come first.
                    val pendingNow = wizardPending.value
                    if (pendingNow != null || wizardCandidateName.value != null) {
                        RollbackRestoreWizard(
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

        // v0.3.22: probe for the rollback's waiting data backup — the wizard
        // shows when one exists and was never restored or dismissed.
        probeForPendingRestore()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTask: the notification tap lands here while we are alive.
        handleUpdateIntent(intent)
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
     * v0.3.22: the wizard probe — replaces the v0.3.17 auto-restore. Two
     * questions on the IO dispatcher, both cheap and idempotent:
     *
     *  1. is there a backup archive the CURRENT install can READ and has not
     *     restored yet? ([RollbackDataBackup.pendingRestore] — the wizard's
     *     step 3 loads it with no file picker);
     *  2. if not, does one EXIST at all? ([RollbackDataBackup
     *     .backupCandidate] — a fresh install on Android 10+ usually cannot
     *     read the pre-uninstall archive; the wizard's step 3 then falls back
     *     to the SAF picker, and its NAME is what a "start fresh" dismissal
     *     marks so it never nags again).
     *
     * The restore itself runs ONLY from the wizard's step-3 button — never
     * silently. The marker file still guards every path, so a restore that
     * already happened is never offered twice.
     */
    private fun probeForPendingRestore() {
        if (restoreDismissed) return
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
        // v0.3.22: the helper is retired — its check became the retired-helper
        // cleanup card, and the in-place bridge gate re-reads on every resume.
        container.updateCoordinator.refreshRetiredHelperInstalled()
        container.updateCoordinator.refreshInPlaceDowngrade()
        // The wizard re-evaluates its permission step on every resume too
        // (returning from the app-settings page with the grant in hand).
        resumeTick.value++
        probeForPendingRestore()
    }
}
