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
 * A twelve-line stand-in for androidx FileProvider (v0.3.13).
 *
 * The helper pulls in no AndroidX on purpose — the whole app is a single
 * activity — but the system package installer will only accept the rollback
 * APK through a content URI (raw file:// URIs are refused since API 24).
 * This provider serves the one file the helper owns: filesDir/<name>, read
 * only, only with an explicit grantUriPermissions grant oneCR's hand-off or
 * the helper itself attaches to the install intent.
 */
class ApkContentProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only provider")
        val name = uri.lastPathSegment ?: throw SecurityException("no file requested")
        // Last-segment only, basename-stripped: the authority IS the root.
        val file = File(requireNotNull(context).filesDir, File(name).name)
        if (!file.exists() || file.length() == 0L) {
            throw IllegalStateException("rollback APK missing: ${file.name}")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    /** Minimal metadata query — the installer reads _display_name and _size. */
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

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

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

        /** The content URI the installer reads [file] through. */
        fun uriFor(context: Context, file: File): Uri =
            Uri.parse("content://$AUTHORITY/${Uri.encode(file.name)}")
    }
}
