package com.lmalakar.onecr.update

import android.app.DownloadManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lmalakar.onecr.MainActivity
import com.lmalakar.onecr.privilege.api.ShellCommandResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * State of the manual "Check for updates" tap on the About page (v0.3.5).
 * The automatic launch check stays silent — this one answers the user.
 */
sealed interface ManualCheck {
    data object Idle : ManualCheck
    data object Checking : ManualCheck
    data object UpToDate : ManualCheck
    data class Failed(val reason: String) : ManualCheck
}

/** Progress of the APK download shown on the update page. */
sealed interface DownloadState {
    data object Idle : DownloadState

    /**
     * v0.3.12: [versionName] rides along so every progress bar can say
     * WHICH build is streaming — the update page and the rollback sheet
     * share this state and both label their download bars with it.
     */
    data class Running(
        val versionName: String?,
        val bytes: Long,
        val totalBytes: Long?,
    ) : DownloadState

    data class Done(val filePath: String) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/**
 * v0.3.12: why the system installer would refuse the downloaded rollback
 * APK. Surfaced BEFORE the install is attempted — the blind hand-off is
 * what produced the cryptic "App not installed" dead end in v0.3.11.
 */
enum class RollbackBlockReason {
    /** The APK's versionCode is lower than the installed one. */
    DOWNGRADE,

    /** The APK is signed by a different key than the installed build. */
    SIGNATURE,
}

/**
 * v0.3.13: how the user chose to perform a downgrade-style rollback. Android
 * refuses an older versionCode outright, so every way ends in an uninstall
 * somewhere — the ways differ in WHO runs the uninstall and WHO opens the
 * next installer. The user picks one per rollback (the chooser) so the
 * ways can be tested against each other on real hardware.
 *
 * v0.3.14: DIRECT is gone. Handing an older APK straight to the installer
 * can only ever end on Android's bare "App not installed" refusal — it was
 * kept through v0.3.13 purely as a test harness, and the tests are done:
 * the downgrade block is real. Two ways remained: the helper app and the
 * manual Downloads route.
 *
 * v0.3.16: BRIDGE joins as the recommended way whenever the privilege bridge
 * (embedded ADB / Shizuku) is healthy. The shell user is allowed the `-d`
 * downgrade flag, so `pm install -r -d` REPLACES the app in place — no
 * uninstall anywhere, and Android keeps every byte of app data by itself,
 * exactly like an update does.
 */
enum class RollbackMethod {

    /**
     * v0.3.16: the privilege bridge runs `pm install -r -d` against the APK
     * staged in the public Downloads folder — an in-place downgrade with the
     * data left untouched. Needs a connected shell bridge (Android 11+
     * wireless debugging or Shizuku); the chooser only offers it when the
     * bridge answers.
     */
    BRIDGE,

    /**
     * The bundled oneCR Rollback Helper app does the dance: oneCR hands it
     * the downloaded APK, the helper copies it into its own storage, waits
     * for the user's uninstall confirmation, then — still alive — opens the
     * installer for the old version by itself. The most automatic route.
     */
    HELPER,

    /**
     * No second app: the APK stays in the public Downloads folder, oneCR
     * offers the system uninstall dialog directly, and the user opens the
     * APK afterwards (the download notification or Downloads). Survives even
     * when the helper cannot be installed.
     */
    MANUAL,
}

/**
 * v0.3.12: a rollback the system installer will reject in place. The sheet
 * renders a guided card instead: explain, offer the uninstall-and-reinstall
 * route, point at the APK waiting in Downloads.
 */
data class RollbackBlocked(
    val targetVersion: String,
    val reason: RollbackBlockReason,
    /** True when the APK landed in the public Downloads folder. */
    val apkInDownloads: Boolean,
)

/**
 * v0.3.16: the BRIDGE way's install step. After the APK lands in Downloads,
 * the shell bridge runs `pm install -r -d` — the sheet's card tracks the
 * shell through here. Done means Android accepted the downgrade in place;
 * the system kills and restarts oneCR momentarily with the data untouched.
 */
sealed interface BridgeInstallState {
    data object Idle : BridgeInstallState
    data object Installing : BridgeInstallState

