package com.lmalakar.onecr.update

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * v0.3.16 — the rollback data lifeline. v0.3.17 makes it fully automatic.
 *
 * An UPDATE keeps every byte of app data (Android replaces the APK in place);
 * a rollback must UNINSTALL first, and Android deletes an app's whole private
 * storage with it. So BEFORE anything destructive oneCR archives its data —
 *
 *  1. a PRIVATE STAGING COPY at files/updates/oneCR-data-backup.zip, which
 *     rides to the rollback helper through the same FileProvider hand-off the
 *     APK uses. The helper keeps it in its own storage — the one place that
 *     survives oneCR's uninstall AND stays visible to the reinstalled app
 *     (a MediaStore.Downloads archive created before an uninstall is ORPHANED
 *     by Android on uninstall: scoped storage hides it from the fresh install,
 *     so the helper is the courier that brings the data back);
 *  2. the USER-VISIBLE ARCHIVE oneCR-data-backup-<version>-<timestamp>.zip in
 *     the public Downloads folder — the lifeline a person can see, copy and
 *     keep, even if the helper is removed mid-dance.
 *
 * After the older version is installed again, the helper launches oneCR with
 * the staging copy's content URI and oneCR restores it AUTOMATICALLY
 * ([restoreBackup] + [pendingRestore] from MainActivity — the user asked for
 * "backup first, uninstall, reinstall, find the backup, restore — so a
 * rollback never loses user data"). A marker file in the app-specific
 * EXTERNAL directory (deliberately outside every restored root) makes the
 * restore idempotent: a replayed push never restores twice.
 *
 * Archive layout (canonical, restore-side validated):
 *
 *     databases/…        (SQLite databases, -wal/-shm included)
 *     shared_prefs/…     (every preference file)
 *     files/…            (recordings + journals, logs, models, the embedded-
 *                         ADB identity — everything under filesDir except
 *                         the transient files/updates download staging)
 *
 * Storage routing: API 29+ writes the Downloads archive into MediaStore
 * (no permission needed under scoped storage); API 26–28 writes the file
 * directly, which needs the legacy WRITE_EXTERNAL_STORAGE grant (declared
 * maxSdkVersion 28).
 *
 * v0.3.19 fix — the "no current ZIP entry" rollback failure: the Downloads
 * archive is a PLAIN BYTE COPY of the staging zip. v0.3.18 piped those raw
 * bytes through a fresh ZipOutputStream WITHOUT opening an entry first, and
 * ZipOutputStream.write() with no open entry throws exactly
 * "java.util.zip.ZipException: no current ZIP entry" — so every backup on
 * every Android version failed and the rollback stopped. An OutputStream
 * sink is all the copy ever needed: the staging file IS the archive.
 */
object RollbackDataBackup {

    /** Outcome of one backup attempt, for the sheet's status line. */
    sealed interface BackupState {
        data object Idle : BackupState
        data object Creating : BackupState
        /** [name] is the display name in Downloads (null = legacy path kept quiet). */
        data class Done(val fileName: String) : BackupState
        data class Failed(val message: String) : BackupState

        /**
         * v0.3.20: the user EXPLICITLY chose "roll back without a data
         * backup" and confirmed the data-loss warning. The rollback runs;
         * the sheet shows a warning card so nobody mistakes a skipped
         * lifeline for a completed one.
         */
        data object Skipped : BackupState
    }

    private const val BACKUP_PREFIX = "oneCR-data-backup"
    /** Download staging for APKs — transient, never archived. */
    private const val UPDATES_DIR = "updates"
    private const val BUFFER = 64 * 1024

    // ------------------------------------------------------------------
    // v0.3.23 — the rollback helper contract (docs/ROLLBACK-PLAN.md §4)
    // ------------------------------------------------------------------

    /** The helper's package — the guide that survives oneCR's uninstall. */
    const val HELPER_PACKAGE = "com.lmalakar.onecr.rollbackhelper"

    /** The helper's hand-off activity. */
    const val HELPER_ACTIVITY = "com.lmalakar.onecr.rollbackhelper.MainActivity"

    /**
     * The push extras, IDENTICAL to the v0.3.17–v0.3.21 strings: the
     * helper (any vintage) launches oneCR with the backup's content URI in
     * [RESTORE_EXTRA_URI] and the backup's origin version in
     * [RESTORE_EXTRA_VERSION]. v0.3.17–v0.3.21 restored silently;
     * v0.3.23+ show the "Your data arrived" screen (one tap) — same wire
     * format, visible payload.
     */
    const val RESTORE_EXTRA_URI = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_URI"
    const val RESTORE_EXTRA_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_VERSION"

    /** The hand-off extras Helper 2.0 receives (the APK + the backup). */
    const val HELPER_EXTRA_APK_URI = "com.lmalakar.onecr.rollbackhelper.extra.APK_URI"
    const val HELPER_EXTRA_BACKUP_URI = "com.lmalakar.onecr.rollbackhelper.extra.BACKUP_URI"
    const val HELPER_EXTRA_TARGET_VERSION =
        "com.lmalakar.onecr.rollbackhelper.extra.TARGET_VERSION"
    const val HELPER_EXTRA_BACKUP_VERSION =
        "com.lmalakar.onecr.rollbackhelper.extra.BACKUP_VERSION"
    const val HELPER_EXTRA_TARGET_RESTORE_CAPABLE =
        "com.lmalakar.onecr.rollbackhelper.extra.TARGET_RESTORE_CAPABLE"

    /** The bundled Helper 2.0 APK asset, offered offline by the sheet. */
    const val HELPER_ASSET_NAME = "oneCR-rollback-helper.apk"

    /**
     * True when the rollback helper is installed — the guided way's gate.
     */
    fun helperInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(HELPER_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /**
     * v0.3.23: the guided way's HAND-OFF — oneCR launches Helper 2.0 with
     * read grants for the rollback APK and the data backup, and the helper
     * copies both into its own private storage (the one place that survives
     * oneCR's uninstall on every Android version). Returns false when the
     * helper cannot be launched (not installed).
     */
    fun handOffToHelper(
        context: Context,
        apkFile: File,
        targetVersion: String,
        backupVersion: String,
        targetRestoreCapable: Boolean,
    ): Boolean = runCatching {
        val intent = Intent().setClassName(HELPER_PACKAGE, HELPER_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(HELPER_EXTRA_APK_URI, fileUri(context, apkFile).toString())
            .putExtra(
                HELPER_EXTRA_BACKUP_URI,
                fileUri(context, stagingFile(context)).toString(),
            )
            .putExtra(HELPER_EXTRA_TARGET_VERSION, targetVersion)
            .putExtra(HELPER_EXTRA_BACKUP_VERSION, backupVersion)
            .putExtra(HELPER_EXTRA_TARGET_RESTORE_CAPABLE, targetRestoreCapable)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** The FileProvider URI for a file under files/updates. */
    private fun fileUri(context: Context, file: File): Uri =
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )

    /**
     * v0.3.17: the private staging copy the archive step writes. Inside the
     * updates dir on purpose — the archive step EXCLUDES files/updates, so
     * a previous rollback's staging copy can never back up itself.
     * v0.3.22: the helper is retired and the courier copy has no reader any
     * more — the staging zip stays (createBackup's pipeline is built around
     * it), but the courier constants and the push path are gone.
     */
    const val STAGING_NAME = "oneCR-data-backup.zip"

    /**
     * Archives the app's data: first the private staging copy (the pipeline's
     * build target), then the user-visible Downloads archive. Returns the
     * Downloads archive's display name on success.
     *
     * v0.3.20 — two guarantees the user asked for:
     *
     *  1. the staging copy is ALWAYS rebuilt fresh. The reuse shortcut above
     *     it could re-ship an archive of data the user has since changed —
     *     a rollback must put the app back to EXACTLY where the user left
     *     it, and "left it" is right now, not whenever the last attempt ran;
     *  2. before the new archive is written, EVERY older oneCR backup zip
     *     is deleted from Downloads ([deletePreviousBackups]) — one backup,
     *     the newest, always; an old archive can never be mistaken for the
     *     lifeline or eat the user's storage.
     */
    suspend fun createBackup(context: Context, currentVersion: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                deletePreviousBackups(context)
                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                val name = "$BACKUP_PREFIX-v${currentVersion.replace('.', '.')}-$stamp.zip"
                val staging = stagingFile(context)
                staging.parentFile?.mkdirs()
                staging.delete()
                ZipOutputStream(staging.outputStream().buffered()).use { zip ->
                    zipAll(zip, collectSources(context))
                }
                if (staging.length() == 0L) error("nothing to back up — the app has no data yet")
                check(isReadableZipArchive(staging)) { "the backup archive did not close cleanly — retry the rollback" }
                writeArchiveFrom(context, staging, name)
                name
            }
        }

    /**
     * v0.3.20: removes every oneCR data-backup zip that already sits in the
     * public Downloads folder, old-versioned or not. Runs BEFORE a fresh
     * backup is created, so exactly one archive — the one that is about to
     * be written — is ever present. Best effort everywhere: a file another
     * app holds open or an entry the system resolver misses is skipped, not
     * fatal (the new archive still gets its own fresh name).
     */
    fun deletePreviousBackups(context: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
                    arrayOf("$BACKUP_PREFIX%"),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        runCatching {
                            resolver.delete(
                                android.content.ContentUris.withAppendedId(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    id,
                                ),
                                null,
                                null,
                            )
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS,
                )
                downloads?.listFiles { f -> f.isFile && f.name.startsWith(BACKUP_PREFIX) }
                    ?.forEach { runCatching { it.delete() } }
            }
        }
    }

    /**
     * v0.3.19: opens the file's central directory before it is trusted as a
     * courier payload or copied to Downloads. A zero-entry, truncated or
     * otherwise broken archive reports false and is rebuilt above instead of
     * shipping a backup nobody can restore.
     */
    private fun isReadableZipArchive(file: File): Boolean =
        runCatching {
            java.util.zip.ZipFile(file).use { zip -> zip.size() > 0 }
        }.getOrDefault(false)

    /** Where the private staging copy lives (and the FileProvider serves it). */
    fun stagingFile(context: Context): File {
        val updates = File(context.filesDir, UPDATES_DIR)
        updates.mkdirs()
        return File(updates, STAGING_NAME)
    }

    /**
     * Writes the Downloads archive as a plain byte copy of the already-built
     * staging zip (v0.3.19 — see the class doc: re-wrapping the raw bytes in
     * a ZipOutputStream threw "no current ZIP entry"). No re-zip, no entry
     * bookkeeping: identical bytes, and the copy is also faster.
     */
    private fun writeArchiveFrom(context: Context, staging: File, name: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            writeViaMediaStore(context, name) { out ->
                staging.inputStream().use { it.copyTo(out, BUFFER) }
            }
        } else {
            writeLegacyFile(name) { out ->
                staging.inputStream().use { it.copyTo(out, BUFFER) }
            }
        }
    }

    /**
     * Restores a backup archive (picked through SAF, couried by the helper,
     * or found by the startup scan) into the app's private directories.
     * Everything the archive contains is copied back; existing files with
     * the same path are replaced. The caller restarts the process
     * afterwards — cached SharedPreferences are only re-read on a fresh one.
     */
    suspend fun restoreBackup(context: Context, archiveUri: Uri): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                var restored: Int? = null
                context.contentResolver.openInputStream(archiveUri)?.use { raw ->
                    restored = restoreFromStream(context, raw)
                }
                val count = restored ?: error("cannot open the backup archive")
                if (count == 0) error("the selected file is not a oneCR data backup")
                count
            }
        }

    /** The stream-level restore shared by every entry point. */
    private fun restoreFromStream(context: Context, raw: InputStream): Int {
        val dataDir = File(context.applicationInfo.dataDir)
        val databases = context.getDatabasePath("x").parentFile ?: File(dataDir, "databases")
        val sharedPrefs = File(dataDir, "shared_prefs")
        val filesDir = context.filesDir

        var restored = 0
        ZipInputStream(raw.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                val target = resolveEntry(entry.name, databases, sharedPrefs, filesDir)
                if (target != null) {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        zip.copyTo(out, BUFFER)
                    }
                    restored++
                }
                zip.closeEntry()
            }
        }
        return restored
    }

    /** Relative-path sanitizer: only the three canonical roots may be written. */
    private fun resolveEntry(
        entryName: String,
        databases: File,
        sharedPrefs: File,
        filesDir: File,
    ): File? {
        // Reject traversal attempts before anything else.
        val clean = entryName.removePrefix("/").split('/')
            .filter { it.isNotEmpty() && it != ".." && it != "." }
        if (clean.isEmpty()) return null
        val root = when (clean.first()) {
            "databases" -> databases
            "shared_prefs" -> sharedPrefs
            "files" -> {
                // The download staging dir is transient — a stale APK in the
                // archive must not resurrect itself into the fresh install.
                if (clean.getOrNull(1) == UPDATES_DIR) return null
                filesDir
            }
            else -> return null
        }
        // Walk the remaining segments strictly under the chosen root.
        var current: File = root
        for (segment in clean.drop(1)) {
            if (segment.isBlank()) return null
            current = File(current, segment)
        }
        return if (current.isDirectory) null else current
    }

    // ------------------------------------------------------------------
    // Sources — what gets archived
    // ------------------------------------------------------------------

    private fun collectSources(context: Context): List<Pair<File, String>> {
        val dataDir = File(context.applicationInfo.dataDir)
        val out = mutableListOf<Pair<File, String>>()
        context.getDatabasePath("x").parentFile?.let { dbDir ->
            out += dbDir to "databases"
        }
        File(dataDir, "shared_prefs").takeIf { it.isDirectory }?.let { prefs ->
            out += prefs to "shared_prefs"
        }
        context.filesDir.takeIf { it.isDirectory }?.let { files ->
            out += files to "files"
        }
        return out
    }

    private fun zipAll(zip: ZipOutputStream, sources: List<Pair<File, String>>) {
        sources.forEach { (root, prefix) ->
            root.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    val relative = file.toRelativeString(root)
                    if (prefix == "files" && relative.startsWith("$UPDATES_DIR/")) {
                        return@forEach
                    }
                    zip.putNextEntry(ZipEntry("$prefix/$relative"))
                    file.inputStream().use { it.copyTo(zip, BUFFER) }
                    zip.closeEntry()
                }
        }
    }

    // ------------------------------------------------------------------
    // Sinks — MediaStore (29+) vs the legacy direct file (26–28)
    // ------------------------------------------------------------------

    private inline fun writeViaMediaStore(
        context: Context,
        name: String,
        body: (OutputStream) -> Unit,
    ) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Downloads rejected the backup")
        try {
            resolver.openOutputStream(uri)?.use { raw ->
                body(raw.buffered())
            } ?: error("cannot write to Downloads")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private inline fun writeLegacyFile(
        name: String,
        body: (OutputStream) -> Unit,
    ) {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloads.isDirectory && !downloads.mkdirs()) {
            error("cannot reach the Downloads folder")
        }
        val target = File(downloads, name)
        try {
            target.outputStream().buffered().use(body)
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    /** True when the legacy (< Android 10) direct write can work at all. */
    fun legacyStorageGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 29 ||
            context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * v0.3.20: can the CURRENT install read the shared Downloads collection
     * via MediaStore — the exact ability the post-rollback restore sweep
     * needs to find an archive its pre-uninstall self wrote (a fresh install
     * no longer "owns" that file, so without this grant the sweep answers
     * nothing on Android 10+ and the restore depends on the helper's push).
     *
     *  - Android 8–9: the WRITE grant covers reading the archive file too;
     *  - Android 10–12: READ_EXTERNAL_STORAGE widens the MediaStore query
     *    beyond the app's own contributions;
     *  - Android 13+: the platform stops granting blanket access — the
     *    SAF-picked restore ([restoreBackup] with a picked file) is the
     *    guaranteed route there.
     */
    fun canReadSharedDownloads(context: Context): Boolean = when {
        Build.VERSION.SDK_INT < 29 -> legacyStorageGranted(context)
        Build.VERSION.SDK_INT <= 32 ->
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        else -> false
    }

    /** Where a fresh backup shows up, for the sheet's copy. */
    const val BACKUP_LOCATION_HINT = "Downloads"

    // ------------------------------------------------------------------
    // v0.3.22 — the restore wizard: detection that survives unreadability
    // ------------------------------------------------------------------

    /**
     * The newest unrestored `oneCR-data-backup*.zip` in Downloads, by display
     * name — EVEN when the current install cannot open it. The v0.3.17 sweep
     * only answered when the archive was READABLE, so a fresh install without
     * the Downloads read grant (every Android 10+ reinstall) silently saw
     * "nothing to restore" — the exact "the data can not load" report this
     * release fixes. The wizard's probe asks this second question so it still
     * opens, and its step 3 falls back to the SAF file picker, which needs no
     * permission on any Android version. A "start fresh" dismissal marks the
     * archive restored WITHOUT deleting it — marked names never come back.
     */
    fun backupCandidate(context: Context): String? {
        if (Build.VERSION.SDK_INT >= 29) {
            return runCatching {
                var found: String? = null
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                    "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND " +
                        "${MediaStore.Downloads.IS_PENDING} = 0",
                    arrayOf("$BACKUP_PREFIX%"),
                    "${MediaStore.Downloads.DATE_ADDED} DESC",
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(1) ?: continue
                        if (wasRestored(context, name)) continue
                        found = name
                        break
                    }
                }
                found
            }.getOrNull()
        }
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return downloads
            ?.listFiles { f -> f.isFile && f.name.startsWith(BACKUP_PREFIX) }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .firstOrNull { it.length() > 0L && !wasRestored(context, it.name) }
            ?.name
    }

    // ------------------------------------------------------------------
    // v0.3.23 — post-restore finalization
    // ------------------------------------------------------------------

    /**
     * v0.3.23: the anti-nag sweep after a SUCCESSFUL restore. A helper push
     * restores the helper's held copy, but the timestamped archive in
     * Downloads is a DIFFERENT name — unmarked, it would raise the "Your
     * data is waiting" screen again on the very next launch, nagging a user
     * whose data is already back. After any successful restore this marks
     * every remaining backup candidate restored and deletes the Downloads
     * copies best-effort (the exact [restorePending] cleanup, applied to
     * the whole family). The Settings door never closes either way: a
     * SAF-picked archive restores regardless of markers.
     */
    fun finalizeAllBackups(context: Context) {
        runCatching {
            val names = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                    "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
                    arrayOf("$BACKUP_PREFIX%"),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.let { names += it }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    ?.listFiles { f -> f.isFile && f.name.startsWith(BACKUP_PREFIX) }
                    ?.forEach { names += it.name }
            }
            names.forEach { name ->
                if (!wasRestored(context, name)) markRestored(context, name)
                deleteBackupQuietly(context, name)
            }
        }
    }

    // ------------------------------------------------------------------
    // v0.3.17 — automatic restore: startup discovery + the idempotence marker
    // ------------------------------------------------------------------

    /**
     * A data backup the freshly installed app can actually read, waiting to
     * be restored. [file] is set when the archive is a plain Downloads file
     * (Android 8–9 legacy scan); [uri] is the MediaStore/fallback source.
     */
    data class PendingRestore(val fileName: String, val uri: Uri, val file: File?)

    /**
     * Looks for an unrestored data backup the CURRENT install can actually
     * read. The helper-couriered copy arrives through the restore PUSH (the
     * intent MainActivity handles) — this scan is the belt-and-suspenders
     * sweep for the cases where no push ever came:
     *
     *  - Android 8–9 (legacy storage): the Downloads archive is scanned by
     *    FILE — the same package can re-read its own public files with the
     *    storage grant, so the manual rollback way self-heals here;
     *  - Android 10+: an OWN-FILES MediaStore query — a freshly reinstalled
     *    app no longer owns the pre-uninstall archive (scoped storage
     *    orphans it), so this usually answers nothing and the courier push
     *    is the only reliable route (best effort, never blocks startup).
     *
     * Returns null when there is nothing to restore (or nothing readable).
     */
    fun pendingRestore(context: Context): PendingRestore? {
        // The Downloads archive — best effort, per Android version.
        if (Build.VERSION.SDK_INT >= 29) {
            return latestViaMediaStore(context)
        }
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidates = downloads?.listFiles { f -> f.isFile && f.name.startsWith(BACKUP_PREFIX) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (candidate in candidates) {
            if (candidate.length() == 0L) continue
            if (wasRestored(context, candidate.name)) continue
            return PendingRestore(
                fileName = candidate.name,
                uri = stagingUri(context),
                file = candidate,
            )
        }
        return null
    }

    /**
     * Restores whatever [pendingRestore] found, marks the archive restored,
     * then deletes the Downloads copy best-effort. Returns the restored
     * file count. (The helper's PUSHED archive restores through
     * [restoreBackup] + [markRestored] in MainActivity — same marker, so a
     * replayed push and a startup scan can never restore twice.)
     */
    suspend fun restorePending(context: Context, pending: PendingRestore): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val count = when {
                    pending.file != null -> pending.file.inputStream().use {
                        restoreFromStream(context, it)
                    }

                    else -> context.contentResolver.openInputStream(pending.uri)?.use {
                        restoreFromStream(context, it)
                    } ?: error("cannot open the backup archive")
                }
                if (count == 0) error("the archive is not a oneCR data backup")
                markRestored(context, pending.fileName)
                deleteBackupQuietly(context, pending.fileName)
                count
            }
        }

    // ---- the restore marker (idempotence across replayed pushes) ----

    /**
     * The marker lives in the app-specific EXTERNAL directory — the one
     * private area that is NOT part of the archive (collectSources grabs
     * databases/, shared_prefs/ and files/ only), so restoring can never
     * overwrite it, and a replayed push consults a marker that the restore
     * itself just wrote.
     */
    private fun markerFile(context: Context): File? =
        context.getExternalFilesDir(null)?.let { File(it, "rollback-restore-marker.txt") }

    fun wasRestored(context: Context, fileName: String): Boolean {
        val marker = markerFile(context) ?: return false
        if (!marker.exists()) return false
        return marker.readLines().any { it.trim() == fileName.trim() }
    }

    fun markRestored(context: Context, fileName: String) {
        val marker = markerFile(context) ?: return
        runCatching {
            marker.parentFile?.mkdirs()
            marker.appendText(fileName.trim() + "\n")
        }
    }

    /** Best-effort delete of a Downloads archive after a successful restore. */
    fun deleteBackupQuietly(context: Context, fileName: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(fileName),
                )
            } else {
                @Suppress("DEPRECATION")
                val target = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    fileName,
                )
                target.delete()
            }
        }
    }

    private fun latestViaMediaStore(context: Context): PendingRestore? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            val resolver = context.contentResolver
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
                arrayOf("$BACKUP_PREFIX%"),
                "${MediaStore.Downloads.DATE_ADDED} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (wasRestored(context, name)) continue
                    val id = cursor.getLong(0)
                    val uri = android.content.ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        id,
                    )
                    // v0.3.20: prove the archive is actually openable BEFORE
                    // promising a restore. A scoped-storage orphan this fresh
                    // install cannot read (Android hides other apps' Downloads
                    // files without the media grant) used to surface as a
                    // restore that failed at the first byte — now the sweep
                    // just moves on to the next candidate or answers null.
                    val readable = runCatching {
                        resolver.openInputStream(uri)?.use { stream ->
                            // One byte read is enough — the zip validity check
                            // happens inside restoreFromStream anyway.
                            stream.read() >= 0
                        } ?: false
                    }.getOrDefault(false)
                    if (!readable) continue
                    return@runCatching PendingRestore(fileName = name, uri = uri, file = null)
                }
                null
            }
        }.getOrNull()
    }

    /**
     * The FileProvider URI for the private staging copy — the payload the
     * rollback helper couriers. The authority matches the manifest's
     * ${applicationId}.fileprovider.
     */
    fun stagingUri(context: Context): Uri =
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            stagingFile(context),
        )

    /**
     * v0.3.17: relaunches oneCR with a fresh process — the only way restored
     * SharedPreferences are actually read, since Android caches them per
     * process. The launch intent goes out first (new task, old task cleared),
     * then the old process drops itself; the system brings the new one up
     * from the intent. After a successful automatic restore this is the last
     * step: the user re-lands inside their recordings, settings intact.
     */
    fun restartProcess(context: Context) {
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            intent?.addFlags(
                android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK,
            )
            if (intent != null) context.startActivity(intent)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
            { Runtime.getRuntime().exit(0) },
            300,
        )
    }
}
