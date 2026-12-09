package com.lmalakar.onecr

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.flow.MutableStateFlow
import com.lmalakar.onecr.core.common.DefaultDispatchersProvider
import com.lmalakar.onecr.core.common.DispatchersProvider
import com.lmalakar.onecr.core.common.Logger
import com.lmalakar.onecr.core.common.SystemTimeProvider
import com.lmalakar.onecr.core.model.AppInfo
import com.lmalakar.onecr.core.model.ThemeMode
import com.lmalakar.onecr.data.files.AppSettingsStore
import com.lmalakar.onecr.data.files.EventLogEntry
import com.lmalakar.onecr.data.files.EventLogStore
import com.lmalakar.onecr.data.files.RecordingJournal
import com.lmalakar.onecr.data.files.StorageLayout
import com.lmalakar.onecr.notify.NotificationCenter
import com.lmalakar.onecr.notify.PermissionReader
import com.lmalakar.onecr.privilege.api.BootCountStore
import com.lmalakar.onecr.privilege.api.PrivilegeHealthMonitor
import com.lmalakar.onecr.privilege.api.PrivilegeMode
import com.lmalakar.onecr.privilege.api.PrivilegeProvider
import com.lmalakar.onecr.privilege.embeddedadb.EmbeddedAdbPrivilegeProvider
import com.lmalakar.onecr.privilege.shizuku.ShizukuPrivilegeProvider
import com.lmalakar.onecr.service.detection.CallerIdResolver
import com.lmalakar.onecr.service.detection.DetectionEngine
import com.lmalakar.onecr.service.detection.DetectionServiceHost
import com.lmalakar.onecr.service.detection.LiveCallState
import com.lmalakar.onecr.service.recorder.RecorderServiceHost
import com.lmalakar.onecr.service.recorder.RecordingEngine
import com.lmalakar.onecr.update.UpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Logcat-backed Logger (kept out of core:common so that module stays pure JVM). */
class AndroidLogger : Logger {
    override fun d(tag: String, message: String) { Log.d(tag, message) }
    override fun w(tag: String, message: String) { Log.w(tag, message) }
    override fun e(tag: String, message: String, error: Throwable?) {
        Log.e(tag, message, error)
    }
}

/** SharedPreferences-backed BOOT_COUNT memory for the health monitor. */
private class PrefsBootCountStore(context: Context) : BootCountStore {
    private val prefs = context.getSharedPreferences("privilege_health", Context.MODE_PRIVATE)
    override fun lastKnownBootCount(): Int = prefs.getInt("boot_count", -1)
    override fun rememberBootCount(count: Int) {
        prefs.edit().putInt("boot_count", count).apply()
    }
}

/**
 * Manual service-locator container. Grows with the milestones (recorder +
 * repositories in M3/M4, engines in M5); swap for Hilt when the graph gets heavy.
 */
class AppContainer(appContext: Context) {

    private val appContext = appContext

