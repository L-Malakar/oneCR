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
import com.lmalakar.onecr.privilege.api.PrivilegeHealth
import com.lmalakar.onecr.privilege.api.PrivilegeMode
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

    /**
     * v0.3.21: the IN_PLACE rollback's one privileged step — the shell bridge
     * is running `pm install -r -d` against the downloaded APK. No bytes are
     * moving; the bar is a status line, and success ends with the process
     * being replaced by the older build (data untouched).
     */
    data class InstallingInPlace(val versionName: String) : DownloadState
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
 * v0.3.17 removed the BRIDGE way at the user's request; v0.3.21 brings the
 * in-place shell downgrade BACK (as IN_PLACE, the RECOMMENDED way whenever
 * a privilege bridge is live) — v0.3.20's helper dance proved the point it
 * makes: a backup that is restored into a pre-v0.3.17 build has no reader
 * there, and an uninstall-first rollback can never be "like an update".
 * The in-place way IS an update, backwards: no uninstall, no data move,
 * nothing to restore — the exact experience the user asked for in v0.3.20
 * item 5, now for EVERY old version, v0.3.7 included.
 */
enum class RollbackMethod {

    /**
     * v0.3.21 — the shell bridge runs `pm install -r -d` on the downloaded
     * APK: Android replaces the package IN PLACE (the same dance as an
     * update, backwards) and the data directory is never touched. No
     * uninstall, no helper, no restore — works with ANY older release,
     * including ones that predate the restore system entirely. Offered
     * only while a bridge is healthy ([inPlaceDowngradeAvailable]).
     */
    IN_PLACE,

    /**
     * The bundled oneCR Rollback Helper app does the dance: oneCR hands it
     * the downloaded APK and the data backup, the helper copies both into
     * its own storage, waits for the user's uninstall confirmation, then —
     * still alive — opens the installer for the old version by itself and
     * finally hands the data backup back for the automatic restore.
     * v0.3.21: the APK is downloaded into oneCR's PRIVATE storage for this
     * way — the helper is the courier, so nothing lands in the public
     * Downloads folder (and no stale download notification outlives the
     * dance — the "App not found" tap the user reported).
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
     * v0.3.21: the live privilege bridge, as a lambda so the coordinator
     * never holds a provider — whichever mode is active when the rollback
     * fires answers. Returns null when no bridge is healthy; the in-place
     * way is offered only while this can succeed.
     */
    private val privilegedShell: (suspend (command: String) -> ShellCommandResult?)? = null,

    /**
     * v0.3.21: the bridge health snapshot the chooser gates on — wired from
     * AppContainer to the monitor's cached [PrivilegeHealth], null when no
     * monitor is live. Cheap to read, never a round-trip.
     */
    private val shellHealth: () -> PrivilegeHealth? = { null },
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
     * v0.3.21: whether the IN_PLACE way can be offered right now — a shell
     * bridge is healthy AND this OS/mode combination can run `pm install -r
     * -d` as shell. The sheet reads it to decide whether the chooser leads
     * with "In place — keeps everything"; a probe re-runs on every resume,
     * so a bridge that died mid-session is never offered.
     */
    private val _inPlaceDowngradeAvailable = MutableStateFlow(false)
    val inPlaceDowngradeAvailable: StateFlow<Boolean> = _inPlaceDowngradeAvailable.asStateFlow()

    /**
     * v0.3.13: whether the oneCR Rollback Helper app is installed — the
     * sheet's helper-way cards read it. Refreshed on resume.
     */
    private val _helperInstalled = MutableStateFlow(false)
    val helperInstalled: StateFlow<Boolean> = _helperInstalled.asStateFlow()

    // ---- v0.3.16/17: the data lifeline --------------------------------------

    /**
     * v0.3.20: true when the user EXPLICITLY chose "roll back without a
     * data backup" and confirmed the data-loss warning — the lifeline gate
     * steps aside for this one rollback, and nothing else changes.
     */
    private var skipRollbackBackup: Boolean = false

