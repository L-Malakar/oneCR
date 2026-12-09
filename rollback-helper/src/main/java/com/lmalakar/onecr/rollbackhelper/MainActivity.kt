package com.lmalakar.onecr.rollbackhelper

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * oneCR Rollback Helper (v0.3.13) — the whole second app, one activity.
 * v0.3.15 turned it into the SILENT worker: no launcher icon anywhere (the
 * manifest carries no MAIN/LAUNCHER intent-filter), it starts itself the
 * moment oneCR hands it the rollback APK, runs the whole dance without a
 * single tap of its own beyond Android's own confirmation dialogs, and
 * initiates its own uninstall when the rollback has landed.
 *
 * v0.3.21 (helper v1.5) — two changes to the dance:
 *
 *  - the install step runs through the PackageInstaller SESSION API (the
 *    APK bytes go straight into the system's staging area): no content-URI
 *    grant race, no resolver lottery — the "App not found" failure the user
 *    reported cannot happen there anymore (ACTION_INSTALL_PACKAGE stays as
 *    the fallback);
 *  - when the target version predates v0.3.17 it has no restore code, so
 *    the helper no longer pretends to push the backup into it: the courier
 *    copy STAYS (here + the Downloads mirror) and the status line explains
 *    that updating to v0.3.20+ restores it automatically. The self-delete
 *    offer waits for the user instead of firing on its own.
 *
 * The dance this performs (the ONLY way Android allows a downgrade):
 *
 *  1. oneCR downloads the old version's APK into the public Downloads
 *     folder, archives the app's data into a backup zip (v0.3.17 — every
 *     rollback carries one) and launches this helper, handing BOTH files
 *     over through content URIs whose read grants are valid right now —
 *     while oneCR still exists. The FIRST thing this app does is copy the
 *     APK and the data backup into its own private storage, where oneCR's
 *     uninstall cannot reach them. The helper is the DATA COURIER: the
 *     freshly installed older version cannot see the orphaned Downloads
 *     archive (scoped storage), but it CAN receive the helper's copy back.
 *  2. The "Install unknown apps" grant is requested by itself — BEFORE the
 *     uninstall, so after the uninstall the installer opens immediately
 *     with zero permission detours.
 *  3. The helper opens Android's uninstall dialog FOR oneCR by itself —
 *     the system dialog is the confirmation; the user confirms there.
 *  4. The moment the uninstall completes, this helper — still running —
 *     opens the system installer for the saved APK after a short settling
 *     delay (v0.3.17: the instant open raced the package manager's
 *     cleanup on several ROMs and surfaced as "App not found"; the delay,
 *     the precise ACTION_INSTALL_PACKAGE intent and a retry fixed it).
 *     The user confirms one last time and the older version is on the
 *     device. If the helper's process died in between, the DanceReceiver
 *     restarts the dance at the installer step on its own.
 *  5. When the helper sees oneCR installed again, it hands the saved DATA
 *     BACKUP back to oneCR (v0.3.17) — a launch intent whose extras carry
 *     the archive's content URI, which the new oneCR restores on its own —
 *     and, after a grace period long enough for the restore to finish,
 *     opens Android's uninstall dialog for ITSELF. Cleanup without the
 *     user ever having to find an app that has no icon.
 *
 * The whole dance state persists in a tiny prefs file, so a killed process
 * resumes exactly where it stopped on the next launch.
 * If any step is cancelled, the buttons simply come back; nothing is lost
 * until the uninstall is actually confirmed. The helper never touches the
 * network and stores nothing beyond the one APK it is about to install and
 * the one data backup it is about to return.
 */
class MainActivity : Activity() {

    private val mainPackage = "com.lmalakar.onecr"

    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusView: TextView
    private lateinit var stepsView: TextView
    private lateinit var grantButton: Button
    private lateinit var uninstallButton: Button
    private lateinit var installButton: Button
    private lateinit var pickButton: Button
    private lateinit var deleteHelperButton: Button

    private var targetVersion: String? = null
    private var sourceUri: Uri? = null
    private var dataUri: Uri? = null
    private var apkFile: File? = null
    private var uninstallConfirmed = false

    /** True once the grant screen has been auto-opened for the current wait. */
    private var grantAutoRequested = false

    /** True once the self-cleanup uninstall dialog has been fired. */
    private var selfDeleteRequested = false

    /** Guards against double-firing the automatic uninstall on rapid resumes. */
    private var autoUninstallFired = false

    /** Guards against re-opening the installer on every resume after a cancel. */
    private var installAutoFired = false

    /** True once the data backup has been handed back to the reinstalled oneCR. */
    private var restorePushed = false

    /**
     * v0.3.17: courier-only hand-off — the MANUAL rollback way also stashes
     * its data backup here (no dance): the helper copies the zip, persists
     * the flag and finishes itself. When the user's manual uninstall/reinstall
     * completes, the DanceReceiver's push delivers the archive automatically.
     */
    private var courierOnly = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        // v0.3.21 (helper v1.5): the session receiver pushes install-status
        // text into THIS activity's status line while it is alive.
        InstallStatusReceiver.statusListener = { text -> status = text }