    val appInfo: AppInfo = AppInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE.toString(),
        buildType = BuildConfig.BUILD_TYPE,
    )

    val dispatchers: DispatchersProvider = DefaultDispatchersProvider()
    val logger: Logger = AndroidLogger()
    val settings = AppSettingsStore(appContext)

    /** App-lifetime scope for monitors and long-lived collectors. */
    val appScope = CoroutineScope(SupervisorJob() + dispatchers.default)

    val eventLog = EventLogStore(File(appContext.filesDir, StorageLayout.LOGS_ROOT))

    // ---- Privilege bridges ----
    // v0.2.0: Shizuku. v0.3.0 (M2.5): embedded ADB joins; the stored mode picks
    // which one is live. Switching modes rebuilds the health monitor and the
    // notification center; both are Compose-observable so every screen that
    // reads them recomposes onto the new bridge immediately.
    val shizukuProvider = ShizukuPrivilegeProvider(appContext, dispatchers)
    val embeddedAdbProvider = EmbeddedAdbPrivilegeProvider(appContext, dispatchers)

    private fun providerFor(mode: String?): PrivilegeProvider =
        if (mode == PrivilegeMode.EMBEDDED_ADB.name) embeddedAdbProvider else shizukuProvider

    private fun buildMonitor(provider: PrivilegeProvider) = PrivilegeHealthMonitor(
        provider = provider,
        appContext = appContext,
        scope = appScope,
        dispatchers = dispatchers,
        bootCountStore = PrefsBootCountStore(appContext),
        // Low-end optimization: on Android Go / low-RAM devices the health ping
        // runs every 2 min instead of 30 s. Binder-death callbacks still fire
        // instantly, so repair UX is unchanged — this only trims idle wakeups.
        pingIntervalMs = if (isLowRamDevice(appContext)) 120_000L else 30_000L,
    )

    private val _privilegeProvider = mutableStateOf(providerFor(settings.privilegeMode))
    var privilegeProvider: PrivilegeProvider
        get() = _privilegeProvider.value
        private set(value) { _privilegeProvider.value = value }

    private val _privilegeMonitor = mutableStateOf(buildMonitor(privilegeProvider))
    var privilegeMonitor: PrivilegeHealthMonitor
        get() = _privilegeMonitor.value
        private set(value) { _privilegeMonitor.value = value }

    // ---- Detection (M2) ----
    val callerIdResolver = CallerIdResolver(appContext)
    val detection = DetectionEngine(
        appContext = appContext,
        dispatchers = dispatchers,
        time = SystemTimeProvider(),
        logger = logger,
        callerId = callerIdResolver,
        eventLog = eventLog,
    )

    // ---- Recorder groundwork (M3, v0.3.4) ----

    /**
     * Per-recording crash-recovery journals under filesDir/recordings (see
     * StorageLayout). The capture engine (later M3 releases) starts a session
     * per call and finalizes it after mixing; the sweep below marks takes
     * that can never complete. Nothing here records audio yet — the journal
     * and the WAV writer are the tested foundations the engine will use.
     */
    val recordingJournal = RecordingJournal(
        File(appContext.filesDir, StorageLayout.RECORDINGS_ROOT),
        onWriteError = { logger.w("RecordingJournal", "journal write failed: ${it.message}") },
    )

    // ---- Recorder (M3, v0.3.6) ----
    // The provider lambda is live: switching the privilege mode mid-session is
    // picked up by the next capture session without rebuilding the engine.
    val recorder = RecordingEngine(
        appContext = appContext,
        dispatchers = dispatchers,
        time = SystemTimeProvider(),
        logger = logger,
        eventLog = eventLog,
        journal = recordingJournal,
        provider = { privilegeProvider },
        autoRecordEnabled = { autoRecordEnabled.value },
        voipCaptureEnabled = { voipCaptureEnabled.value },
        scope = appScope,
    )

    // ---- In-app updater (v0.3.3) ----

    /**
     * GitHub release check → update notification → update page → APK
     * download → system installer. Checked once per app open; Cancel only
     * hides it for the session. v0.3.16: the shell bridge rides along as a
     * lambda — the rollback's BRIDGE way (`pm install -r -d`, in-place
     * downgrade with the data untouched) runs through whichever provider is
     * live when the command fires.
     *
     * v0.3.21: the BRIDGE way is BACK as RollbackMethod.IN_PLACE (the
     * recommended one whenever a bridge is healthy) — the v0.3.21 report
     * ("the backup cannot load in v0.3.7") is the case no uninstall-first
     * way can cover: a pre-restore-code build has no reader for the zip.
     * The in-place downgrade needs no restore at all. The command lambda
     * resolves the provider AT CALL TIME (mode switches mid-session are
     * picked up); the health lambda feeds the chooser's availability gate
     * from the monitor's cached snapshot.
     */
    val updateCoordinator = UpdateCoordinator(
        appContext = appContext,
        scope = appScope,
        currentVersion = appInfo.versionName,
        privilegedShell = { command ->
            runCatching { privilegeProvider.runShellCommand(command) }.getOrNull()
        },
        shellHealth = { privilegeMonitor.health.value },
    )

    // ---- v0.3.17: rollback data lifeline ------------------------------------
    // The restore path moved to MainActivity's automatic pipeline: the
    // rollback helper pushes the archived data back through the launch
    // intent and the app restores + restarts on its own — no Settings entry
    // is needed any more (v0.3.17 removed "Restore a data backup").

    // ---- Appearance (v0.2.1) ----
    /** Compose-observable mirror of [AppSettingsStore.themeMode]; SYSTEM by default. */
    val themeMode = mutableStateOf(settings.themeMode)

    /** Persist a theme choice, recompose the UI and re-sync the platform night mode. */
    fun setThemeMode(mode: ThemeMode) {
        settings.themeMode = mode
        themeMode.value = mode
        // v0.2.4: the window background, system bars and platform dialogs follow
        // the app setting too, not just the Compose palette.
        applyPlatformNightMode(mode)
    }

    // ---- Motion (v0.2.6) ----
    /**
     * Compose-observable mirror of [AppSettingsStore.animationsEnabled]; ON by
     * default. Provided app-wide as [LocalMotionEnabled] from MainActivity, so
     * every transition, crossfade and pulse can honor the user's choice.
     */
    val animationsEnabled = mutableStateOf(settings.animationsEnabled)

    /** Persist the animations toggle; recomposes every transition app-wide. */
    fun setAnimationsEnabled(enabled: Boolean) {
        settings.animationsEnabled = enabled
        animationsEnabled.value = enabled
    }

    // ---- Capture switches (v0.3.9) ----
    // Compose-observable mirrors of the two M3 capture settings, same pattern
    // as themeMode/animationsEnabled: a plain prefs write recomposes nothing,
    // so the Capture card's switches never moved until something else did.

    /** Compose-observable mirror of [AppSettingsStore.autoRecordEnabled]; ON by default. */
    val autoRecordEnabled = mutableStateOf(settings.autoRecordEnabled)

    /** Persist + recompose the auto-record switch (the engine reads the mirror live). */
    fun setAutoRecordEnabled(enabled: Boolean) {
        settings.autoRecordEnabled = enabled
        autoRecordEnabled.value = enabled
    }

    /** Compose-observable mirror of [AppSettingsStore.voipCaptureEnabled]; ON by default. */
    val voipCaptureEnabled = mutableStateOf(settings.voipCaptureEnabled)

    /** Persist + recompose the VoIP capture switch (the engine reads the mirror live). */
    fun setVoipCaptureEnabled(enabled: Boolean) {
        settings.voipCaptureEnabled = enabled
        voipCaptureEnabled.value = enabled
    }

    // ---- Notification center (v0.2.2) ----

    /** Live permission snapshot; republished on resume and after every grant action. */
    val permissions = MutableStateFlow(PermissionReader.read(appContext))

    /** Bumped from MainActivity.onResume — screens can key recomposition off it. */
    val resumeTick = mutableIntStateOf(0)

    private fun buildNotificationCenter(monitor: PrivilegeHealthMonitor) = NotificationCenter(
        settings = settings,
        health = monitor.health,
        events = detection.recentEvents,
        permissions = permissions,
        running = detection.running,
        showBridge = { settings.privilegeMode != null },
        scope = appScope,
    )

    /** The v0.2.2 notification center: needs + errors + activity in one feed.
     *  Rebuilt when the privilege mode switches so it observes the new
     *  monitor's health flow; the swap is Compose-observable. */
    private val _notificationCenter = mutableStateOf(buildNotificationCenter(privilegeMonitor))
    var notificationCenter: NotificationCenter
        get() = _notificationCenter.value
        private set(value) { _notificationCenter.value = value }

    /** Re-read the OS permission state (call after grants and on resume). */
    fun refreshPermissions() {
        permissions.value = PermissionReader.read(appContext)
    }

    // ---- Privilege mode switching (v0.3.0) ----

    /**
     * Selects the active privilege bridge and restarts health monitoring.
     * Persists the choice so the next launch comes up in the same mode, and
     * rebuilds the notification center on the new monitor's health flow.
     * The old center's eager collector is disposed — it used to keep running
     * (and re-running the feed build) forever after the swap (v0.3.9).
     */
    fun setPrivilegeMode(modeName: String) {
        val next = providerFor(modeName)
        settings.privilegeMode = modeName
        if (next === privilegeProvider) return
        privilegeMonitor.stop()
        val previousCenter = notificationCenter
        privilegeProvider = next
        privilegeMonitor = buildMonitor(next)
        privilegeMonitor.start()
        notificationCenter = buildNotificationCenter(privilegeMonitor)
        previousCenter.dispose()
        notificationCenter.refresh()
    }

    // ---- v0.3.15: factory reset (Danger zone) ----

    /**
     * The Danger zone's "Reset oneCR": erase everything the app has stored
     * and restart it as if freshly installed. The app itself stays
     * installed; the next launch walks the onboarding wizard again.
     *
     * clearApplicationUserData wipes internal storage (databases, files,
     * caches, settings — recordings and models included). The app-specific
     * directories on external storage are NOT covered by it, so they are
     * deleted explicitly first. When the wipe completes the system kills and
     * restarts the process — anything after this call never runs.
     */
    fun resetAppData() {
        runCatching {
            (appContext.getExternalFilesDirs(null) + appContext.getExternalCacheDirs())
                .filterNotNull()
                .filter { it.exists() }
                .forEach { it.deleteRecursively() }
        }
        runCatching {
            (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.clearApplicationUserData()
        }
    }

    init {
        DetectionServiceHost.engineProvider = { detection }
        RecorderServiceHost.engineProvider = { recorder }
        privilegeMonitor.start()
        // Recorder groundwork (v0.3.4): one orphan sweep per app start marks
        // crashed takes so M3's engine (and later the Library) never mistakes
        // them for recordings. Marks journals only — deletes nothing.
        appScope.launch(Dispatchers.IO) {
            runCatching {
                val report = recordingJournal.sweepOrphans()
                if (report.orphanedCount > 0) {
                    eventLog.append(
                        EventLogEntry(
                            timestampMillis = System.currentTimeMillis(),
                            kind = EventLogEntry.KIND_SERVICE,
                            message = "Sweep marked ${report.orphanedCount} orphaned recording(s)",
                        ),
                    )
                }
            }
        }
        // M3 auto capture (v0.3.6): detected call start/end drives the shell
        // recorder (when the user left auto-record on). VoIP events route
        // through the same hook — the engine records what the probe says the
        // device can capture; VoIP auto-capture itself waits for the
        // MediaProjection mix (next M3 step).
        appScope.launch {
            detection.callState.collect { state ->
                when (state) {
                    is LiveCallState.CellularActive ->
                        recorder.onCallStateChanged(
                            callActive = true,
                            direction = state.direction,
                            phone = state.number,
                        )

                    is LiveCallState.VoipActive ->
                        recorder.onCallStateChanged(
                            callActive = true,
                            direction = com.lmalakar.onecr.core.model.CallDirection.VOIP,
                            phone = null,
                        )

                    else -> recorder.onCallStateChanged(
                        callActive = false,
                        direction = com.lmalakar.onecr.core.model.CallDirection.UNKNOWN,
                        phone = null,
                    )
                }
            }
        }
    }

    private fun isLowRamDevice(context: Context): Boolean =
        runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }.getOrDefault(false)
}
