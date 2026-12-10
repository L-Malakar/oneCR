package com.lmalakar.onecr.rollbackhelper

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * The read-only door to the two files the helper holds (v2.0).
 *
 * Serves `filesDir/<name>` for exactly two names — the rollback APK and the
 * data backup zip — through content URIs. The system package installer
 * (step 2) and oneCR's restore push (step 3) both read through here, each
 * with an explicit FLAG_GRANT_READ_URI_PERMISSION on the individual intent;
 * there is no other way in.
 *
 * No AndroidX on purpose — the whole helper stays dependency-free — so this
 * is a hand-rolled stand-in for FileProvider, same as v1.x carried.
 */
class HeldFilesProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only provider")
        val name = uri.lastPathSegment ?: throw SecurityException("no file requested")
        // Last segment only, basename-stripped: the authority IS the root.
        val file = File(requireNotNull(context).filesDir, File(name).name)
        if (!file.exists() || file.length() == 0L) {
            throw IllegalStateException("held file missing: ${file.name}")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    /** Minimal metadata query — installers and SAF readers want name+size. */
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val name = uri.lastPathSegment ?: ""
        val file = File(requireNotNull(context).filesDir, File(name).name)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = MatrixCursor(cols)
        row.addRow(cols.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        })
        return row
    }

    override fun getType(uri: Uri): String {
        // The APK feeds the system installer; the zip feeds oneCR's restore.
        return when (uri.lastPathSegment?.substringAfterLast('.')?.lowercase()) {
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.lmalakar.onecr.rollbackhelper.apk"

        /** The content URI [file] (a filesDir child) is served through. */
        fun uriFor(context: Context, file: File): Uri =
            Uri.parse("content://$AUTHORITY/${Uri.encode(file.name)}")
    }
}