    private val _backupState = MutableStateFlow<RollbackDataBackup.BackupState>(
        RollbackDataBackup.BackupState.Idle,
    )
    /**
     * v0.3.17: the data lifeline — EVERY rollback way archives the app's
     * data BEFORE anything is deleted, and the destructive steps are gated
     * on the backup actually landing ([awaitRollbackBackup]). A failed
     * backup STOPS the rollback instead of risking the user's data.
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

    /**
     * v0.3.17: the same suppression as observable state — the Settings
     * "Auto Remind" toggle reads THIS (a plain getter read during
     * composition would go stale the moment the update page's checkbox
     * changed the pref).
     */
    private val _remindersSuppressedState =
        MutableStateFlow(prefs.getBoolean(KEY_SUPPRESS, false))
    val remindersSuppressedState: StateFlow<Boolean> =
        _remindersSuppressedState.asStateFlow()

    /** Re-reads the grant state; called on resume and after the request. */
    fun refreshInstallGrant() {
        _canInstall.value = runCatching { appContext.packageManager.canRequestPackageInstalls() }
            .getOrDefault(false)
    }

    /** v0.3.13: re-checks whether the rollback helper is installed. */
    fun refreshHelperInstalled() {
        _helperInstalled.value = isHelperInstalled()
    }

