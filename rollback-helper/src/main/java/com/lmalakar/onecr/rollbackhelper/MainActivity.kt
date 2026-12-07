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
 * v0.3.15 turns it into the SILENT worker: no launcher icon anywhere (the
 * manifest carries no MAIN/LAUNCHER intent-filter), it starts itself the
 * moment oneCR hands it the rollback APK, runs the whole dance without a
 * single tap of its own beyond Android's own confirmation dialogs, and
 * initiates its own uninstall when the rollback has landed.
 *
 * The dance this performs (the ONLY way Android allows a downgrade):
 *
 *  1. oneCR downloads the old version's APK into the public Downloads
 *     folder and launches this helper, handing the APK over through a
 *     content URI whose read grant is valid right now — while oneCR still
 *     exists. The FIRST thing this app does is copy the APK into its own
 *     private storage, where oneCR's uninstall cannot reach it.
 *  2. The "Install unknown apps" grant is requested by itself — BEFORE the
 *     uninstall (v0.3.16), so after the uninstall the installer opens
 *     immediately with zero permission detours.
 *  3. The helper opens Android's uninstall dialog FOR oneCR by itself —
 *     the system dialog is the confirmation; the user confirms there.
 *  4. The moment the uninstall completes, this helper — still running —
 *     opens the system installer for the saved APK. The user confirms one
 *     last time and the older version is on the device. If the helper's
 *     process died in between, the DanceReceiver restarts the dance at the
 *     installer step on its own (v0.3.16).
 *  5. When the helper sees oneCR installed again, it opens Android's
 *     uninstall dialog for ITSELF — cleanup without the user ever having
 *     to find an app that has no icon.
 *
 * The whole dance state persists in a tiny prefs file, so a killed process
 * resumes exactly where it stopped on the next launch.
 * If any step is cancelled, the buttons simply come back; nothing is lost
 * until the uninstall is actually confirmed. The helper never touches the
 * network and stores nothing beyond the one APK it is about to install.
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()

        // v0.3.16: the dance survives process death — a fresh process reads
        // the persisted stage before trusting the launch extras.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        targetVersion = intent.getStringExtra(EXTRA_VERSION)
            ?: prefs.getString(KEY_VERSION, null)
        sourceUri = intent.getStringExtra(EXTRA_APK_URI)?.let { Uri.parse(it) }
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
            // The receiver's cleanup path: offer the self-uninstall now.
            intent.getBooleanExtra(EXTRA_SELF_DELETE, false) -> selfDeleteOnce()
        }
        startCopy()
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
        io.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // The steps
    // ------------------------------------------------------------------

    /** Step 0 — pull the APK into the helper's own storage right now. */
    private fun startCopy() {
        val src = sourceUri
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
     *  - oneCR gone → the installer opens by itself; when the grant is
     *    missing the grant screen opens by itself and returning continues;
     *  - oneCR back (the rollback landed) → the helper deletes itself.
     */
    private fun continueDance() {
        val ready = apkFile != null && apkFile!!.length() > 0L
        if (!ready) return
        val oneCRInstalled = isOneCRInstalled()

        when {
            // The rollback landed — oneCR is installed again after the
            // confirmed uninstall. The helper's job is done: it starts its
            // own cleanup (Android asks for one last confirmation).
            uninstallConfirmed && oneCRInstalled -> selfDeleteOnce()

            // oneCR is gone: the installer step (it needs the grant). A
            // cancelled install does NOT re-open the dialog on every resume —
            // the manual "Install now" button takes over instead.
            uninstallConfirmed -> {
                if (canInstall()) {
                    if (!installAutoFired) {
                        installAutoFired = true
                        openInstaller()
                    }
                } else if (!grantAutoRequested) {
                    grantAutoRequested = true
                    status = "Opening Android's 'Install unknown apps' screen — the helper " +
                        "needs it to install v${targetVersion.orEmpty()}. Tap 'Allow installing'."
                    requestInstallGrant()
                }
            }

            // oneCR still installed: v0.3.16 — make sure the helper's own
            // "Install unknown apps" grant is in hand BEFORE the uninstall,
            // so after it confirms, the installer opens immediately with no
            // permission detour in between. This is the automation fix: the
            // user's taps are Android's own dialogs only — Uninstall, Install.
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
            "The v${targetVersion.orEmpty()} APK is already safe inside the helper."
        steps = ""
        ui.postDelayed({ uninstallOneCR() }, AUTO_STEP_DELAY_MS)
    }

    /** Fires the helper's own cleanup uninstall exactly once. */
    private fun selfDeleteOnce() {
        if (selfDeleteRequested) return
        selfDeleteRequested = true
        status = "v${targetVersion.orEmpty()} is installed — the rollback is done. " +
            "Confirm the uninstall dialog to remove this helper; it has no icon, " +
            "so this is its goodbye screen."
        steps = ""
        ui.postDelayed({ uninstallSelf() }, AUTO_STEP_DELAY_MS)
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

    /** Step 2 — open the system installer for the saved APK. */
    private fun openInstaller() {
        val file = apkFile
        if (file == null || file.length() == 0L) {
            status = "No APK saved yet — go back to oneCR and start the rollback again."
            pickButton.visibility = View.VISIBLE
            return
        }
        if (!canInstall()) {
            status = "The helper needs the 'Install unknown apps' permission before it can " +
                "open the v${targetVersion.orEmpty()} installer. Tap 'Allow installing' first."
            grantButton.visibility = View.VISIBLE
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(ApkContentProvider.uriFor(this, file), APK_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            status = "Installer opened for v${targetVersion.orEmpty()} — confirm it and oneCR " +
                "is back on the older version. The helper removes itself afterwards."
            steps = ""
        } catch (e: Exception) {
            status = "Could not open the installer.\n(${e.message ?: "unknown error"})"
            installButton.visibility = View.VISIBLE
        }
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
     * v0.3.16: Android 13+ hides notifications the user has not granted —
     * and the heads-up fallbacks are exactly what rescues a stalled dance.
     * Asked once, right when the dance starts for real.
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
                    installAutoFired = true // the resume after this must not re-fire
                    // v0.3.16: if this process dies before the installer
                    // opens, the DanceReceiver restarts the dance here.
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(KEY_STAGE, STAGE_INSTALLING)
                        .apply()
                    status = "oneCR uninstalled — opening the v${targetVersion.orEmpty()} installer…"
                    refreshUi()
                    openInstaller()
                } else {
                    uninstallConfirmed = false
                    // v0.3.15: a cancelled uninstall may be retried
                    // automatically — the dance resumes on the next resume;
                    // until then the manual button stays available.
                    autoUninstallFired = false
                    status = "Uninstall cancelled — oneCR is still installed. Nothing happened."
                    refreshUi()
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
                    // v0.3.16: the dance is finished — forget everything so a
                    // stray broadcast never restarts a completed rollback.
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
                "3. Confirm the install — oneCR is back on v$version, and the helper deletes itself."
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
            text = "Moves oneCR back to an older version — automatically. It has no " +
                "home-screen icon: oneCR starts it for a rollback and it deletes itself " +
                "when the rollback is done. Nothing else."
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
        installButton = button("Install now") { openInstaller() }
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
                "one APK it is about to install. When oneCR is back it offers to remove " +
                "itself — you can also uninstall it like any app from Settings → Apps."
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
        const val KEY_VERSION = "target_version"
        const val KEY_STAGE = "stage"
        const val STAGE_READY = "ready"
        const val STAGE_INSTALLING = "installing"
        const val STAGE_DONE = "done"

        /** The package this helper exists to roll back. */
        const val MAIN_PACKAGE = "com.lmalakar.onecr"

        /** Action on the helper activity: resume the dance at the installer. */
        const val ACTION_CONTINUE_INSTALL = "com.lmalakar.onecr.rollbackhelper.CONTINUE_INSTALL"

        /** Notification ids — one per fallback, cancelled together on resume. */
        const val NOTIFY_ROLLBACK_READY = 101
        const val NOTIFY_CLEANUP = 102

        private const val CHANNEL_ID = "rollback"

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

        /**
         * v0.3.16: how long the status text waits before an automatic step
         * fires — enough for the text to paint, short enough that the dance
         * still feels instant.
         */
        private const val AUTO_STEP_DELAY_MS = 600L

        private const val APK_NAME = "oneCR-rollback.apk"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val REQUEST_UNINSTALL = 41
        private const val REQUEST_PICK_APK = 42
        private const val REQUEST_SELF_DELETE = 43
        private const val REQUEST_POST_NOTIFICATIONS = 44
    }
}
