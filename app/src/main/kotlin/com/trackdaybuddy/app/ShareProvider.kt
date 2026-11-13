package com.trackdaybuddy.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.trackdaybuddy.app.ui.ShareName
import java.io.File
import java.io.FileNotFoundException

/**
 * Hands a session log to whichever app the rider picks in the share sheet.
 *
 * This is what androidx's `FileProvider` does, written out, because this app has no
 * androidx and adding the dependency would also mean editing the version catalog — for
 * one class whose whole job is forty lines. It behaves the same way where it matters:
 *
 *  - **Not exported.** No app can open a URI here unless this app granted it, per share,
 *    with `FLAG_GRANT_READ_URI_PERMISSION` ([SessionShare]). The grant lasts as long as
 *    the receiving activity and is never persistable.
 *  - **One directory, flat, read-only.** It serves only files in [directory] — a cache
 *    folder [SessionShare] fills with copies named for sending — and nothing else: not
 *    the sessions directory, not the device profile, nothing reachable by `..`. A URI is
 *    exactly one path segment, the segment must be a name [ShareName] could have made,
 *    and the resolved file must sit directly in that folder. Mode must be `r`.
 *  - **Answers `query` with the two columns receivers ask for**, `_display_name` and
 *    `_size`. WhatsApp, Gmail and Drive all read the display name from here rather than
 *    from the URI, and several refuse a stream whose size they cannot learn.
 *
 * No `file_paths` XML exists, because that is a `FileProvider` configuration format;
 * the equivalent scoping is [resolve], and it is narrower than `<cache-path>` would be.
 *
 * The authority is `<applicationId>.files`, placed in the manifest from the build's own
 * application id, so the debug and `probe` installs can live on one phone —
 * two providers claiming one authority is an install failure.
 */
public class ShareProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolve(uri) ?: return null
        val wanted = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        // Only the columns we can answer, in the order asked — a receiver that asks for
        // something else gets a cursor without it rather than a crash.
        val columns = wanted.filter {
            it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE
        }.toTypedArray()
        val row = columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                else -> file.length()
            }
        }.toTypedArray()
        return MatrixCursor(columns, 1).apply { addRow(row) }
    }

    override fun getType(uri: Uri): String? = resolve(uri)?.let { mimeType(it.name) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only: mode '$mode' refused")
        val file = resolve(uri) ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only")

    /**
     * The file a URI names, or null for anything that is not one of ours.
     *
     * Every check here is a refusal of something specific: a second path segment, a name
     * [ShareName] would never produce, and — belt and braces, since the name check already
     * rules out separators — a canonical path that is not directly inside [directory].
     */
    private fun resolve(uri: Uri): File? {
        val context = context ?: return null
        if (uri.authority != authority(context)) return null
        val segments = uri.pathSegments
        if (segments.size != 1) return null
        val name = segments[0]
        if (!ShareName.isShareable(name)) return null
        val dir = directory(context).canonicalFile
        val file = File(dir, name).canonicalFile
        if (file.parentFile != dir || !file.isFile) return null
        return file
    }

    public companion object {
        /** Where [SessionShare] puts the copies it sends, and the only place served. */
        public fun directory(context: Context): File = File(context.cacheDir, "share")

        public fun authority(context: Context): String = context.packageName + ".files"

        public fun uriFor(context: Context, file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(file.name)
                .build()

        /**
         * `application/octet-stream` for a log, because a `.tdblog` is our own binary
         * format and claiming anything more specific would invite a receiver to try to
         * open it.
         *
         * This once said "every target that accepts documents accepts octet-stream".
         * That is wrong, and was measured wrong on a Pixel 10 on 2026-11-13: `pm
         * query-activities -a android.intent.action.SEND -t application/octet-stream`
         * returns messaging, mail and cloud apps and **no file manager**, with both
         * Files by Google and DocumentsUI installed. `application/zip` is no better.
         * So the share sheet offers no way to put the file on the phone's own storage,
         * and saving is done through `ACTION_CREATE_DOCUMENT` instead — which the
         * picker answers directly, whatever is installed. See `MainActivity.save`.
         */
        public fun mimeType(name: String): String =
            if (name.endsWith(ShareName.BUNDLE_EXTENSION)) "application/zip" else "application/octet-stream"
    }
}
