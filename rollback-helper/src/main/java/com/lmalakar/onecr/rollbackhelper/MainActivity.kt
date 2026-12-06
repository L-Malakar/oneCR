package com.lmalakar.onecr.rollbackhelper

import android.app.Activity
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
 *  2. The "Install unknown apps" grant is requested by itself when missing;
 *     returning from that screen continues the dance automatically.
 *  3. The helper opens Android's uninstall dialog FOR oneCR by itself —
 *     the system dialog is the confirmation; the user confirms there.
 *  4. The moment the uninstall completes, this helper — still running —
 *     opens the system installer for the saved APK. The user confirms one
 *     last time and the older version is on the device.
 *  5. When the helper sees oneCR installed again, it opens Android's
 *     uninstall dialog for ITSELF — cleanup without the user ever having
 *     to find an app that has no icon.
 *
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

        targetVersion = intent.getStringExtra(EXTRA_VERSION)
        sourceUri = intent.getStringExtra(EXTRA_APK_URI)?.let { Uri.parse(it) }
        // A previous attempt may have left a finished copy behind.
        val leftover = File(filesDir, APK_NAME)
        if (leftover.exists() && leftover.length() > 0L) apkFile = leftover
        startCopy()
    }

    override fun onResume() {
        super.onResume()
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

            // oneCR still installed: the automatic uninstall step.
            else -> autoUninstallOnce()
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
         * v0.3.15: the pause before an automatic step fires — enough for the
         * status text to paint, short enough that the dance still feels
         * instant.
         */
        private const val AUTO_STEP_DELAY_MS = 600L

        private const val APK_NAME = "oneCR-rollback.apk"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val REQUEST_UNINSTALL = 41
        private const val REQUEST_PICK_APK = 42
        private const val REQUEST_SELF_DELETE = 43
    }
}