        // v0.3.16: the dance survives process death — a fresh process reads
        // the persisted stage before trusting the launch extras.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        targetVersion = intent.getStringExtra(EXTRA_VERSION)
            ?: prefs.getString(KEY_VERSION, null)
        sourceUri = intent.getStringExtra(EXTRA_APK_URI)?.let { Uri.parse(it) }
        dataUri = intent.getStringExtra(EXTRA_DATA_URI)?.let { Uri.parse(it) }
        val savedStage = prefs.getString(KEY_STAGE, null)

        // A previous attempt may have left a finished copy behind.
        val leftover = File(filesDir, APK_NAME)
        if (leftover.exists() && leftover.length() > 0L) {
            apkFile = leftover
            // The APK survived; the dance is resumable without a hand-off.
            prefs.edit()
                .putBoolean(KEY_APK_SAVED, true)
                .putString(KEY_VERSION, targetVersion)
                .apply()
            if (savedStage == STAGE_INSTALLING) uninstallConfirmed = true
        }

        when {
            // The receiver's restart path: oneCR is gone, go install.
            intent.getBooleanExtra(EXTRA_CONTINUE_INSTALL, false) -> {
                uninstallConfirmed = true
                installAutoFired = false
            }
            // The receiver's cleanup path: hand the data back, then offer
            // the self-uninstall now.
            intent.getBooleanExtra(EXTRA_SELF_DELETE, false) -> selfDeleteOnce()
        }
        // v0.3.17: the manual way's silent courier hand-off — copy the zip
        // and vanish; no dance runs.
        courierOnly = intent.getBooleanExtra(EXTRA_COURIER_ONLY, false)
        startCopy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // v0.3.17: singleTask — the DanceReceiver's re-delivery and the
        // heads-up notification tap both land HERE instead of stacking a
        // second copy of the activity (the second copy re-fired the
        // installer while the first one was still opening — part of the
        // "App not found" confusion).
        when {
            intent.getBooleanExtra(EXTRA_CONTINUE_INSTALL, false) -> {
                val fresh = !uninstallConfirmed
                uninstallConfirmed = true
                if (fresh) installAutoFired = false
            }
            intent.getBooleanExtra(EXTRA_SELF_DELETE, false) -> selfDeleteOnce()
        }
        sourceUri = intent.getStringExtra(EXTRA_APK_URI)?.let { Uri.parse(it) } ?: sourceUri
        dataUri = intent.getStringExtra(EXTRA_DATA_URI)?.let { Uri.parse(it) } ?: dataUri
        intent.getStringExtra(EXTRA_VERSION)?.let { targetVersion = it }
        continueDance()
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        // The dance came back to the foreground: any "tap to continue"
        // notifications have done their job.
        cancelNotifications()
        continueDance()
        refreshUi()
    }

    override fun onDestroy() {
        if (InstallStatusReceiver.statusListener != null) {
            InstallStatusReceiver.statusListener = null
        }
        io.shutdown()
        super.onDestroy()
    }

    /**
     * v0.3.21: can the version being installed actually READ a data backup
     * back? The restore pipeline (the launch-intent push oneCR handles) only
     * exists from v0.3.17 up — anything older opens the push intent and
     * ignores it. For those targets the helper does NOT pretend to restore:
     * it keeps the courier copy alive (its own storage + the Downloads
     * mirror) and explains the real lifeline — a later update to v0.3.20+
     * restores the kept backup automatically (the DanceReceiver's replay).
     */
    private fun targetCanRestore(): Boolean = versionAtLeast(targetVersion, 0, 3, 17)

    private fun versionAtLeast(version: String?, major: Int, minor: Int, patch: Int): Boolean {
        if (version.isNullOrBlank()) return false
        val parts = version.split('.').map { it.trim().toIntOrNull() ?: 0 }
        val a = intArrayOf(
            parts.getOrElse(0) { 0 },
            parts.getOrElse(1) { 0 },
            parts.getOrElse(2) { 0 },
        )
        val b = intArrayOf(major, minor, patch)
        for (i in 0 until 3) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return true
    }

    // ------------------------------------------------------------------
    // The steps
    // ------------------------------------------------------------------

    /** Step 0 — pull the APK + the data backup into the helper's own storage. */
    private fun startCopy() {
        val src = sourceUri
        if (courierOnly) {
            copyDataBackupThenFinish()
            return
        }
        if (src == null) {
            if (apkFile != null) {
                apkReady(apkFile!!)
            } else {
                status = "Waiting for oneCR…\n\nStart the rollback from oneCR: " +
                    "Settings → Roll back oneCR → pick a version → Helper app way. " +
                    "This helper has no home-screen icon — oneCR opens it for you."
                steps = ""
            }
            return
        }
        status = "Saving the v${targetVersion.orEmpty()} APK into the helper's storage…"
        steps = ""
        io.execute {
            val dst = File(filesDir, APK_NAME)
            try {
                dst.delete()
                contentResolver.openInputStream(src)!!.use { input ->
                    dst.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                if (dst.length() == 0L) throw IllegalStateException("empty copy")
                ui.post {
                    apkFile = dst
                    apkReady(dst)
                }
            } catch (e: Exception) {
                ui.post { copyFailed(e) }
            }
        }
        // v0.3.17: the data backup rides along — copied out of oneCR's reach
        // BEFORE anything is uninstalled, returned after the rollback lands.
        val zip = dataUri
        if (zip != null) {
            copyDataBackup(zip)
        }
    }

    /** The courier copy of the data backup (shared by both hand-off kinds). */
    private fun copyDataBackup(zip: Uri) {
        io.execute {
            val dstZip = File(filesDir, DATA_NAME)
            try {
                dstZip.delete()
                contentResolver.openInputStream(zip)!!.use { input ->
                    dstZip.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                if (dstZip.length() > 0L) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_DATA_SAVED, true)
                        .apply()
                    // v0.3.20: SECOND LIFELINE — the same archive is mirrored
                    // into the public Downloads folder. The pre-uninstall
                    // archive oneCR wrote there is ORPHANED by the uninstall
                    // (scoped storage hides it from the fresh install), but a
                    // copy added by the HELPER after the rollback lands is a
                    // normal Downloads file again — the reinstalled app's
                    // startup sweep (with the media/storage grant) and the
                    // user's own file manager can both reach it even if the
                    // courier push below never arrives.
                    mirrorDataBackupToDownloads(dstZip)
                    if (!courierOnly) {
                        ui.post {
                            status = "Saved the v${targetVersion.orEmpty()} APK and your data " +
                                "backup (${dstZip.length() / 1024} kB) safely inside the helper."
                        }
                    }
                }
            } catch (e: Exception) {
                // The courier copy is best-effort: the Downloads archive
                // still exists as the user-visible lifeline.
                if (!courierOnly) {
                    ui.post {
                        status = "APK saved; could not copy the data backup into the helper. " +
                            "The archive stays in your Downloads folder."
                    }
                }
            }
            if (courierOnly) {
                ui.post { finish() }
            }
        }
    }

    /**
     * v0.3.20: writes [zip] into the public Downloads folder as
     * "oneCR-data-backup.zip", replacing any mirror from an earlier dance.
     * Android 10+ goes through MediaStore (no permission needed to add);
     * Android 8–9 writes the file directly (needs the legacy grant — the
     * helper declares it and uses it when the device has it, silently
     * skipping the mirror when it does not).
     */
    private fun mirrorDataBackupToDownloads(zip: File) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val resolver = contentResolver
                // Remove this helper's previous mirror first — one archive.
                resolver.query(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(android.provider.MediaStore.Downloads._ID),
                    "${android.provider.MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(DATA_NAME),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        runCatching {
                            resolver.delete(
                                android.content.ContentUris.withAppendedId(
                                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    cursor.getLong(0),
                                ),
                                null,
                                null,
                            )
                        }
                    }
                }
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, DATA_NAME)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, ZIP_MIME)
                    put(
                        android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS,
                    )
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values,
                ) ?: return
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        zip.inputStream().use { it.copyTo(out, 64 * 1024) }
                    } ?: run { resolver.delete(uri, null, null); return }
                    resolver.update(
                        uri,
                        android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                        },
                        null,
                        null,
                    )
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                }
            } else {
                @Suppress("DEPRECATION")
                val downloads = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS,
                )
                if (downloads?.isDirectory == true || downloads?.mkdirs() == true) {
                    val dst = File(downloads, DATA_NAME)
                    dst.delete()
                    zip.copyTo(dst, overwrite = true)
                }
            }
        }
    }

    /** The manual way's silent hand-off: copy the zip, then disappear. */
    private fun copyDataBackupThenFinish() {
        val zip = dataUri
        if (zip == null) {
            finish()
            return
        }
        copyDataBackup(zip)
    }

    private fun apkReady(file: File) {
        // v0.3.16: the dance is resumable from anywhere now — persist the
        // stage so a killed process (or the DanceReceiver) picks up here.
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_APK_SAVED, true)
            .putString(KEY_VERSION, targetVersion)
            .putString(KEY_STAGE, STAGE_READY)
            .apply()
        requestNotificationPermissionIfNeeded()
        status = "Ready — the v${targetVersion.orEmpty()} APK is saved safely " +
            "(${file.length() / 1024} kB)."
        refreshUi()
        // The APK is safe: the dance continues on its own from here.
        continueDance()
    }

    private fun copyFailed(e: Exception) {
        status = "Could not save the APK from oneCR.\n(${e.message ?: "unknown error"})\n\n" +
            "You can pick oneCR-v${targetVersion.orEmpty()}.apk from your Downloads folder instead."
        pickButton.visibility = View.VISIBLE
        refreshUi()
    }

    /**
     * The v0.3.15 state machine — every resume and every step completion
     * funnels through here, and it fires the next automatic step whenever
     * the preconditions for it are met:
     *
     *  - oneCR still installed → the uninstall dialog opens by itself
     *    (needs no special grant — Android's own dialog is the confirmation);
     *  - oneCR gone → the installer opens by itself (after the settling
     *    delay); when the grant is missing the grant screen opens by itself
     *    and returning continues;
     *  - oneCR back (the rollback landed) → the data backup is pushed back
     *    into oneCR, then the helper deletes itself.
     */
    private fun continueDance() {
        val ready = apkFile != null && apkFile!!.length() > 0L
        if (!ready) return
        val oneCRInstalled = isOneCRInstalled()

        when {
            // The rollback landed — oneCR is installed again after the
            // confirmed uninstall. Push the data backup back FIRST, then
            // start the cleanup countdown.
            uninstallConfirmed && oneCRInstalled -> selfDeleteOnce()

            // oneCR is gone: the installer step (it needs the grant). A
            // cancelled install does NOT re-open the dialog on every resume —
            // the manual "Install now" button takes over instead.
            uninstallConfirmed -> {
                if (canInstall()) {
                    if (!installAutoFired) {
                        installAutoFired = true
                        // v0.3.17: the delayed open — firing the installer the
                        // instant the uninstall returns raced the package
                        // manager's cleanup and produced "App not found" on
                        // several ROMs. One beat of settling first.
                        status = "oneCR uninstalled — opening the v${targetVersion.orEmpty()} " +
                            "installer…"
                        refreshUi()
                        ui.postDelayed(
                            { openInstallerWithRetry(firstAttempt = true) },
                            INSTALL_OPEN_DELAY_MS,
                        )
                    }
                } else if (!grantAutoRequested) {
                    grantAutoRequested = true
                    status = "Opening Android's 'Install unknown apps' screen — the helper " +
                        "needs it to install v${targetVersion.orEmpty()}. Tap 'Allow installing'."
                    requestInstallGrant()
                }
            }

            // oneCR still installed: make sure the helper's own "Install
            // unknown apps" grant is in hand BEFORE the uninstall, so after
            // it confirms, the installer opens immediately with no permission
            // detour in between. The user's taps are Android's own dialogs
            // only — Uninstall, Install.
            else -> {
                if (!canInstall()) {
                    if (!grantAutoRequested) {
                        grantAutoRequested = true
                        status = "Opening Android's 'Install unknown apps' screen first — " +
                            "that way the installer can open the moment the uninstall " +
                            "confirms. Tap 'Allow installing'."
                        requestInstallGrant()
                    }
                    return
                }
                autoUninstallOnce()
            }
        }
    }

    /** Fires the uninstall dialog once per attempt (a cancel re-arms it). */
    private fun autoUninstallOnce() {
        if (autoUninstallFired || uninstallConfirmed) return
        autoUninstallFired = true
        status = "Opening the uninstall dialog for oneCR — confirm it there. " +
            "The v${targetVersion.orEmpty()} APK and your data backup are already safe " +
            "inside the helper."
        steps = ""
        ui.postDelayed({ uninstallOneCR() }, AUTO_STEP_DELAY_MS)
    }

    /**
     * The rollback landed: hand the data backup back to the reinstalled
     * oneCR, then — after a grace period long enough for the restore to
     * finish (the restore runs while this helper is still alive to serve
     * the content URI) — start the self-cleanup.
     *
     * v0.3.20: the push now RETRIES. The package manager can answer a
     * launch-intent query with "not resolvable yet" for a few seconds
     * right after the install settles, and a single failed push used to
     * leave the data stranded behind the notification fallback. Up to five
     * attempts, 1.2 s apart, while oneCR IS installed but the launcher
     * intent is not resolvable yet.
     *
     * v0.3.21: a target OLDER than v0.3.17 has no restore code — the push
     * would be ignored and the self-uninstall would throw the courier copy
     * away (the one copy a later update's automatic restore needs). For
     * those targets the helper STAYS, keeps the backup (its storage + the
     * Downloads mirror), and says exactly when the data comes back. The
     * user can still remove the helper by hand once their data is back.
     */
    private fun selfDeleteOnce() {
        if (!targetCanRestore()) {
            status = "v${targetVersion.orEmpty()} is installed — the rollback is done. " +
                "This version cannot load the data backup (it predates the restore " +
                "system), so the backup STAYS saved: here inside the helper and as " +
                "oneCR-data-backup.zip in Downloads. When you update oneCR to v0.3.20 " +
                "or newer, your data restores automatically — keep this helper until " +
                "then."
            steps = ""
            // Re-arm so a re-open never auto-uninstalls either.
            selfDeleteRequested = false
            restorePushed = true
            return
        }
        pushDataBackupBack(attempt = 1)
        if (selfDeleteRequested) return
        selfDeleteRequested = true
        status = "v${targetVersion.orEmpty()} is installed — the rollback is done. " +
            "Your data backup is being handed back for automatic restore. The helper " +
            "asks to remove itself afterwards."
        steps = ""
        ui.postDelayed({ uninstallSelf() }, RESTORE_GRACE_MS)
    }

    /**
     * v0.3.20: the data courier's return trip, hardened. The saved zip is
     * served through this helper's own content provider and oneCR's launcher
     * is started with it — the new oneCR restores the archive on its own and
     * restarts. Retries when the package manager has not finished settling
     * the fresh install ([attempt] counts down from 5); on ROMs that refuse
     * a receiver-triggered activity start, the DanceReceiver's heads-up
     * "tap to restore" fallback opens the same intent; the restore replay is
     * idempotent there.
     */
    private fun pushDataBackupBack(attempt: Int) {
        if (restorePushed) return
        val launch = restoreIntentFor(this)
        if (launch == null) {
            // No archive or no resolvable launcher intent. When oneCR is
            // installed, the launcher intent usually appears a beat later —
            // retry before giving up (the notification fallback then takes
            // over for good).
            if (attempt < RESTORE_PUSH_MAX_ATTEMPTS && isOneCRInstalled()) {
                ui.postDelayed({ pushDataBackupBack(attempt + 1) }, RESTORE_PUSH_RETRY_MS)
            }
            return
        }
        restorePushed = true
        runCatching { startActivity(launch) }
    }

    /** Step 1 — uninstall the current oneCR (system shows its own dialog). */
    private fun uninstallOneCR() {
        status = "Confirm the uninstall in the system dialog…"
        try {
            startActivityForResult(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:$mainPackage")),
                REQUEST_UNINSTALL,
            )
        } catch (e: Exception) {
            autoUninstallFired = false
            status = "Could not open the uninstall dialog.\n(${e.message ?: "unknown error"})"
            refreshUi()
        }
    }

    /**
     * Step 2 — open the system installer for the saved APK, with one
     * automatic retry. v0.3.17: the intent is ACTION_INSTALL_PACKAGE (the
     * precise installer action, not a resolver lottery where a market app
     * could answer "App not found") carrying EXTRA_RETURN_RESULT, so the
     * dance LEARNS what the installer did instead of firing blind.
     *
     * v0.3.21 (helper v1.5): the DEFAULT route is the PackageInstaller
     * SESSION API — the helper writes the APK bytes straight into the
     * system's staging session and commits. No content URI to read through
     * a grant that can race, no resolver that can answer "App not found",
     * no provider that has to outlive anything. The confirm dialog comes
     * back through [InstallStatusReceiver]; the ACTION_INSTALL_PACKAGE
     * intent stays as the fallback for the rare ROM without a working
     * session installer.
     */
    private fun openInstallerWithRetry(firstAttempt: Boolean) {
        val file = apkFile
        if (file == null || file.length() == 0L) {
            status = "No APK saved yet — go back to oneCR and start the rollback again."
            pickButton.visibility = View.VISIBLE
            refreshUi()
            return
        }
        if (!canInstall()) {
            status = "The helper needs the 'Install unknown apps' permission before it can " +
                "open the v${targetVersion.orEmpty()} installer. Tap 'Allow installing' first."
            grantButton.visibility = View.VISIBLE
            refreshUi()
            return
        }
        if (isOneCRInstalled()) {
            // The user reinstalled something between the steps — the dance's
            // install step is moot; the cleanup path takes over on the next
            // continueDance().
            continueDance()
            return
        }
        if (commitViaSession(file)) {
            status = "Installing v${targetVersion.orEmpty()} — confirm it and oneCR " +
                "is back on the older version. Your data restores automatically afterwards."
            steps = ""
            return
        }
        try {
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(ApkContentProvider.uriFor(this, file), APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            startActivityForResult(intent, REQUEST_INSTALL)
            status = "Installer opened for v${targetVersion.orEmpty()} — confirm it and oneCR " +
                "is back on the older version. Your data restores automatically afterwards."
            steps = ""
        } catch (e: Exception) {
            if (firstAttempt) {
                // One settling retry — ROM package managers differ in how
                // long they need after an uninstall.
                ui.postDelayed(
                    { openInstallerWithRetry(firstAttempt = false) },
                    INSTALL_RETRY_DELAY_MS,
                )
            } else {
                status = "Could not open the installer.\n(${e.message ?: "unknown error"})"
                installButton.visibility = View.VISIBLE
                refreshUi()
            }
        }
    }

    /**
     * v0.3.21: writes the saved APK into a fresh PackageInstaller session
     * and commits it. TRUE when the session was created and committed — the
     * user's confirm dialog then arrives via [InstallStatusReceiver]. Any
     * failure (no session support, storage hiccup, ROM refusing the mode)
     * returns false and the caller falls back to ACTION_INSTALL_PACKAGE.
     */
    private fun commitViaSession(file: File): Boolean = try {
        val installer = packageManager.packageInstaller
        val params = android.content.pm.PackageInstaller.SessionParams(
            android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        )
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            val out = session.openWrite("oneCR-rollback.apk", 0, file.length())
            try {
                file.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                session.fsync(out)
            } finally {
                out.close()
            }
            val receiver = InstallStatusReceiver()
            session.commit(receiver.statusPendingIntent(this, sessionId).intentSender)
        } finally {
            session.close()
        }
        true
    } catch (e: Exception) {
        false
    }

    /** The final step — the helper's own uninstall dialog (v0.3.15). */
    private fun uninstallSelf() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")),
                REQUEST_SELF_DELETE,
            )
        } catch (e: Exception) {
            status = "The rollback is done. You can remove this helper anytime from " +
                "Settings → Apps (it has no icon, so nothing is left on your home screen)."
        }
    }

    private fun requestInstallGrant() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:$packageName")),
            )
        } catch (e: Exception) {
            status = "Could not open the permission screen.\n(${e.message ?: "unknown error"})"
            grantButton.visibility = View.VISIBLE
        }
    }

    /**
     * Android 13+ hides notifications the user has not granted — and the
     * heads-up fallbacks are exactly what rescues a stalled dance. Asked
     * once, right when the dance starts for real.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            runCatching {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_POST_NOTIFICATIONS,
                )
            }
        }
    }

    /** The dance surfaced — the receiver's fallback notifications are done. */
    private fun cancelNotifications() {
        runCatching {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFY_ROLLBACK_READY)
            manager.cancel(NOTIFY_CLEANUP)
        }
    }

    private fun pickApkManually() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"),
                REQUEST_PICK_APK,
            )
        } catch (e: Exception) {
            status = "No file picker available.\n(${e.message ?: "unknown error"})"
        }
    }

    // ------------------------------------------------------------------
    // Results
    // ------------------------------------------------------------------

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_UNINSTALL -> {
                if (resultCode == RESULT_OK) {
                    uninstallConfirmed = true
                    // v0.3.16: if this process dies before the installer
                    // opens, the DanceReceiver restarts the dance here.
                    // v0.3.17: the installer does NOT fire from here —
                    // continueDance() owns the delayed, retried open.
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(KEY_STAGE, STAGE_INSTALLING)
                        .apply()
                    status = "oneCR uninstalled — opening the v${targetVersion.orEmpty()} installer…"
                    refreshUi()
                    continueDance()
                } else {
                    uninstallConfirmed = false
                    // A cancelled uninstall may be retried automatically —
                    // the dance resumes on the next resume; until then the
                    // manual button stays available.
                    autoUninstallFired = false
                    status = "Uninstall cancelled — oneCR is still installed. Nothing happened."
                    refreshUi()
                }
            }

            REQUEST_INSTALL -> {
                when (resultCode) {
                    RESULT_OK -> {
                        // The older version is on the device. PACKAGE_ADDED
                        // (via the DanceReceiver) handles the data push-back
                        // and cleanup; the stage keeps everything resumable.
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_STAGE, STAGE_DONE)
                            .apply()
                        status = "v${targetVersion.orEmpty()} installed — your data backup " +
                            "is being restored by oneCR. This helper cleans itself up."
                        refreshUi()
                    }

                    RESULT_CANCELED, RESULT_FIRST_USER -> {
                        // Cancelled or interrupted: the manual button takes
                        // over. The automatic fire stays disarmed on purpose —
                        // re-arming here would reopen the installer on every
                        // resume, a loop of dialogs for a user who just said
                        // no. The button is the retry, one deliberate tap.
                        status = "Install cancelled or interrupted. Tap 'Install " +
                            "v${targetVersion.orEmpty()} now' to try again."
                        refreshUi()
                    }
                }
            }

            REQUEST_PICK_APK -> {
                val uri = data?.data
                if (uri == null) {
                    refreshUi()
                    return
                }
                sourceUri = uri
                startCopy()
            }

            REQUEST_SELF_DELETE -> {
                if (resultCode == RESULT_OK) {
                    // The dance is finished — forget everything so a stray
                    // broadcast never restarts a completed rollback.
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply()
                    status = "Helper removed. oneCR v${targetVersion.orEmpty()} is installed — enjoy!"
                    steps = ""
                    // All the fallback buttons are pointless now.
                    listOf(grantButton, uninstallButton, installButton, pickButton)
                        .forEach { it.visibility = View.GONE }
                } else {
                    // Cancelled: offer the manual button again, no nagging.
                    selfDeleteRequested = false
                    status = "The rollback is done. You can keep this helper for the next " +
                        "rollback or remove it below — it has no home-screen icon."
                    refreshUi()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // UI (all programmatic — the helper ships no resources of its own)
    // ------------------------------------------------------------------

    private var status: String
        get() = statusView.text.toString()
        set(value) {
            statusView.text = value
        }

    private var steps: String
        get() = stepsView.text.toString()
        set(value) {
            stepsView.text = value
        }

    private fun canInstall(): Boolean = packageManager.canRequestPackageInstalls()

    private fun isOneCRInstalled(): Boolean = try {
        packageManager.getPackageInfo(mainPackage, 0)
        true
    } catch (e: Exception) {
        false
    }

    /** Rebuilds the step list + button visibility from the current state. */
    private fun refreshUi() {
        val version = targetVersion.orEmpty()
        val ready = apkFile != null && apkFile!!.length() > 0L
        val oneCRInstalled = isOneCRInstalled()

        if (stepsView.text.isBlank() && ready && !uninstallConfirmed && oneCRInstalled &&
            canInstall()
        ) {
            steps = "The plan (it runs itself — the buttons below are only a backup):\n" +
                "1. Android's uninstall dialog removes the current oneCR — this is the " +
                "step Android itself forces for any downgrade.\n" +
                "2. The helper opens the v$version installer automatically.\n" +
                "3. Confirm the install — oneCR is back on v$version, your data restores " +
                "automatically, and the helper deletes itself."
        }

        grantButton.visibility =
            if (ready && !canInstall()) View.VISIBLE else View.GONE
        uninstallButton.visibility =
            if (ready && oneCRInstalled && !uninstallConfirmed && canInstall()) {
                View.VISIBLE
            } else {
                View.GONE
            }
        uninstallButton.text = "Uninstall oneCR now"
        // oneCR is gone and the APK is saved: the installer can always be
        // re-opened by hand (after a cancelled prompt, a permission detour,
        // or a reboot between the two steps) — the automatic fire is guarded
        // separately, the manual button is always allowed through.
        installButton.visibility =
            if (ready && !oneCRInstalled && canInstall()) View.VISIBLE else View.GONE
        installButton.text = "Install v$version now"
        deleteHelperButton.visibility =
            if (oneCRInstalled && uninstallConfirmed && !selfDeleteRequested) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun buildUi() {
        fun spacing(dp: Int): Int =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp.toFloat(),
                resources.displayMetrics,
            ).toInt()

        val pad = spacing(24)
        val root = ScrollView(this).apply {
            setBackgroundColor(0xFFF6F7F9.toInt())
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(column)
        setContentView(root)

        column.addView(TextView(this).apply {
            text = "oneCR Rollback Helper"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1B1C1E.toInt())
        })
        column.addView(TextView(this).apply {
            text = "Moves oneCR back to an older version — automatically, without losing " +
                "your data. It has no home-screen icon: oneCR starts it for a rollback " +
                "and it deletes itself when the rollback is done. Nothing else."
            textSize = 14f
            setTextColor(0xFF5A5D63.toInt())
            setPadding(0, spacing(6), 0, 0)
        })

        statusView = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFF1B1C1E.toInt())
            setPadding(0, spacing(18), 0, 0)
        }
        column.addView(statusView)

        stepsView = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF5A5D63.toInt())
            setPadding(0, spacing(10), 0, 0)
        }
        column.addView(stepsView)

        fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

        grantButton = button("Allow installing") { requestInstallGrant() }
        uninstallButton = button("Uninstall oneCR now") { uninstallOneCR() }
        installButton = button("Install now") {
            installAutoFired = false
            openInstallerWithRetry(firstAttempt = false)
        }
        pickButton = button("Pick the APK file…") { pickApkManually() }
        deleteHelperButton = button("Remove this helper") { uninstallSelf() }

        // Buttons sit in a sub-column with uniform spacing.
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, spacing(16), 0, 0)
        }
        listOf(grantButton, uninstallButton, installButton, pickButton, deleteHelperButton)
            .forEach { buttons.addView(it) }
        column.addView(buttons)

        column.addView(TextView(this).apply {
            text = "This helper has no internet permission and stores nothing beyond the " +
                "one APK it is about to install and the one data backup it returns to " +
                "oneCR. When the older version is back it offers to remove itself — you " +
                "can also uninstall it like any app from Settings → Apps."
            textSize = 12f
            setTextColor(0xFF8A8D93.toInt())
            setPadding(0, spacing(20), 0, 0)
        })

        // The initial status before any state lands.
        status = "Starting…"
    }

    companion object {
        /** oneCR → helper: which version is being restored. */
        const val EXTRA_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.VERSION"

        /** oneCR → helper: granted content URI of the rollback APK. */
        const val EXTRA_APK_URI = "com.lmalakar.onecr.rollbackhelper.extra.APK_URI"

        /**
         * v0.3.17: oneCR → helper — granted content URI of the data backup
         * zip. Copied into the helper's storage before the uninstall; handed
         * back to the reinstalled oneCR when the rollback lands.
         */
        const val EXTRA_DATA_URI = "com.lmalakar.onecr.rollbackhelper.extra.DATA_URI"

        /**
         * v0.3.17: oneCR → helper — the MANUAL way's silent courier: copy
         * only the data backup (no APK, no dance) and finish immediately.
         * The reinstalled app gets the archive via the receiver's push.
         */
        const val EXTRA_COURIER_ONLY = "com.lmalakar.onecr.rollbackhelper.extra.COURIER_ONLY"

        /**
         * v0.3.17: helper → oneCR — the data backup's content URI plus the
         * version it belongs to. The reinstalled oneCR restores the archive
         * from this URI on its own and restarts (idempotent — a replayed
         * push never restores twice).
         */
        const val EXTRA_RESTORE_URI = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_URI"
        const val EXTRA_RESTORE_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_VERSION"

        /**
         * v0.3.16: DanceReceiver → helper activity — "oneCR is uninstalled,
         * resume at the installer step". The activity answers by continuing
         * the dance without any hand-off or extra tap.
         */
        const val EXTRA_CONTINUE_INSTALL = "com.lmalakar.onecr.rollbackhelper.extra.CONTINUE_INSTALL"

        /**
         * v0.3.16: DanceReceiver → helper activity — "the older version is
         * back, offer the self-cleanup now".
         */
        const val EXTRA_SELF_DELETE = "com.lmalakar.onecr.rollbackhelper.extra.SELF_DELETE"

        // v0.3.16: the persisted dance state — the receiver and a restarted
        // process both read it, so the rollback survives anything short of
        // the helper itself being uninstalled.
        const val PREFS = "helper_state"
        const val KEY_APK_SAVED = "apk_saved"
        /** v0.3.17: the courier copy of the data backup is safely stored. */
        const val KEY_DATA_SAVED = "data_saved"
        const val KEY_VERSION = "target_version"
        const val KEY_STAGE = "stage"
        const val STAGE_READY = "ready"
        const val STAGE_INSTALLING = "installing"
        const val STAGE_DONE = "done"

        /** The package this helper exists to roll back. */
        const val MAIN_PACKAGE = "com.lmalakar.onecr"

        /** The private file names: the staged APK and the staged data backup. */
        const val APK_NAME = "oneCR-rollback.apk"
        const val DATA_NAME = "oneCR-data-backup.zip"

        /** Action on the helper activity: resume the dance at the installer. */
        const val ACTION_CONTINUE_INSTALL = "com.lmalakar.onecr.rollbackhelper.CONTINUE_INSTALL"

        /** Notification ids — one per fallback, cancelled together on resume. */
        const val NOTIFY_ROLLBACK_READY = 101
        const val NOTIFY_CLEANUP = 102

        private const val CHANNEL_ID = "rollback"

        /** MIME of the couriered data backup zip (grant + clip description). */
        const val ZIP_MIME = "application/zip"

        /**
         * v0.3.17: the restore hand-off intent — the reinstalled oneCR's
         * launcher, carrying the data backup's content URI (served by this
         * helper's own provider) with a read grant. The new oneCR restores
         * the archive on its own and restarts; replays are idempotent there.
         * Shared by the activity's push and the DanceReceiver's fallbacks.
         */
        fun restoreIntentFor(context: Context): Intent? {
            val zip = File(context.filesDir, DATA_NAME)
            if (!zip.exists() || zip.length() == 0L) return null
            val zipUri = ApkContentProvider.uriFor(context, zip)
            val launch = context.packageManager.getLaunchIntentForPackage(MAIN_PACKAGE)
                ?: return null
            launch.putExtra(EXTRA_RESTORE_URI, zipUri.toString())
            launch.putExtra(
                EXTRA_RESTORE_VERSION,
                context.getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString(KEY_VERSION, "").orEmpty(),
            )
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            launch.clipData = android.content.ClipData(
                android.content.ClipDescription("oneCR data backup", arrayOf(ZIP_MIME)),
                android.content.ClipData.Item(zipUri),
            )
            return launch
        }

        /**
         * v0.3.17: the restore fallback — when neither the activity nor the
         * receiver can start oneCR directly (Android 10+ background-activity
         * limits), this heads-up tap does: one tap delivers the data backup
         * into the reinstalled app.
         */
        fun postRestoreNotification(context: Context) {
            val restore = restoreIntentFor(context) ?: return
            val version = context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(KEY_VERSION, "").orEmpty()
            runCatching {
                val manager =
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFY_RESTORE, buildRestoreNotification(context, restore, version))
            }
        }

        private fun buildRestoreNotification(
            context: Context,
            restore: Intent,
            version: String,
        ): Notification {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Rollback progress",
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply { description = "What the rollback helper is doing" },
                )
            }
            val tap = PendingIntent.getActivity(
                context,
                NOTIFY_RESTORE,
                restore,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val builder = if (android.os.Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            val text = "oneCR v$version is installed again. One tap brings your recordings " +
                "and settings back from the backup."
            return builder
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Rollback ready — tap to restore your data")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
        }

        /** The data-restore fallback notification id (cancelled on restore). */
        const val NOTIFY_RESTORE = 103

        /**
         * v0.3.16: the heads-up fallback the DanceReceiver posts when it
         * cannot bring the helper activity up by itself (Android 10+
         * background-activity starts). One tap opens the helper at the right
         * step; the activity cancels it the moment it surfaces.
         */
        fun postNotification(context: Context, title: String, text: String, extra: String, id: Int) {
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(
                        NotificationChannel(
                            CHANNEL_ID,
                            "Rollback progress",
                            NotificationManager.IMPORTANCE_HIGH,
                        ).apply { description = "What the rollback helper is doing" },
                    )
                }
                val tap = PendingIntent.getActivity(
                    context,
                    id,
                    Intent(context, MainActivity::class.java)
                        .setAction("com.lmalakar.onecr.rollbackhelper.NOTIFY.$id")
                        .putExtra(extra, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val builder = if (android.os.Build.VERSION.SDK_INT >= 26) {
                    Notification.Builder(context, CHANNEL_ID)
                } else {
                    @Suppress("DEPRECATION")
                    Notification.Builder(context)
                }
                val notification = builder
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build()
                manager.notify(id, notification)
            }
        }

        /** How long a status text waits before an automatic step fires. */
        private const val AUTO_STEP_DELAY_MS = 600L

        /**
         * v0.3.17: how long the helper waits AFTER the uninstall confirms
         * before opening the installer. The instant open raced the package
         * manager's post-uninstall cleanup — the installer (or a market app
         * the resolver picked) answered "App not found". 1.6 s of settling
         * plus the precise ACTION_INSTALL_PACKAGE intent plus one retry
         * closes that race; the manual button remains as the last resort.
         */
        private const val INSTALL_OPEN_DELAY_MS = 1_600L
        private const val INSTALL_RETRY_DELAY_MS = 2_000L

        /**
         * v0.3.17: how long the helper stays alive after pushing the data
         * backup back into the reinstalled oneCR — the restore reads the
         * archive through this helper's content provider, so the provider
         * (and the helper) must outlive it. v0.3.20: 25 s was tight for a
         * library of long recordings; a full minute gives even a slow
         * restore ample margin past any real unpack.
         */
        private const val RESTORE_GRACE_MS = 60_000L

        /** v0.3.20: the restore push's retry budget (5 tries, 1.2 s apart). */
        private const val RESTORE_PUSH_MAX_ATTEMPTS = 5
        private const val RESTORE_PUSH_RETRY_MS = 1_200L

        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val REQUEST_UNINSTALL = 41
        private const val REQUEST_PICK_APK = 42
        private const val REQUEST_SELF_DELETE = 43
        private const val REQUEST_POST_NOTIFICATIONS = 44
        private const val REQUEST_INSTALL = 45
    }
}
