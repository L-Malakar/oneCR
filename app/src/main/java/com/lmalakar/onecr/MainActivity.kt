package com.lmalakar.onecr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.lmalakar.onecr.core.designsystem.motion.LocalMotionEnabled
import com.lmalakar.onecr.core.designsystem.theme.OneCRTheme
import com.lmalakar.onecr.core.model.ThemeMode
import com.lmalakar.onecr.service.detection.CallDetectionService
import com.lmalakar.onecr.service.detection.DetectionContract
import com.lmalakar.onecr.ui.OneCRApp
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
 * v0.3.17: the rollback's automatic data restore lands here. The rollback
 * helper hands the archived data back through the launcher intent's extras
 * (a granted content URI) the moment the reinstalled app first opens, and a
 * startup sweep catches the cases where no push ever arrived. Both paths run
 * the same idempotent restore: unpack the backup into the private
 * directories, mark it restored, restart into the recovered data. This is
 * the promise of v0.3.17 — a rollback never costs the user their recordings.
 */
class MainActivity : AppCompatActivity() {

    private var handledIntentHash: Int = 0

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
        // re-open itself on every recreation (v0.3.9). A restore must not
        // replay the page; onNewIntent delivers taps while alive.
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
                    OneCRApp(container = container)
                }
            }
        }

        // v0.3.17: the automatic data restore — the helper's push first, then
        // the startup sweep for the pushes that never arrived. Both are
        // idempotent (the restore marker) and cheap to probe, so running them
        // on every open is harmless.
        runPendingRestore(intent, isReplay = savedInstanceState != null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTask: the notification tap lands here while we are alive.
        handleUpdateIntent(intent)
        // v0.3.17: a replayed courier push can also arrive while the app is
        // already open (the helper's receiver fires on every later update).
        runPendingRestore(intent, isReplay = false)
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
     * v0.3.17: the automatic rollback-data restore. Two triggers, one
     * idempotent pipeline:
     *
     *  1. the HELPER'S PUSH — the reinstalled app is launched with the data
     *     backup's content URI in the extras (the helper couriers the archive
     *     back the moment the older version is running);
     *  2. the STARTUP SWEEP — [RollbackDataBackup.pendingRestore] finds a
     *     backup the fresh install can still read (the Downloads file on the
     *     legacy-storage versions).
     *
     * The restore unpacks the archive into the private directories, marks it
     * restored (replayed pushes and rescans never restore twice), deletes the
     * Downloads copy best-effort and restarts the process — a fresh process
     * is what actually reads the restored SharedPreferences.
     */
    private fun runPendingRestore(
        intent: Intent?,
        isReplay: Boolean,
    ) {
        lifecycleScope.launch {
            // Trigger 1: the helper's courier push. Deduped by intent hash
            // like the update-page extra — a recreated activity must not
            // re-run a restore whose marker was not yet written.
            val pushedUri = intent?.getStringExtra(RollbackDataBackup.RESTORE_EXTRA_URI)
            if (pushedUri != null && !isReplay) {
                val hash = intent.hashCode()
                if (hash != handledRestoreHash) {
                    handledRestoreHash = hash
                    val pushedVersion =
                        intent.getStringExtra(RollbackDataBackup.RESTORE_EXTRA_VERSION).orEmpty()
                    restoreAndRestart(
                        context = this@MainActivity,
                        sourceName = RollbackDataBackup.COURIER_ARCHIVE_NAME +
                            (if (pushedVersion.isNotEmpty()) " (v$pushedVersion)" else ""),
                        restore = {
                            RollbackDataBackup.restoreBackup(this@MainActivity, Uri.parse(pushedUri))
                        },
                    )
                    return@launch
                }
            }
            // Trigger 2: the startup sweep (never blocks the UI; a probe is
            // a MediaStore query or a directory scan).
            val pending = withContext(Dispatchers.IO) {
                RollbackDataBackup.pendingRestore(this@MainActivity)
            }
            if (pending != null) {
                restoreAndRestart(
                    context = this@MainActivity,
                    sourceName = pending.fileName,
                    restore = { RollbackDataBackup.restorePending(this@MainActivity, pending) },
                )
            }
        }
    }

    private var handledRestoreHash: Int = 0

    private suspend fun restoreAndRestart(
        context: android.content.Context,
        sourceName: String,
        restore: suspend () -> Result<Int>,
    ) {
        Toast.makeText(
            context,
            "Restoring your oneCR data from $sourceName…",
            Toast.LENGTH_LONG,
        ).show()
        val result = restore()
        result.fold(
            onSuccess = { count ->
                Toast.makeText(
                    context,
                    "Restored $count file(s) — restarting oneCR…",
                    Toast.LENGTH_LONG,
                ).show()
                RollbackDataBackup.restartProcess(context)
            },
            onFailure = {
                Toast.makeText(
                    context,
                    "Couldn't restore the backup automatically: ${it.message}. " +
                        "The archive stays in your Downloads folder.",
                    Toast.LENGTH_LONG,
                ).show()
            },
        )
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
        // v0.3.21: the rollback sheet's way-chooser gates on fresh state —
        // the helper's presence and the in-place bridge gate re-read on
        // every resume (the bridge may have come up or died since).
        container.updateCoordinator.refreshHelperInstalled()
        container.updateCoordinator.refreshInPlaceDowngrade()
    }
}
