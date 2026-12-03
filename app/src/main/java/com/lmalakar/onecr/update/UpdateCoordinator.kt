package com.lmalakar.onecr.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lmalakar.onecr.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    data class Running(val bytes: Long, val totalBytes: Long?) : DownloadState
    data class Done(val filePath: String) : DownloadState
    data class Failed(val message: String) : DownloadState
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
 *     finished download launches the system package installer by itself.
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

    @Volatile
    private var releasesInFlight = false

    /** Re-reads the grant state; called on resume and after the request. */
    fun refreshInstallGrant() {
        _canInstall.value = runCatching { appContext.packageManager.canRequestPackageInstalls() }
            .getOrDefault(false)
    }

    init {
        refreshInstallGrant()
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
                when (val result = UpdateChecker(fetch).check(currentVersion)) {
                    is UpdateCheck.Available -> onUpdateFound(result.info)
                    is UpdateCheck.UpToDate, is UpdateCheck.Failed -> Unit
                }
            } finally {
                checkInFlight = false
            }
        }
    }

    private fun onUpdateFound(info: UpdateInfo) {
        _available.value = info
        _pageVisible.value = true
        UpdateNotifier.notify(appContext, info)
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
                when (val result = UpdateChecker(fetch).check(currentVersion)) {
                    is UpdateCheck.Available -> {
                        _manualCheck.value = ManualCheck.Idle
                        onUpdateFound(result.info)
                    }
                    is UpdateCheck.UpToDate -> {
                        _manualCheck.value = ManualCheck.UpToDate
                        // Quietly return the row to its resting state.
                        delay(MANUAL_CHECK_RESULT_MS)
                        if (_manualCheck.value == ManualCheck.UpToDate) {
                            _manualCheck.value = ManualCheck.Idle
                        }
                    }
                    is UpdateCheck.Failed -> _manualCheck.value = ManualCheck.Failed(result.reason)
                }
            } finally {
                checkInFlight = false
            }
        }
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
            if (_download.value is DownloadState.Idle) startDownload()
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
            if (_download.compareAndSet(current, DownloadState.Running(0, null))) return true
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
        _rollbackTarget.value = null
        if (claimDownload()) {
            scope.launch {
                downloadApk(info)
            }
        }
    }

    private suspend fun downloadApk(info: UpdateInfo) {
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
                                    _download.value = DownloadState.Running(seen, total)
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
            launchInstaller()
        }
    }

    /** Hands the finished APK to the system installer — the "run it" step. */
    fun launchInstaller() {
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
     * Downloads the confirmed release and hands the APK to the system
     * installer — the identical pipeline the updater uses ([claimDownload]
     * keeps a rollback and an update from downloading at the same time; the
     * update path clears the rollback target, this one sets it, so progress
     * always renders in the sheet that started it). Android may still refuse
     * a downgrade at install time; the sheet's warning dialogs explain that
     * before the user gets here.
     */
    fun beginRollback(info: UpdateInfo) {
        // A running download owns the slot — a second confirmation tap (or a
        // different version picked mid-download) must not hijack it.
        if (_download.value is DownloadState.Running) return
        _rollbackTarget.value = info
        if (claimDownload()) {
            scope.launch {
                downloadApk(info)
            }
        }
    }

    /** Retries the failed rollback download with the same target release. */
    fun retryRollback() {
        val target = _rollbackTarget.value ?: return
        if (_download.value is DownloadState.Running) return
        _download.value = DownloadState.Idle
        scope.launch {
            downloadApk(target)
        }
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
    }
}
