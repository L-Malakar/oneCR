package com.lmalakar.onecr.update

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * v0.3.16 — the rollback data lifeline.
 *
 * An UPDATE keeps every byte of app data (Android replaces the APK in place);
 * a rollback of the helper/manual kinds must UNINSTALL first, and Android
 * deletes an app's whole private storage with it. The user asked for update-
 * like safety on rollback, so before any destructive rollback step oneCR
 * archives its own data into the PUBLIC Downloads folder — the one place
 * that survives the uninstall — as
 *
 *     oneCR-data-backup-<version>-<timestamp>.zip
 *
 * with the canonical relative layout
 *
 *     databases/…        (SQLite databases, -wal/-shm included)
 *     shared_prefs/…     (every preference file)
 *     files/…            (recordings + journals, logs, models, the embedded-
 *                         ADB identity — everything under filesDir except
 *                         the transient files/updates download staging)
 *
 * The same class can restore such an archive back into the app's private
 * directories (Settings → Version → Restore a data backup). That is what
 * makes the helper/manual rollback recoverable: the OLD build cannot import
 * anything (frozen GitHub releases carry no restore code), but the moment
 * the user moves forward again — to this release or newer — one tap puts
 * every recording, setting and log back where it was.
 *
 * Storage routing: API 29+ writes into MediaStore.Downloads (no permission
 * needed under scoped storage); API 26–28 writes the file directly, which
 * needs the legacy WRITE_EXTERNAL_STORAGE grant (declared maxSdkVersion 28).
 * The BRIDGE rollback never needs any of this — `pm install -r -d` downgrades
 * in place and Android keeps the data by itself.
 */
object RollbackDataBackup {

    /** Outcome of one backup attempt, for the sheet's status line. */
    sealed interface BackupState {
        data object Idle : BackupState
        data object Creating : BackupState
        /** [name] is the display name in Downloads (null = legacy path kept quiet). */
        data class Done(val fileName: String) : BackupState
        data class Failed(val message: String) : BackupState
    }

    private const val BACKUP_PREFIX = "oneCR-data-backup"
    /** Download staging for APKs — transient, never archived. */
    private const val UPDATES_DIR = "updates"
    private const val BUFFER = 64 * 1024

    /**
     * Archives the app's data into Downloads. Returns the archive's file
     * name on success (MediaStore keeps the display name even though the
     * real file lives behind a content URI).
     */
    suspend fun createBackup(context: Context, currentVersion: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                val name = "$BACKUP_PREFIX-v${currentVersion.replace('.', '.')}-$stamp.zip"
                val sources = collectSources(context)
                if (sources.isEmpty()) {
                    error("nothing to back up — the app has no data yet")
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    writeViaMediaStore(context, name) { zip ->
                        zipAll(zip, sources)
                    }
                } else {
                    writeLegacyFile(name) { zip ->
                        zipAll(zip, sources)
                    }
                }
                name
            }
        }

    /**
     * Restores a backup archive (picked through SAF) into the app's private
     * directories. Everything the archive contains is copied back; existing
     * files with the same path are replaced. The caller restarts the process
     * afterwards — cached SharedPreferences are only re-read on a fresh one.
     */
    suspend fun restoreBackup(context: Context, archiveUri: Uri): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dataDir = File(context.applicationInfo.dataDir)
                val databases = context.getDatabasePath("x").parentFile ?: File(dataDir, "databases")
                val sharedPrefs = File(dataDir, "shared_prefs")
                val filesDir = context.filesDir

                var restored = 0
                context.contentResolver.openInputStream(archiveUri)?.use { raw ->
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
                } ?: error("cannot open the selected backup")
                if (restored == 0) error("the selected file is not a oneCR data backup")
                restored
            }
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
        zip.use { out ->
            sources.forEach { (root, prefix) ->
                root.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file ->
                        val relative = file.toRelativeString(root)
                        if (prefix == "files" && relative.startsWith("$UPDATES_DIR/")) {
                            return@forEach
                        }
                        out.putNextEntry(ZipEntry("$prefix/$relative"))
                        file.inputStream().use { it.copyTo(out, BUFFER) }
                        out.closeEntry()
                    }
            }
        }
    }

    // ------------------------------------------------------------------
    // Sinks — MediaStore (29+) vs the legacy direct file (26–28)
    // ------------------------------------------------------------------

    private inline fun writeViaMediaStore(
        context: Context,
        name: String,
        body: (ZipOutputStream) -> Unit,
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
                ZipOutputStream(raw.buffered()).use(body)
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
        body: (ZipOutputStream) -> Unit,
    ) {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloads.isDirectory && !downloads.mkdirs()) {
            error("cannot reach the Downloads folder")
        }
        val target = File(downloads, name)
        try {
            ZipOutputStream(target.outputStream().buffered()).use(body)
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

    /** Where a fresh backup shows up, for the sheet's copy. */
    const val BACKUP_LOCATION_HINT = "Downloads"
}