    /**
     * v0.3.21: re-probes whether the in-place downgrade can run right now —
     * called on every app resume (next to the helper check) so a bridge that
     * came up or died between taps never leaves the chooser stale. The read
     * is the monitor's CACHED health (no live shell round-trip on the main
     * thread); the monitor re-pings on its own schedule.
     */
    fun refreshInPlaceDowngrade() {
        val health = shellHealth() ?: run {
            _inPlaceDowngradeAvailable.value = false
            return
        }
        _inPlaceDowngradeAvailable.value = health.isOk && when (health.mode) {
            // Embedded ADB exists only from Android 11 (wireless debugging);
            // Shizuku lends the same shell (UID 2000) from Android 8 up. Both
            // run `pm install -r -d` unchanged.
            PrivilegeMode.EMBEDDED_ADB -> Build.VERSION.SDK_INT >= 30
            PrivilegeMode.SHIZUKU -> Build.VERSION.SDK_INT >= 26
        }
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
        _remindersSuppressedState.value = prefs.getBoolean(KEY_SUPPRESS, false)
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
        // v0.3.17: the update-available page NEVER opens for a version the
        // user already has. The checker only emits Available for strictly
        // newer releases, but the discontinued probe's gap-fill (and any
        // future caller) could hand a stale or equal target here — the page
        // would then announce an "update" to the running build. Guarded at
        // the single write: a non-newer info clears the slot and stays quiet.
        if (!GithubReleases.isNewer(currentVersion, info.versionName)) {
            _available.value = null
            _pageVisible.value = false
            return
        }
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
            _remindersSuppressedState.value = true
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
     * v0.3.17: the Settings → Version "Auto Remind" toggle. Ticking the
     * update page's "Do not remind me again" writes the suppression; this
     * is the way back — the toggle writes the SAME pref, scoped to the
     * installed version like the checkbox always was. Turning it on clears
     * the suppression immediately, so the next launch check announces
     * updates again.
     */
    fun setRemindersSuppressed(suppressed: Boolean) {
        prefs.edit()
            .putBoolean(KEY_SUPPRESS, suppressed)
            .putString(KEY_VERSION, currentVersion)
            .apply()
        _remindersSuppressedState.value = suppressed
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
        // failed — but only a genuinely NEWER one. v0.3.17: filling the slot
        // with whatever release is newest could put the CURRENT (or an older)
        // version on the update page; a non-newer target is simply not set.
        if (_available.value == null) {
            releases.firstOrNull()
                ?.takeIf { GithubReleases.isNewer(currentVersion, it.versionName) }
                ?.let { _available.value = it }
        }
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
            if (current is DownloadState.InstallingInPlace) return false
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
        // v0.3.16: the backup lifeline rides along.
        _backupState.value = RollbackDataBackup.BackupState.Idle
        // v0.3.20: a fresh rollback starts with the backup gate ARMED again —
        // the previous attempt's "skip" choice never leaks into this one.
        skipRollbackBackup = false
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
                // the v0.3.12 pre-flight. v0.3.17: EVERY way takes the data
                // backup first — and the destructive steps wait for it to
                // actually land; a failed backup stops the rollback.
                // v0.3.21: the in-place way stages the private APK into
                // public Downloads first — the shell bridge can only read
                // /sdcard/Download, never oneCR's private storage.
                awaitRollbackBackupThen(
                    onReady = {
                        when (_rollbackMethod.value) {
                            RollbackMethod.HELPER -> handOffToHelper()
                            RollbackMethod.IN_PLACE -> {
                                val staged = stageApkForShell(info)
                                if (staged != null) {
                                    installInPlace(File(staged))
                                } else {
                                    _download.value = DownloadState.Failed(
                                        "could not stage the APK where the shell bridge can " +
                                            "read it — retry (DownloadManager path) or use the helper way",
                                    )
                                }
                            }
                            else -> {
                                val block = rollbackInstallBlock(target, info, apkInDownloads = false)
                                if (block != null) {
                                    _rollbackBlocked.value = block
                                } else {
                                    courierDataBackupToHelper()
                                    launchInstaller()
                                }
                            }
                        }
                    },
                    requireBackup = _rollbackMethod.value != RollbackMethod.IN_PLACE,
                )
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
     * Downloads the confirmed release, then routes the finished APK by the
     * way the user picked (v0.3.13; v0.3.14 drops DIRECT; v0.3.21 adds
     * IN_PLACE):
     *
     *   - IN_PLACE: the shell bridge runs `pm install -r -d` — the in-place
     *     downgrade; data never moves. Offered only while a bridge is live.
     *   - HELPER: handed to the oneCR Rollback Helper, which uninstalls
     *     oneCR and then opens the installer itself (auto-installing the
     *     helper first when it is missing). The APK downloads into oneCR's
     *     PRIVATE storage for this way (v0.3.21) — the helper is the
     *     courier, the public Downloads folder stays clean.
     *   - MANUAL / null: the v0.3.12 flow — the APK lands in the public
     *     Downloads folder (it must outlive the uninstall), pre-flight, and
     *     a blocked install raises [rollbackBlocked] for the sheet's guided
     *     card. A null method also covers same-or-newer targets, which the
     *     pre-flight lets straight through to the installer.
     *
     * [claimDownload] still keeps a rollback and an update from racing.
     */
    fun beginRollback(info: UpdateInfo, method: RollbackMethod? = null, skipBackup: Boolean = false) {
        // A running download (or an in-flight shell install) owns the slot —
        // a second confirmation tap (or a different version picked
        // mid-download) must not hijack it.
        if (_download.value is DownloadState.Running) return
        if (_download.value is DownloadState.InstallingInPlace) return
        // v0.3.21: a stale IN_PLACE choice (the bridge died since the chooser
        // opened) falls back to the helper dance instead of failing later.
        val resolved = if (method == RollbackMethod.IN_PLACE && !_inPlaceDowngradeAvailable.value) {
            RollbackMethod.HELPER
        } else {
            method
        }
        _rollbackTarget.value = info
        _rollbackBlocked.value = null
        _rollbackMethod.value = resolved
        // v0.3.20: the user's no-backup decision (warning already confirmed)
        // rides with THIS rollback only — [clearRollbackState] re-arms the
        // gate for the next attempt.
        skipRollbackBackup = skipBackup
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
        if (_download.value is DownloadState.InstallingInPlace) return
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
    // v0.3.17 — the data lifeline and the safer uninstall
    // ------------------------------------------------------------------

    /** True when installing [info] means replacing a NEWER build — an uninstall-first rollback. */
    private fun isOlderTarget(info: UpdateInfo): Boolean =
        info.versionName != currentVersion && !GithubReleases.isNewer(currentVersion, info.versionName)

    /**
     * The rollback data lifeline, v0.3.17 shape: archive everything oneCR
     * stores into the public Downloads folder AND the private staging copy
     * the helper couriers — BEFORE anything destructive can happen. Every
     * rollback way runs through here; the destructive steps wait for the
     * backup to land via [awaitRollbackBackupThen]. When the backup FAILS
     * the rollback STOPS (the sheet shows the red failure card): the user
     * asked for a rollback that can never cost their recordings, so a
     * backup-less rollback no longer proceeds.
     *
     * v0.3.21: the IN_PLACE way passes [requireBackup] = false — nothing is
     * deleted there, so the archive is QUIET INSURANCE: it is still created
     * (belt-and-suspenders for the "old code reads newer data files" corner)
     * but a failure never stops a rollback that cannot lose data. The gate
     * also re-arms itself: a previous attempt's Failed state does not block
     * the next one (it used to read Done-only and silently skip the backup).
     */
    private fun awaitRollbackBackupThen(
        onReady: suspend () -> Unit,
        requireBackup: Boolean = true,
    ) {
        val target = _rollbackTarget.value
        if (target == null || !isOlderTarget(target)) {
            // A forward/same-version install deletes nothing — no backup gate.
            scope.launch { onReady() }
            return
        }
        // v0.3.20: the user explicitly chose and confirmed a backup-less
        // rollback. Step aside — no archive is created, nothing waits, and
        // the sheet shows the Skipped warning card instead of a Done one.
        if (skipRollbackBackup) {
            _backupState.value = RollbackDataBackup.BackupState.Skipped
            scope.launch { onReady() }
            return
        }
        when (_backupState.value) {
            is RollbackDataBackup.BackupState.Done -> {
                scope.launch { onReady() }
                return
            }
            is RollbackDataBackup.BackupState.Creating -> Unit
            else -> _backupState.value = RollbackDataBackup.BackupState.Creating
        }
        scope.launch {
            while (_backupState.value is RollbackDataBackup.BackupState.Creating) {
                delay(150)
            }
            when (_backupState.value) {
                is RollbackDataBackup.BackupState.Done -> onReady()
                is RollbackDataBackup.BackupState.Failed -> {
                    if (!requireBackup) {
                        // The in-place way deletes nothing — a failed archive
                        // costs nothing, the rollback continues.
                        onReady()
                    } else {
                        // Stop the rollback: without the backup the uninstall
                        // would delete recordings with no recovery path.
                        _download.value = DownloadState.Failed(
                            "the data backup failed, so the rollback stopped for your " +
                                "data's safety. Retry the rollback to try the backup again.",
                        )
                    }
                }
                else -> Unit
            }
        }
        if (_backupState.value is RollbackDataBackup.BackupState.Creating) {
            scope.launch {
                val result = RollbackDataBackup.createBackup(appContext, currentVersion)
                _backupState.value = result.fold(
                    onSuccess = { RollbackDataBackup.BackupState.Done(it) },
                    onFailure = {
                        // v0.3.18: a raw "… (Permission denied)" told the user
                        // nothing. When the legacy storage grant is the cause
                        // (Android 8–9 without the runtime write grant — the
                        // exact bug report this release fixes), the message
                        // names the fix instead of the exception.
                        val raw = it.message ?: "backup failed"
                        val needsLegacyGrant =
                            Build.VERSION.SDK_INT < 29 &&
                                !RollbackDataBackup.legacyStorageGranted(appContext)
                        RollbackDataBackup.BackupState.Failed(
                            if (needsLegacyGrant) {
                                "oneCR is missing the storage permission that writing " +
                                    "the data backup into Downloads needs on this " +
                                    "Android version — use the “Grant storage access” " +
                                    "button in this sheet, then retry the rollback."
                            } else {
                                raw
                            },
                        )
                    },
                )
            }
        }
    }

    /**
     * The rollback sheet's "Uninstall & continue" (the blocked card's guided
     * uninstall). v0.3.17: it guarantees the data backup LANDED before the
     * destructive dialog opens — a failed backup keeps the phone's data
     * intact and surfaces the failure instead. The Danger-zone uninstaller
     * keeps its wipe-everything contract and stays on
     * [uninstallCurrentVersion] untouched.
     */
    fun uninstallForRollback() {
        awaitRollbackBackupThen(onReady = { uninstallCurrentVersion() })
    }

    /**
     * v0.3.20 — the manual restore door. The helper's courier push is the
     * automatic way a rolled-back install gets its data back, but pushes can
     * miss (the helper killed between the steps, a ROM that blocked the
     * background start, Android 13+ where the Downloads sweep cannot read
     * the orphaned archive). This entry point hands the user the guaranteed
     * route: pick the `oneCR-data-backup-*.zip` from Downloads through the
     * SYSTEM FILE PICKER — SAF needs no storage permission on any Android
     * version — and the archive unpacks into the private directories, the
     * process restarts, and the app is exactly where the user left it.
     *
     * Progress rides the same [backupState] the rollback sheet renders, so
     * the user sees Creating → Done (or the failure reason) in place.
     */
    fun restoreFromPickedBackup(uri: Uri) {
        _backupState.value = RollbackDataBackup.BackupState.Creating
        scope.launch {
            val result = RollbackDataBackup.restoreBackup(appContext, uri)
            _backupState.value = result.fold(
                onSuccess = { count ->
                    // Mirror restorePending's cleanup: mark + delete so a
                    // later startup sweep never replays the same archive.
                    runCatching {
                        val name = queryDisplayName(appContext, uri)
                        if (name != null) {
                            RollbackDataBackup.markRestored(appContext, name)
                            RollbackDataBackup.deleteBackupQuietly(appContext, name)
                        }
                    }
                    RollbackDataBackup.restartProcess(appContext)
                    RollbackDataBackup.BackupState.Done(
                        "restored $count file(s) from your picked backup",
                    )
                },
                onFailure = {
                    RollbackDataBackup.BackupState.Failed(
                        it.message ?: "the picked file is not a readable oneCR data backup",
                    )
                },
            )
        }
    }

    /** Best-effort display name of a SAF-picked document (for the marker). */
    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    // ------------------------------------------------------------------
    // v0.3.13 — the rollback ways
    // ------------------------------------------------------------------

    /** v0.3.13: is the oneCR Rollback Helper installed on this device? */
    fun isHelperInstalled(): Boolean = runCatching {
        appContext.packageManager.getPackageInfo(HELPER_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /**
     * The helper way, step by step (v0.3.17: the RECOMMENDED way, and the
     * data courier rides along). When the helper is missing, its bundled APK
     * is offered to the installer first (the user taps Install; the next
     * resume hands off automatically). When it is present, BOTH the rollback
     * APK and the data backup zip ride to the helper with read grants —
     * valid right now, while oneCR is alive to serve them — and the helper
     * copies both into its own storage before anything is uninstalled. The
     * data backup comes back to the reinstalled oneCR when the dance lands:
     * the automatic, no-data-lost rollback.
     */
    fun handOffToHelper() {
        val target = _rollbackTarget.value ?: return
        if (!isHelperInstalled()) {
            installHelperNow()
            return
        }
        // The backup gate already ran (awaitRollbackBackupThen); if it
        // failed, the destructive hand-off must not happen either. A
        // user-confirmed Skipped choice (v0.3.20) is an explicit pass.
        if (_backupState.value !is RollbackDataBackup.BackupState.Done &&
            _backupState.value !is RollbackDataBackup.BackupState.Skipped &&
            isOlderTarget(target)
        ) {
            _download.value = DownloadState.Failed(
                "the data backup failed, so the rollback stopped for your data's " +
                    "safety. Retry the rollback to try the backup again.",
            )
            return
        }
        val uri = rollbackApkUri()
        if (uri == null) {
            _download.value = DownloadState.Failed("rollback APK unavailable for the helper")
            return
        }
        val dataUri = runCatching {
            RollbackDataBackup.stagingUri(appContext)
        }.getOrNull()?.takeIf { RollbackDataBackup.stagingFile(appContext).length() > 0L }
        val ok = runCatching {
            val intent = Intent()
                .setClassName(HELPER_PACKAGE, "$HELPER_PACKAGE.MainActivity")
                .putExtra(HELPER_EXTRA_VERSION, target.versionName)
                .putExtra(HELPER_EXTRA_APK_URI, uri.toString())
                .setClipDataAndGrant(uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (dataUri != null) {
                intent.putExtra(HELPER_EXTRA_DATA_URI, dataUri.toString())
                // The grant must cover the zip too — a second ClipData item.
                intent.clipData?.addItem(ClipData.Item(dataUri))
            }
            appContext.startActivity(intent)
        }.isSuccess
        if (!ok) {
            _download.value = DownloadState.Failed("could not open the rollback helper")
        }
    }

    /**
     * v0.3.17: the MANUAL way's courier hand-off — the data backup zip is
     * stashed inside the helper too (a one-screen flash: the helper copies
     * the zip and closes itself), so the user's manual uninstall-and-reinstall
     * still ends with the automatic restore. Best effort: when the helper is
     * not installed, the Downloads archive remains the visible lifeline.
     */
    private fun courierDataBackupToHelper() {
        if (!isHelperInstalled()) return
        val staging = RollbackDataBackup.stagingFile(appContext)
        if (!staging.exists() || staging.length() == 0L) return
        val dataUri = runCatching { RollbackDataBackup.stagingUri(appContext) }.getOrNull() ?: return
        runCatching {
            appContext.startActivity(
                Intent()
                    .setClassName(HELPER_PACKAGE, "$HELPER_PACKAGE.MainActivity")
                    .putExtra(HELPER_EXTRA_DATA_URI, dataUri.toString())
                    .putExtra(HELPER_EXTRA_COURIER_ONLY, true)
                    .setClipDataAndGrant(dataUri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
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
     *
     * v0.3.21: the way picks the download sink. The HELPER way downloads
     * into oneCR's PRIVATE updates dir — the helper copies the APK into its
     * own storage before anything destructive, so a public Downloads copy
     * is pure clutter (the user's complaint: the APK stayed on the device
     * after a helper rollback; and the stale download notification was a
     * "App not found" tap after the dance). MANUAL keeps the public file —
     * it must outlive the uninstall, it IS the lifeline. IN_PLACE keeps it
     * too — the shell bridge reads /sdcard/Download as its install source.
     */
    private suspend fun runRollbackDownload(info: UpdateInfo) {
        // A stale system-download id from an earlier target must not route
        // the legacy fallback's installer hand-off at the old DM entry.
        rollbackDmId = null
        val publicDownload = when (_rollbackMethod.value) {
            RollbackMethod.HELPER -> false
            else -> true
        }
        val id = if (publicDownload) enqueueSystemDownload(info) else null
        if (id != null) {
            rollbackDmId = id
            watchSystemDownload(id, info)
            val apk = publicRollbackApk(info)
            if (apk.exists() && apk.length() > 0L) {
                _download.value = DownloadState.Done(apk.absolutePath)
                awaitRollbackBackupThen(
                    onReady = {
                        when (_rollbackMethod.value) {
                            // The helper owns the whole dance from here — APK
                            // AND data backup ride to it, and it brings the
                            // data back when the rollback lands.
                            RollbackMethod.HELPER -> handOffToHelper()

                            // v0.3.21: the shell bridge replaces the package
                            // IN PLACE — no uninstall, no restore, data stays.
                            RollbackMethod.IN_PLACE -> installInPlace(apk)

                            // Manual (and the no-choice forward/same-version
                            // path): pre-flight, guided card when Android
                            // would refuse. A newer target sails through — an
                            // Update picked from the list installs in place,
                            // no uninstall needed.
                            else -> {
                                val block = rollbackInstallBlock(apk, info, apkInDownloads = true)
                                if (block != null) {
                                    _rollbackBlocked.value = block
                                } else {
                                    courierDataBackupToHelper()
                                    launchRollbackInstaller()
                                }
                            }
                        }
                    },
                    // v0.3.21: the in-place way deletes NOTHING — the archive
                    // is quiet insurance, and its failure never stops the
                    // one rollback that cannot lose data.
                    requireBackup = _rollbackMethod.value != RollbackMethod.IN_PLACE,
                )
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

    // ------------------------------------------------------------------
    // v0.3.21 — the in-place downgrade (the rollback with update semantics)
    // ------------------------------------------------------------------

    /**
     * Copies the in-app-fallback APK (filesDir) into public Downloads so the
     * shell bridge can read it. Returns the /storage path, or null when the
     * copy cannot be made (scoped-storage refusal, DownloadManager missing).
     * Ported from v0.3.16's BRIDGE way, where it ran against the same
     * `pm install -r -d` command.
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
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    return@runCatching null
                }
            } else {
                @Suppress("DEPRECATION")
                val downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS,
                )
                if (!downloads.isDirectory && !downloads.mkdirs()) return@runCatching null
                source.copyTo(File(downloads, name), overwrite = true)
            }
            "/storage/emulated/0/Download/$name"
        }.getOrNull()
    }

    /**
     * The whole trick in one shell line: `pm install -r -d` runs as UID 2000
     * through the privilege bridge, and `-d` is the flag Android reserves for
     * exactly this — an in-place DOWNGRADE that replaces the APK while the
     * data directory stays untouched. No uninstall, no helper, no backup
     * restore: the user's data is where they left it, because it never left.
     * Works for ANY older release — v0.3.7 included — which is precisely the
     * case no uninstall-first way can ever cover (a pre-restore-code build
     * has no reader for the backup).
     *
     * The download already landed in the public Downloads folder — the one
     * location shell can read (oneCR's private storage is invisible to it).
     * On success the process is killed by the package manager mid-command
     * (the package was just replaced), so anything after the command is
     * best-effort; the user reopens the older build and finds everything.
     * The Downloads APK is removed best-effort afterwards (v0.3.21 item 1 —
     * no rollback leftovers) — when the process dies first, the file stays
     * as the manual lifeline, exactly like the manual way's copy.
     */
    private fun installInPlace(apk: File) {
        val target = _rollbackTarget.value ?: return
        val shell = privilegedShell
        if (shell == null) {
            // The bridge died between the chooser and the install — fall back
            // to the helper dance with the same downloaded APK.
            _rollbackMethod.value = RollbackMethod.HELPER
            handOffToHelper()
            return
        }
        _download.value = DownloadState.InstallingInPlace(target.versionName)
        scope.launch {
            // The path shell reads. /sdcard is the canonical fuse view of the
            // same volume DownloadManager wrote into.
            val path = "/sdcard/Download/${apk.name}"
            if (!apk.exists() || apk.length() == 0L) {
                _download.value = DownloadState.Failed("the downloaded APK went missing")
                return@launch
            }
            val result = runCatching { shell("pm install -r -d \"$path\"") }.getOrNull()
            val output = result?.combinedOutput.orEmpty().trim()
            when {
                result == null -> {
                    _download.value = DownloadState.Failed(
                        "the privilege bridge dropped before the install could run — " +
                            "reconnect it (Settings → Privilege bridge) and retry, or use the helper way",
                    )
                }

                result.ok && output.contains("Success", ignoreCase = true) -> {
                    // The replace landed; this process may already be gone.
                    // Clean the Downloads APK best-effort (item 1) — a later
                    // launch of any oneCR removes its own stale rows too.
                    runCatching {
                        rollbackDmId?.let { id ->
                            val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE)
                                as? DownloadManager
                            dm?.remove(id)
                        }
                    }
                    _download.value = DownloadState.Done(apk.absolutePath)
                }

                else -> {
                    _download.value = DownloadState.Failed(
                        output.lineSequence().firstOrNull { it.isNotBlank() }
                            ?.take(180)
                            ?: "the bridge could not install the APK",
                    )
                }
            }
        }
    }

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

        /** v0.3.17: the data backup zip's URI + the manual way's courier flag. */
        const val HELPER_EXTRA_DATA_URI = "com.lmalakar.onecr.rollbackhelper.extra.DATA_URI"
        const val HELPER_EXTRA_COURIER_ONLY =
            "com.lmalakar.onecr.rollbackhelper.extra.COURIER_ONLY"

        private const val APK_MIME = "application/vnd.android.package-archive"
    }
}