    /** The old version is installed — oneCR restarts on it by itself. */
    data object Done : BridgeInstallState
    data class Failed(val message: String) : BridgeInstallState
}

/**
 * v0.3.11: state of the rollback catalog — the list of published releases
 * the Settings rollback sheet offers. [Failed.noAnswer] splits the two real
 * failures the same way the update check does: GitHub never answered vs.
 * GitHub answered but published nothing installable.
 */
sealed interface RollbackCatalog {
    data object Idle : RollbackCatalog
    data object Loading : RollbackCatalog
    data class Loaded(val releases: List<UpdateInfo>) : RollbackCatalog
    data class Failed(val noAnswer: Boolean) : RollbackCatalog
}

/**
 * The in-app updater (v0.3.3), one place for the whole flow:
 *
 *  1. on every app open [checkOnLaunch] asks GitHub for `releases/latest`;
 *  2. a newer version raises [pageVisible] (the update page renders above
 *     everything) and posts the update notification;
 *  3. tapping the notification (or its Update action) calls
 *     [openFromNotification] — same page;
 *  4. the Update button asks for the "Install unknown apps" grant first if
 *     needed; the moment the user returns from that system screen with the
 *     grant, the download continues automatically;
 *  5. the APK streams into filesDir/updates with live progress, and a
 *     finished download launches the system package installer by itself;
 *
 * v0.3.12: rollback downloads bypass step 5 — they ride the SYSTEM
 * DownloadManager into the public Downloads folder (the APK must outlive
 * oneCR's own uninstall, which a downgrade requires), are pre-flighted
 * against the installed build before any installer opens, and a blocked
 * install surfaces as [rollbackBlocked] for the sheet's guided card.
 *
 * Cancel is per-session by design: the page and notification come back on
 * the next app open, per the requested behavior — an update should not be
 * silently forgotten.
 */
class UpdateCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val currentVersion: String,
    private val fetch: suspend (url: String) -> String? = ::httpGet,
    /**
     * v0.3.16: the shell bridge as a lambda (evaluated per call so a mode
     * switch mid-session is always seen live). Null or a disconnected bridge
     * simply keeps the BRIDGE rollback way out of the chooser.
     */
    private val runPrivilegedShell: (suspend (String) -> ShellCommandResult)? = null,
) {

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    /** The newest GitHub release, once a check has found one. */
    val available: StateFlow<UpdateInfo?> = _available.asStateFlow()

    private val _pageVisible = MutableStateFlow(false)
    /** True while the full-screen update page should render above the app. */
    val pageVisible: StateFlow<Boolean> = _pageVisible.asStateFlow()

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download: StateFlow<DownloadState> = _download.asStateFlow()

    private val _manualCheck = MutableStateFlow<ManualCheck>(ManualCheck.Idle)
    /** Manual check state the About page renders (v0.3.5). */
    val manualCheck: StateFlow<ManualCheck> = _manualCheck.asStateFlow()

    /**
     * v0.3.10: the "Install unknown apps" grant as observable state. The old
     * code called canInstallApks() during composition — a plain, unobserved
     * read — so the update page kept showing "you'll be asked to allow
     * installs" after the user had already granted (or refused) them.
     */
    private val _canInstall = MutableStateFlow(false)
    val canInstall: StateFlow<Boolean> = _canInstall.asStateFlow()

    // ---- v0.3.11: rollback -------------------------------------------------

    private val _rollbackCatalog = MutableStateFlow<RollbackCatalog>(RollbackCatalog.Idle)
    /** Every published release, fetched on demand for the rollback sheet. */
    val rollbackCatalog: StateFlow<RollbackCatalog> = _rollbackCatalog.asStateFlow()

    private val _rollbackTarget = MutableStateFlow<UpdateInfo?>(null)
    /** The release the user confirmed to roll back to, while it downloads. */
    val rollbackTarget: StateFlow<UpdateInfo?> = _rollbackTarget.asStateFlow()

    /**
     * v0.3.12: set when the finished rollback APK cannot be installed over
     * the running build; the sheet's guided card reads it. Cleared whenever
     * a different target is picked or a retry starts.
     */
    private val _rollbackBlocked = MutableStateFlow<RollbackBlocked?>(null)
    val rollbackBlocked: StateFlow<RollbackBlocked?> = _rollbackBlocked.asStateFlow()

    /**
     * v0.3.13: the way the user picked for the current rollback. `null`
     * means no choice was needed (the target is same-or-newer — no chooser
     * is shown) and the flow keeps the v0.3.12 pre-flight behavior.
     * v0.3.14: only HELPER and MANUAL exist; DIRECT was removed.
     */
    private val _rollbackMethod = MutableStateFlow<RollbackMethod?>(null)
    val rollbackMethod: StateFlow<RollbackMethod?> = _rollbackMethod.asStateFlow()

    /**
     * v0.3.13: whether the oneCR Rollback Helper app is installed — the
     * sheet's helper-way cards read it. Refreshed on resume.
     */
    private val _helperInstalled = MutableStateFlow(false)
    val helperInstalled: StateFlow<Boolean> = _helperInstalled.asStateFlow()

    // ---- v0.3.16: the bridge way + the data lifeline ----------------------

    private val _bridgeInstall = MutableStateFlow<BridgeInstallState>(BridgeInstallState.Idle)
    /** The BRIDGE way's `pm install -r -d` step, tracked for the sheet's card. */
    val bridgeInstall: StateFlow<BridgeInstallState> = _bridgeInstall.asStateFlow()

    private val _backupState = MutableStateFlow<RollbackDataBackup.BackupState>(
        RollbackDataBackup.BackupState.Idle,
    )
    /**
     * v0.3.16: the data lifeline — for the uninstall-first ways (helper,
     * manual) oneCR archives its data into Downloads before anything is
     * deleted. The BRIDGE way skips it (nothing is deleted at all).
     */
    val backupState: StateFlow<RollbackDataBackup.BackupState> = _backupState.asStateFlow()

    /** True while the helper's installer is open and the hand-off is pending. */
    @Volatile
    private var awaitingHelperInstall = false

    /** The live system download ID while a rollback streams via DownloadManager. */
    @Volatile
    private var rollbackDmId: Long? = null

    @Volatile
    private var releasesInFlight = false

    // ---- v0.3.14: reminder suppression + the discontinued-version flow ----

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** v0.3.14: true while Later's probe ("is the installed version still published?") runs. */
    private val _laterProbe = MutableStateFlow(false)
    val laterProbe: StateFlow<Boolean> = _laterProbe.asStateFlow()

    /** v0.3.14: the installed version is gone from GitHub — the forced page is up. */
    private val _discontinued = MutableStateFlow(false)
    val discontinued: StateFlow<Boolean> = _discontinued.asStateFlow()

    /** v0.3.14: the update page opened FROM the discontinued page (forced mode). */
    private val _discontinuedUpdateVisible = MutableStateFlow(false)
    val discontinuedUpdateVisible: StateFlow<Boolean> = _discontinuedUpdateVisible.asStateFlow()

    /**
     * v0.3.14: the persisted "Do not remind me again" choice. Scoped to the
     * installed version — a different build (update or rollback) resets it.
     * Manual checks from About still answer while it is on.
     */
    val remindersSuppressed: Boolean
        get() = prefs.getBoolean(KEY_SUPPRESS, false)

    /** Re-reads the grant state; called on resume and after the request. */
    fun refreshInstallGrant() {
        _canInstall.value = runCatching { appContext.packageManager.canRequestPackageInstalls() }
            .getOrDefault(false)
    }

    /** v0.3.13: re-checks whether the rollback helper is installed. */
    fun refreshHelperInstalled() {
        _helperInstalled.value = isHelperInstalled()
    }

    init {
        refreshInstallGrant()
        refreshHelperInstalled()
        // v0.3.14: the suppression is scoped to the installed version — the
        // moment the user lands on a different build (update or rollback),
        // update reminders return on their own.
        if (prefs.getString(KEY_VERSION, null) != currentVersion) {
            prefs.edit()
                .putBoolean(KEY_SUPPRESS, false)
                .putString(KEY_VERSION, currentVersion)
                .apply()
        }
    }

    /** True after the user tapped Update but lacked the install grant. */
    private var awaitingInstallGrant = false

    /** True while a GitHub check runs — a rotation must not start a second chain. */
    @Volatile
    private var checkInFlight = false

    private var lastCheckedVersion: String? = null

    // ------------------------------------------------------------------
    // 1 + 2 — the launch check
    // ------------------------------------------------------------------

    /** Checks GitHub once per [MainActivity] creation; idempotent per version. */
    fun checkOnLaunch() {
        if (checkInFlight) return
        if (lastCheckedVersion == currentVersion && _available.value != null) return
        lastCheckedVersion = currentVersion
        checkInFlight = true
        scope.launch {
            try {
                // v0.3.14: the discontinuation probe rides along on every
                // launch check — suppressed or not. A pulled version forces
                // the delete-or-update page BEFORE any update announcement.
                coroutineScope {
                    val published = async { currentVersionPublished() }
                    val result = async { UpdateChecker(fetch).check(currentVersion) }
                    if (!published.await()) {
                        enterDiscontinued()
                    } else {
                        when (val r = result.await()) {
                            is UpdateCheck.Available -> onUpdateFound(r.info)
                            is UpdateCheck.UpToDate, is UpdateCheck.Failed -> Unit
                        }
                    }
                }
            } finally {
                checkInFlight = false
            }
        }
    }

    private fun onUpdateFound(info: UpdateInfo) {
        _available.value = info
        // v0.3.14: a suppressed reminder announces nothing — no page raise,
        // no notification. The page stays reachable from About → "open the
        // update page", and a manual Check for updates still answers.
        // The DISCONTINUED probe ignores the suppression on purpose: a
        // pulled version forces the delete-or-update page no matter what.
        if (!remindersSuppressed) {
            _pageVisible.value = true
            UpdateNotifier.notify(appContext, info)
        }
    }

    // ------------------------------------------------------------------
    // 3 — notification entry points
    // ------------------------------------------------------------------

    /** Notification / Update-action tap: open the app on the update page. */
    fun openFromNotification() {
        _available.value?.let {
            _pageVisible.value = true
            UpdateNotifier.cancel(appContext)
        }
    }

    /** Cancel button: hide page + notification for this session. */
    fun dismissForSession() {
        _pageVisible.value = false
        // An explicit cancel also cancels the pending "download after grant"
        // intent — otherwise a later resume with the grant could silently
        // start a download with no page and no notification (v0.3.9).
        awaitingInstallGrant = false
        UpdateNotifier.cancel(appContext)
    }

    /** Re-open the page from the About screen when a check found an update. */
    fun showPageIfAvailable() {
        if (_available.value != null) _pageVisible.value = true
    }

    // ------------------------------------------------------------------
    // 6 — the manual check (About page button, v0.3.5)
    // ------------------------------------------------------------------

    /**
     * The About page's "Check for updates": a real GitHub check on demand.
     * A newer release raises the full update page (same as the automatic
     * path); "latest" and failures land in [manualCheck] for the row to
     * show, and the row resets itself a few seconds later.
     */
    fun checkNow() {
        if (checkInFlight) return
        if (_manualCheck.value == ManualCheck.Checking) return
        _manualCheck.value = ManualCheck.Checking
        checkInFlight = true
        scope.launch {
            try {
                // v0.3.14: a manual check ignores the reminder suppression on
                // purpose (the user asked) — but it still runs the
                // discontinuation probe first: a pulled version must never be
                // answered with "you're on the latest version".
                coroutineScope {
                    val published = async { currentVersionPublished() }
                    val result = async { UpdateChecker(fetch).check(currentVersion) }
                    if (!published.await()) {
                        _manualCheck.value = ManualCheck.Idle
                        enterDiscontinued()
                        return@coroutineScope
                    }
                    when (val r = result.await()) {
                        is UpdateCheck.Available -> {
                            _manualCheck.value = ManualCheck.Idle
                            onUpdateFound(r.info)
                        }
                        is UpdateCheck.UpToDate -> {
                            _manualCheck.value = ManualCheck.UpToDate
                            // Quietly return the row to its resting state.
                            delay(MANUAL_CHECK_RESULT_MS)
                            if (_manualCheck.value == ManualCheck.UpToDate) {
                                _manualCheck.value = ManualCheck.Idle
                            }
                        }
                        is UpdateCheck.Failed -> _manualCheck.value = ManualCheck.Failed(r.reason)
                    }
                }
            } finally {
                checkInFlight = false
            }
        }
    }

    // ------------------------------------------------------------------
    // v0.3.14 — Later, the reminder switch and the discontinued flow
    // ------------------------------------------------------------------

    /**
     * The Later button (v0.3.14). With "Do not remind me again" ticked the
     * choice persists — updates stop announcing themselves for this
     * installed version — and Later skips for the session. Without it, Later
     * probes GitHub FIRST: a version still published skips normally, a
     * PULLED version lands on the forced delete-or-update page instead.
     */
    fun onLaterPressed(dontRemindAgain: Boolean) {
        if (dontRemindAgain) {
            prefs.edit().putBoolean(KEY_SUPPRESS, true).apply()
            dismissForSession()
            return
        }
        if (_laterProbe.value) return
        _laterProbe.value = true
        scope.launch {
            try {
                // Fail-open: a probe that cannot reach GitHub just skips —
                // a flaky connection must never lock the user out.
                if (currentVersionPublished()) {
                    dismissForSession()
                } else {
                    enterDiscontinued()
                }
            } finally {
                _laterProbe.value = false
            }
        }
    }

    /** The discontinued page's Update choice: the update page in forced mode. */
    fun showDiscontinuedUpdate() {
        if (_discontinued.value) _discontinuedUpdateVisible.value = true
    }

    /** Back from the forced update page to the discontinued choices. */
    fun backToDiscontinuedChoices() {
        _discontinuedUpdateVisible.value = false
    }

    /**
     * The forced page's escape hatch: re-run the probe. A false positive
     * (list fetch misparsed, a GitHub hiccup) heals itself here without
     * weakening the lock a real discontinued version needs.
     */
    fun recheckDiscontinued() {
        if (_laterProbe.value) return
        _laterProbe.value = true
        scope.launch {
            try {
                if (currentVersionPublished()) {
                    _discontinued.value = false
                    _discontinuedUpdateVisible.value = false
                }
            } finally {
                _laterProbe.value = false
            }
        }
    }

    /**
     * v0.3.14: is the installed version still published? One ladder-backed
     * fetch of the release list (the same one the rollback sheet uses).
     * Fail-open by design: an empty or unreachable list answers `true` — a
     * network hiccup must never force the discontinued page. Only a list that
     * confidently EXISTS without the installed version says `false`.
     */
    private suspend fun currentVersionPublished(): Boolean {
        val releases = (fetchAllReleases() as? RollbackCatalog.Loaded)?.releases
        if (releases.isNullOrEmpty()) return true
        // The Update choice needs a target even when the launch check itself
        // failed: the newest surviving release fills the gap.
        if (_available.value == null) _available.value = releases.firstOrNull()
        return releases.any { it.versionName == currentVersion }
    }

    /** Raises the forced page and silences every update announcement. */
    private fun enterDiscontinued() {
        _pageVisible.value = false
        _discontinuedUpdateVisible.value = false
        _discontinued.value = true
        UpdateNotifier.cancel(appContext)
    }

    // ------------------------------------------------------------------
    // 4 — the "Install unknown apps" grant flow
    // ------------------------------------------------------------------

    /** Opens the system "Allow from this source" screen for oneCR. */
    fun requestInstallPermission() {
        awaitingInstallGrant = true
        runCatching {
            appContext.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${appContext.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Android 8+ per-app grant; always true on this minSdk 26 app's floor. */
    fun canInstallApks(): Boolean = _canInstall.value

    /**
     * Called from [MainActivity.onResume]: when the user comes back from the
     * system screen with the grant in hand, the download they asked for
     * starts on its own — no second tap.
     */
    fun onAppResumed() {
        refreshInstallGrant()
        if (awaitingInstallGrant && canInstallApks()) {
            awaitingInstallGrant = false
            if (_download.value is DownloadState.Idle) {
                startDownload()
            } else if (_rollbackMethod.value == RollbackMethod.HELPER && !isHelperInstalled()) {
                // v0.3.13: the helper's installer was waiting on this grant —
                // opening it was interrupted by the permission screen, so
                // resume it the moment the grant lands.
                installHelperNow()
            }
        }
        // v0.3.13: the helper just came back installed after oneCR opened its
        // installer — hand the waiting APK over without a second tap.
        if (awaitingHelperInstall && isHelperInstalled()) {
            awaitingHelperInstall = false
            if (_download.value is DownloadState.Done &&
                _rollbackMethod.value == RollbackMethod.HELPER
            ) {
                handOffToHelper()
            }
        }
    }

    // ------------------------------------------------------------------
    // 5 — download + automatic install
    // ------------------------------------------------------------------

    fun downloadedFile(): File? = (_download.value as? DownloadState.Done)?.filePath?.let(::File)

    /**
     * Atomically claims the download slot unless one is already running
     * (v0.3.9's CAS, extracted so the rollback flow shares the guard).
     */
    private fun claimDownload(): Boolean {
        while (true) {
            val current = _download.value
            if (current is DownloadState.Running) return false
            if (_download.compareAndSet(current, DownloadState.Running(null, 0, null))) return true
        }
    }

    /**
     * The Update button, end to end: re-open the installer when the APK is
     * already on disk, ask for the "Install unknown apps" grant when missing,
     * and otherwise start the download. A finished rollback APK is relaunchable
     * the same way — the Done file is always the most recent download.
     */
    fun onUpdatePressed() {
        when {
            _download.value is DownloadState.Done -> launchInstaller()
            !canInstallApks() -> requestInstallPermission()
            else -> startDownload()
        }
    }

    fun startDownload() {
        val info = _available.value ?: return
        // The update flow takes over the download slot: a stale rollback
        // target from an earlier attempt must not keep claiming progress UI.
        clearRollbackState()
        if (claimDownload()) {
            scope.launch {
                downloadApk(info)
            }
        }
    }

    /** v0.3.12: one place forgets every piece of rollback state. */
    private fun clearRollbackState() {
        _rollbackTarget.value = null
        _rollbackBlocked.value = null
        _rollbackMethod.value = null
        rollbackDmId = null
        awaitingHelperInstall = false
        // v0.3.16: the bridge way and the backup lifeline ride along.
        _bridgeInstall.value = BridgeInstallState.Idle
        _backupState.value = RollbackDataBackup.BackupState.Idle
    }

    private suspend fun downloadApk(info: UpdateInfo, rollback: Boolean = false) {
        val target = File(updateDir(), "oneCR-v${info.versionName}.apk")
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                updateDir().mkdirs()
                // A stale half-download from an earlier attempt never survives.
                if (target.exists()) target.delete()
                val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    conn.instanceFollowRedirects = true
                    if (conn.responseCode !in 200..299) {
                        _download.value = DownloadState.Failed("HTTP ${conn.responseCode}")
                        return@runCatching false
                    }
                    val total = conn.contentLengthLong.takeIf { it > 0 }
                    conn.inputStream.use { input ->
                        target.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var read: Int
                            var seen = 0L
                            var lastTick = 0L
                            while (input.read(buf).also { read = it } >= 0) {
                                if (read == 0) continue
                                // v0.3.10: a cancelled scope must stop the copy —
                                // the loop has no suspension point, so without this
                                // check the download kept streaming the whole APK
                                // even after the coroutine was cancelled.
                                coroutineContext.ensureActive()
                                out.write(buf, 0, read)
                                seen += read
                                // Throttle progress updates to ~4/s — the UI
                                // does not need every 64 KiB.
                                val now = System.nanoTime()
                                if (now - lastTick > 250_000_000L) {
                                    lastTick = now
                                    _download.value = DownloadState.Running(info.versionName, seen, total)
                                }
                            }
                            out.flush()
                        }
                    }
                    if (target.length() == 0L) {
                        _download.value = DownloadState.Failed("empty download")
                        return@runCatching false
                    }
                    true
                } finally {
                    conn.disconnect()
                }
            }.getOrElse { e ->
                // Cancellation is not a download failure: rethrow so scope
                // teardown stays prompt and cooperative.
                if (e is CancellationException) throw e
                _download.value = DownloadState.Failed(e.message ?: "download failed")
                false
            }
        }
        if (ok) {
            _download.value = DownloadState.Done(target.absolutePath)
            // v0.3.12: a rollback APK must pass the pre-flight before the
            // installer is handed a file it may refuse (the v0.3.11 "App not
            // installed" dead end). Updates are always newer — install away.
            if (rollback) {
                // Legacy in-app fallback (system DownloadManager refused):
                // the APK sits in filesDir, which the uninstall deletes. The
                // helper way still works from here — the hand-off grant is
                // valid while oneCR is alive to serve the URI. Manual keeps
                // the v0.3.12 pre-flight. v0.3.16: the bridge way stages the
                // file into public Downloads first (shell cannot read
                // filesDir), and the uninstall-first ways take the data
                // backup before anything destructive can happen.
                when (_rollbackMethod.value) {
                    RollbackMethod.BRIDGE -> startBridgeRollbackInstall(info, staged = false)
                    RollbackMethod.HELPER -> {
                        ensureRollbackBackup(info)
                        handOffToHelper()
                    }
                    else -> {
                        ensureRollbackBackup(info)
                        val block = rollbackInstallBlock(target, info, apkInDownloads = false)
                        if (block != null) {
                            _rollbackBlocked.value = block
                        } else {
                            launchInstaller()
                        }
                    }
                }
            } else {
                launchInstaller()
            }
        }
    }

    /** Hands the finished APK to the system installer — the "run it" step. */
    fun launchInstaller() {
        // v0.3.12: a rollback APK that arrived through DownloadManager is
        // installed from the system's own download URI — FileProvider has no
        // path configured for the public Downloads folder, and doesn't need
        // one (the DownloadProvider grant carries the read permission).
        if (rollbackDmId != null && _rollbackTarget.value != null) {
            launchRollbackInstaller()
            return
        }
        val apk = downloadedFile() ?: return
        runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apk,
            )
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            _download.value = DownloadState.Failed("cannot open installer")
        }
    }

    fun retryDownload() {
        _download.value = DownloadState.Idle
        startDownload()
    }

    // ------------------------------------------------------------------
    // 7 — rollback (v0.3.11)
    // ------------------------------------------------------------------

    /**
     * Loads every published release for the Settings rollback sheet. One
     * request against the REST list (up to 100 releases), falling through to
     * the quota-free ATOM feed and the plain releases page when the API is
     * rate-limited — the same degradation ladder the update check uses.
     * Cached: a sheet re-open reuses the list until [force] asks for a refresh.
     */
    fun loadReleases(force: Boolean = false) {
        if (releasesInFlight) return
        val existing = _rollbackCatalog.value
        if (!force && existing is RollbackCatalog.Loaded) return
        if (existing is RollbackCatalog.Loading) return
        releasesInFlight = true
        _rollbackCatalog.value = RollbackCatalog.Loading
        scope.launch {
            try {
                _rollbackCatalog.value = fetchAllReleases()
            } finally {
                releasesInFlight = false
            }
        }
    }

    private suspend fun fetchAllReleases(): RollbackCatalog = withContext(Dispatchers.IO) {
        var sawAnswer = false
        val tracked: suspend (String) -> String? = { url ->
            runCatching { fetch(url) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
                ?.also { sawAnswer = true }
        }
        val fromApi = tracked(GithubReleases.ALL_LIST_URL)
            ?.let { GithubReleases.parseAll(it) }
            .orEmpty()
        val releases = if (fromApi.isNotEmpty()) fromApi else GithubReleases.allViaWeb(tracked)
        when {
            releases.isNotEmpty() -> RollbackCatalog.Loaded(releases)
            sawAnswer -> RollbackCatalog.Failed(noAnswer = false)
            else -> RollbackCatalog.Failed(noAnswer = true)
        }
    }

    /**
     * Downloads the confirmed release through the SYSTEM DownloadManager
     * (v0.3.12) into the public Downloads folder, then routes the finished
     * APK by the way the user picked (v0.3.13; v0.3.14 drops DIRECT):
     *
     *   - HELPER: handed to the oneCR Rollback Helper, which uninstalls
     *     oneCR and then opens the installer itself (auto-installing the
     *     helper first when it is missing).
     *   - MANUAL / null: the v0.3.12 flow — pre-flight, and a blocked
     *     install raises [rollbackBlocked] for the sheet's guided card.
     *     A null method also covers same-or-newer targets, which the
     *     pre-flight lets straight through to the installer.
     *
     * Why DownloadManager: the APK must outlive oneCR's own uninstall (the
     * rollback's one irreversible step), and the system download
     * notification — titled "oneCR v<x>" — is still on screen after that
     * uninstall, one tap away from installing the chosen version.
     * [claimDownload] still keeps a rollback and an update from racing.
     */
    fun beginRollback(info: UpdateInfo, method: RollbackMethod? = null) {
        // A running download owns the slot — a second confirmation tap (or a
        // different version picked mid-download) must not hijack it.
        if (_download.value is DownloadState.Running) return
        _rollbackTarget.value = info
        _rollbackBlocked.value = null
        _rollbackMethod.value = method
        if (claimDownload()) {
            scope.launch {
                runRollbackDownload(info)
            }
        }
    }

    /** Retries the failed rollback download with the same target release. */
    fun retryRollback() {
        val target = _rollbackTarget.value ?: return
        if (_download.value is DownloadState.Running) return
        _rollbackBlocked.value = null
        _download.value = DownloadState.Idle
        if (claimDownload()) {
            scope.launch {
                runRollbackDownload(target)
            }
        }
    }

    /**
     * The rollback's guided uninstall: Android blocks a straight downgrade,
     * so the sheet's blocked card sends the user here. The system asks for
     * its own confirmation; the moment it finishes, oneCR's process dies
     * with the package — and the download notification (and the APK in
     * Downloads) is what carries the user the last mile.
     */
    fun uninstallCurrentVersion() {
        runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:${appContext.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    // ------------------------------------------------------------------
    // v0.3.16 — the bridge way, the data lifeline and the safer uninstall
    // ------------------------------------------------------------------

    /**
     * The chooser shows the BRIDGE way only when a shell bridge could exist
     * at all. A per-call probe inside [startBridgeRollbackInstall] catches a
     * bridge that died between the chooser and the install.
     */
    val bridgeAvailable: Boolean get() = runPrivilegedShell != null

    /** True when installing [info] means replacing a NEWER build — an uninstall-first rollback. */
    private fun isOlderTarget(info: UpdateInfo): Boolean =
        info.versionName != currentVersion && !GithubReleases.isNewer(currentVersion, info.versionName)

    /**
     * The rollback data lifeline: archive everything oneCR stores into the
     * public Downloads folder BEFORE an uninstall can delete it. Only the
     * uninstall-first ways (helper, manual) need it — the bridge downgrades
     * in place and Android keeps the data by itself. Failures surface in
     * [backupState] and never block the flow: the destructive step stays
     * user-confirmed and the user can still copy things out by hand.
     */
    private fun ensureRollbackBackup(info: UpdateInfo) {
        if (!isOlderTarget(info)) return
        when (_backupState.value) {
            is RollbackDataBackup.BackupState.Creating,
            is RollbackDataBackup.BackupState.Done,
            -> return
            else -> Unit
        }
        _backupState.value = RollbackDataBackup.BackupState.Creating
        scope.launch {
            val result = RollbackDataBackup.createBackup(appContext, currentVersion)
            _backupState.value = result.fold(
                onSuccess = { RollbackDataBackup.BackupState.Done(it) },
                onFailure = {
                    RollbackDataBackup.BackupState.Failed(
                        it.message ?: "backup failed",
                    )
                },
            )
        }
    }

    /**
     * The BRIDGE way, end to end. [staged] marks the APK already sitting in
     * the public Downloads folder (the system DownloadManager path); the
     * legacy in-app fallback instead copies it out of filesDir first — the
     * shell user cannot read oneCR's private storage, Downloads it can.
     *
     * The install command is the whole trick: `pm install -r -d` runs as
     * UID 2000 through the bridge, and `-d` is the one flag Android reserves
     * for exactly this — an in-place DOWNGRADE that replaces the APK while
     * keeping the data directory, i.e. rollback with update semantics.
     */
    private fun startBridgeRollbackInstall(info: UpdateInfo, staged: Boolean) {
        if (runPrivilegedShell == null) {
            _bridgeInstall.value = BridgeInstallState.Failed("no privilege bridge is configured")
            return
        }
        _bridgeInstall.value = BridgeInstallState.Installing
        scope.launch {
            val path = if (staged) {
                val apk = publicRollbackApk(info)
                if (!apk.exists() || apk.length() == 0L) {
                    _bridgeInstall.value = BridgeInstallState.Failed("the downloaded APK went missing")
                    return@launch
                }
                "/storage/emulated/0/Download/${apk.name}"
            } else {
                stageApkForShell(info)
            }
            if (path == null) {
                _bridgeInstall.value = BridgeInstallState.Failed("could not stage the APK for the bridge")
                return@launch
            }
            val result = runPrivilegedShell("pm install -r -d \"$path\"")
            val output = result.combinedOutput.trim()
            if (result.ok && output.contains("Success")) {
                _bridgeInstall.value = BridgeInstallState.Done
                // Android kills and restarts the process the moment the
                // replace lands; the sheet shows the good news until then.
            } else {
                _bridgeInstall.value = BridgeInstallState.Failed(
                    output.lineSequence().firstOrNull { it.isNotBlank() }
                        ?.take(180) ?: "the bridge could not install the APK",
                )
            }
        }
    }

    /**
     * Copies the in-app-fallback APK (filesDir) into public Downloads so the
     * shell bridge can read it. Returns the /storage path, or null when the
     * copy cannot be made (scoped-storage refusal, DownloadManager missing).
     */
    private suspend fun stageApkForShell(info: UpdateInfo): String? = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(updateDir(), "oneCR-v${info.versionName}.apk")
            if (!source.exists() || source.length() == 0L) return@runCatching null
            val name = "oneCR-v${info.versionName}.apk"
            if (Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                    put(
                        android.provider.MediaStore.Downloads.MIME_TYPE,
                        "application/vnd.android.package-archive",
                    )
                    put(
                        android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS,
                    )
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = appContext.contentResolver
                val uri = resolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values,
                ) ?: return@runCatching null
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        source.inputStream().use { it.copyTo(out, 64 * 1024) }
                    } ?: return@runCatching null
                    val done = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS,
                )
                if (!downloads.isDirectory && !downloads.mkdirs()) return@runCatching null
                File(downloads, name).outputStream().use { out ->
                    source.inputStream().use { it.copyTo(out, 64 * 1024) }
                }
            }
            "/storage/emulated/0/Download/$name"
        }.getOrNull()
    }

    /**
     * v0.3.16: the rollback sheet's "Uninstall & continue" now guarantees the
     * data backup happened (or honestly failed) BEFORE the destructive step
     * opens — the Danger-zone uninstaller keeps its wipe-everything contract
     * and stays on [uninstallCurrentVersion] untouched.
     */
    fun uninstallForRollback() {
        scope.launch {
            when (_backupState.value) {
                is RollbackDataBackup.BackupState.Creating -> {
                    // The backup is mid-flight — let it land first. It was
                    // started by the same flow that led here.
                    while (_backupState.value is RollbackDataBackup.BackupState.Creating) {
                        kotlinx.coroutines.delay(200)
                    }
                }
                RollbackDataBackup.BackupState.Idle -> ensureRollbackBackupNow()
                else -> Unit
            }
            uninstallCurrentVersion()
        }
    }

    /** The blocking twin of [ensureRollbackBackup] for the uninstall gate. */
    private suspend fun ensureRollbackBackupNow() {
        if (_rollbackTarget.value == null) return
        _backupState.value = RollbackDataBackup.BackupState.Creating
        val result = RollbackDataBackup.createBackup(appContext, currentVersion)
        _backupState.value = result.fold(
            onSuccess = { RollbackDataBackup.BackupState.Done(it) },
            onFailure = { RollbackDataBackup.BackupState.Failed(it.message ?: "backup failed") },
        )
    }

    // ------------------------------------------------------------------
    // v0.3.13 — the rollback ways
    // ------------------------------------------------------------------

    /** v0.3.13: is the oneCR Rollback Helper installed on this device? */
    fun isHelperInstalled(): Boolean = runCatching {
        appContext.packageManager.getPackageInfo(HELPER_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /**
     * The helper way, step by step. When the helper is missing, its bundled
     * APK is offered to the installer first (the user taps Install; the next
     * resume hands off automatically). When it is present, the APK URI rides
     * to the helper with a read grant — valid right now, while oneCR is
     * alive to serve it — and the helper copies the APK into its own storage
     * before anything is uninstalled.
     */
    fun handOffToHelper() {
        val target = _rollbackTarget.value ?: return
        if (!isHelperInstalled()) {
            installHelperNow()
            return
        }
        val uri = rollbackApkUri()
        if (uri == null) {
            _download.value = DownloadState.Failed("rollback APK unavailable for the helper")
            return
        }
        val ok = runCatching {
            appContext.startActivity(
                Intent()
                    .setClassName(HELPER_PACKAGE, "$HELPER_PACKAGE.MainActivity")
                    .putExtra(HELPER_EXTRA_VERSION, target.versionName)
                    .putExtra(HELPER_EXTRA_APK_URI, uri.toString())
                    .setClipDataAndGrant(uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
        if (!ok) {
            _download.value = DownloadState.Failed("could not open the rollback helper")
        }
    }

    /**
     * Installs the bundled helper APK (assets/oneCR-rollback-helper.apk)
     * through the same content-URI installer hand-off the update flow uses.
     * One-time setup: afterwards the helper stays installed for every
     * future rollback.
     */
    fun installHelperNow() {
        if (!canInstallApks()) {
            awaitingInstallGrant = true
            runCatching {
                appContext.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${appContext.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        awaitingHelperInstall = true
        scope.launch {
            val apk = withContext(Dispatchers.IO) {
                runCatching {
                    updateDir().mkdirs()
                    val out = File(updateDir(), HELPER_ASSET_NAME)
                    appContext.assets.open(HELPER_ASSET_PATH).use { input ->
                        out.outputStream().use { output -> input.copyTo(output) }
                    }
                    out
                }.getOrNull()
            }
            if (apk == null || apk.length() == 0L) {
                _download.value = DownloadState.Failed("helper APK missing from this build")
                return@launch
            }
            val uri = runCatching {
                FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", apk)
            }.getOrNull()
            if (uri == null) {
                _download.value = DownloadState.Failed("cannot share the helper APK")
                return@launch
            }
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, APK_MIME)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                _download.value = DownloadState.Failed("could not open the helper installer")
            }
        }
    }

    /**
     * One tap on the blocked card: drop the manual route and switch to the
     * helper way with the same already-downloaded APK.
     */
    fun switchToHelperRoute() {
        if (_rollbackTarget.value == null) return
        _rollbackBlocked.value = null
        _rollbackMethod.value = RollbackMethod.HELPER
        handOffToHelper()
    }

    /** Opens the system Downloads list (the manual way's last mile). */
    fun openDownloads() {
        runCatching {
            appContext.startActivity(
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Where the helper reads the rollback APK from: the system download's
     * own URI (the DownloadProvider is a system service — the grant it
     * carries stays valid even after oneCR's uninstall), falling back to
     * oneCR's FileProvider for the legacy in-app download path.
     */
    private fun rollbackApkUri(): Uri? {
        val id = rollbackDmId
        if (id != null) {
            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            val dmUri = dm?.let { runCatching { it.getUriForDownloadedFile(id) }.getOrNull() }
            if (dmUri != null) return dmUri
        }
        val apk = downloadedFile() ?: return null
        return runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", apk)
        }.getOrNull()
    }

    /**
     * ClipData + grant flags: FLAG_GRANT_READ_URI_PERMISSION only covers the
     * intent's data AND clip URIs together — putting the APK URI in ClipData
     * is what actually hands the helper read access to it.
     */
    private fun Intent.setClipDataAndGrant(uri: Uri): Intent = apply {
        clipData = ClipData(
            ClipDescription("oneCR rollback APK", arrayOf(APK_MIME)),
            ClipData.Item(uri),
        )
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Opens the system installer for the finished DownloadManager APK. */
    fun launchRollbackInstaller() {
        val id = rollbackDmId ?: return
        val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        val uri = runCatching { dm.getUriForDownloadedFile(id) }.getOrNull() ?: return
        runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            _download.value = DownloadState.Failed("cannot open installer")
        }
    }

    /**
     * One rollback attempt, end to end: enqueue the system download, mirror
     * its progress into [download] (the sheet's bar), then pre-flight the
     * finished APK. Falls back to the legacy in-app pipeline when the system
     * download cannot be started (Android 8/9 without the storage grant,
     * DownloadManager disabled by the ROM) — the pre-flight still runs there.
     */
    private suspend fun runRollbackDownload(info: UpdateInfo) {
        // A stale system-download id from an earlier target must not route
        // the legacy fallback's installer hand-off at the old DM entry.
        rollbackDmId = null
        val id = enqueueSystemDownload(info)
        if (id != null) {
            rollbackDmId = id
            watchSystemDownload(id, info)
            val apk = publicRollbackApk(info)
            if (apk.exists() && apk.length() > 0L) {
                _download.value = DownloadState.Done(apk.absolutePath)
                when (_rollbackMethod.value) {
                    // v0.3.16: the bridge runs the in-place downgrade itself —
                    // no uninstall, no helper, data untouched.
                    RollbackMethod.BRIDGE -> startBridgeRollbackInstall(info, staged = true)

                    // The helper owns the whole dance from here — but the data
                    // backup rides along first (v0.3.16): the archive lands in
                    // Downloads while oneCR is still alive to write it.
                    RollbackMethod.HELPER -> {
                        ensureRollbackBackup(info)
                        handOffToHelper()
                    }

                    // Manual (and the no-choice forward/same-version path):
                    // pre-flight, guided card when Android would refuse. A
                    // newer target sails through — an Update picked from the
                    // list installs in place, no uninstall needed.
                    else -> {
                        ensureRollbackBackup(info)
                        val block = rollbackInstallBlock(apk, info, apkInDownloads = true)
                        if (block != null) {
                            _rollbackBlocked.value = block
                        } else {
                            launchRollbackInstaller()
                        }
                    }
                }
            } else {
                _download.value = DownloadState.Failed("download did not complete")
            }
        } else {
            downloadApk(info, rollback = true)
        }
    }

    /** Where the system downloader puts the rollback APK — by construction. */
    @Suppress("DEPRECATION")
    private fun publicRollbackApk(info: UpdateInfo): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "oneCR-v${info.versionName}.apk",
        )

    /**
     * Hands the rollback to the system DownloadManager: public Downloads
     * destination, notification titled "oneCR v<x>" that survives the app's
     * own uninstall. Returns the download id, or null when the ROM refuses
     * (the legacy in-app pipeline takes over then).
     */
    private suspend fun enqueueSystemDownload(info: UpdateInfo): Long? =
        withContext(Dispatchers.IO) {
            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return@withContext null
            val request = runCatching {
                DownloadManager.Request(Uri.parse(info.apkUrl))
                    .setTitle("oneCR v${info.versionName}")
                    .setDescription("Rollback APK from GitHub")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        "oneCR-v${info.versionName}.apk",
                    )
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(true)
            }.getOrNull() ?: return@withContext null
            runCatching { dm.enqueue(request) }.getOrNull()
        }

    /**
     * Mirrors the system download into [download] by polling — DownloadManager
     * offers no progress callback, and 500 ms reads the sheet's bar just as
     * smoothly as the in-app streamer's 250 ms ticks. Returns when the
     * download reaches a terminal state (success or failure). Provider
     * queries stay on the IO dispatcher.
     */
    private suspend fun watchSystemDownload(id: Long, info: UpdateInfo) =
        withContext(Dispatchers.IO) {
            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return@withContext
            while (true) {
                val terminal = runCatching {
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use true
                        when (cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                            DownloadManager.STATUS_SUCCESSFUL -> true

                            DownloadManager.STATUS_FAILED -> {
                                val reason = cursor.getInt(
                                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON),
                                )
                                _download.value = DownloadState.Failed("download error $reason")
                                true
                            }

                            else -> {
                                val soFar = cursor.getLong(
                                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                                )
                                val total = cursor.getLong(
                                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                                )
                                _download.value = DownloadState.Running(
                                    info.versionName,
                                    soFar,
                                    total.takeIf { it > 0 },
                                )
                                false
                            }
                        }
                    } ?: true
                }.getOrDefault(true)
                if (terminal) break
                delay(500)
            }
        }

    /**
     * v0.3.12's pre-flight: decides whether the system installer will accept
     * this APK over the running build BEFORE it is handed over — Android
     * rejects an older versionCode (INSTALL_FAILED_VERSION_DOWNGRADE) and a
     * different signing key (INSTALL_FAILED_UPDATE_INCOMPATIBLE), both shown
     * to the user as a bare "App not installed". Never blocks on a parse
     * failure: when the archive cannot be read, the version NAMES decide.
     */
    private suspend fun rollbackInstallBlock(
        apk: File,
        target: UpdateInfo,
        apkInDownloads: Boolean,
    ): RollbackBlocked? = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val installed = runCatching { pm.getPackageInfo(appContext.packageName, flags) }.getOrNull()
        val archive = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, flags)
        }.getOrNull()

        val downgrade = if (installed != null && archive != null) {
            versionCodeOf(archive) < versionCodeOf(installed)
        } else {
            // Archive unreadable: trust the names the catalog reported.
            target.versionName != currentVersion && !GithubReleases.isNewer(currentVersion, target.versionName)
        }

        if (downgrade) {
            return@withContext RollbackBlocked(target.versionName, RollbackBlockReason.DOWNGRADE, apkInDownloads)
        }

        val archiveSignatures = signaturesOf(archive)
        val installedSignatures = signaturesOf(installed)
        if (archiveSignatures.isNotEmpty() && installedSignatures.isNotEmpty() &&
            archiveSignatures.toSet().intersect(installedSignatures.toSet()).isEmpty()
        ) {
            return@withContext RollbackBlocked(target.versionName, RollbackBlockReason.SIGNATURE, apkInDownloads)
        }
        null
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun signaturesOf(info: PackageInfo?): List<Signature> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info?.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info?.signatures?.toList().orEmpty()
        }

    private fun updateDir(): File = File(appContext.filesDir, "updates")

    companion object {
        /** PendingIntent that opens MainActivity on the update page. */
        fun showUpdatePageIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                REQUEST_SHOW_PAGE,
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_SHOW_UPDATE_PAGE, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        const val EXTRA_SHOW_UPDATE_PAGE = "com.lmalakar.onecr.extra.SHOW_UPDATE_PAGE"
        private const val REQUEST_SHOW_PAGE = 40_01

        /** How long the "You're on the latest version" line stays visible. */
        private const val MANUAL_CHECK_RESULT_MS = 5_000L

        // ---- v0.3.14: reminder suppression + the discontinued probe ----

        /** Preferences file the "Do not remind me again" choice persists in. */
        private const val PREFS_NAME = "update_prefs"

        /** True when update announcements are suppressed for this version. */
        private const val KEY_SUPPRESS = "suppress_update_reminders"

        /** Which installed version the suppression belongs to. */
        private const val KEY_VERSION = "suppression_version"

        // ---- v0.3.13: the rollback helper -------------------------------

        /** The second app that performs the uninstall-and-reinstall dance. */
        const val HELPER_PACKAGE = "com.lmalakar.onecr.rollbackhelper"

        /** Where the helper APK rides inside oneCR's own APK. */
        const val HELPER_ASSET_PATH = "oneCR-rollback-helper.apk"

        /** Its name once extracted into oneCR's updates directory. */
        private const val HELPER_ASSET_NAME = "oneCR-rollback-helper.apk"

        /** oneCR → helper extras (mirrored by MainActivity's constants). */
        const val HELPER_EXTRA_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.VERSION"
        const val HELPER_EXTRA_APK_URI = "com.lmalakar.onecr.rollbackhelper.extra.APK_URI"

        private const val APK_MIME = "application/vnd.android.package-archive"
    }
}
