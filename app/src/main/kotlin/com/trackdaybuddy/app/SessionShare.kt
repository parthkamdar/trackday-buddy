package com.trackdaybuddy.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import com.trackdaybuddy.app.ui.ShareName
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.SessionManifest
import java.io.File
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Getting a session off the phone, for someone who has never heard of adb.
 *
 * Sessions live in app-private external storage, which on Android 11 and later no file
 * manager can reach. So until this existed, a friend could record a perfect ride and
 * the data was unreachable. Now: copy it, under a name that identifies it
 * ([ShareName]), into the one folder [ShareProvider] serves, and hand the system share
 * sheet a content URI with a read grant. The rider's friend picks WhatsApp, Drive,
 * Telegram, Gmail or Files — whatever they use — and nothing here names a destination.
 *
 * **Why a copy rather than serving the session file in place.** The provider can then
 * serve exactly one flat folder that holds nothing but files made for sending, and the
 * shared name can differ from the on-phone name without a lookup table. A city ride is
 * 5–40 MB; copying that takes well under a second, and the copies are in the cache,
 * which the system reclaims under pressure. Copies older than [STALE_MS] are deleted on
 * the next share — not every share, because a receiver like Drive can still be reading
 * the last one in the background.
 *
 * **One session is sent as itself; several are sent as one `.zip`.** A single log needs
 * no unpacking and `tdb` reads it as it arrives. For several, one zip is simpler for the
 * person sending: one attachment that either arrives or does not, rather than four of
 * which one can be silently dropped by a messaging app's per-message limit — and DEFLATE
 * takes about a third off (8.14 MB to 5.16 MB on `road-bangalore-pocket-20261028`,
 * measured with gzip, the same algorithm), which matters on mobile data. Each entry
 * inside carries its own [ShareName], so unpacking loses nothing.
 *
 * Runs file work on the caller's thread; call [prepare] off the main thread.
 */
internal object SessionShare {

    /** A copy ready to send. */
    data class Prepared(val file: File, val mimeType: String, val subject: String)

    private const val STALE_MS = 24L * 60 * 60 * 1000

    /**
     * Copies [sessions] (on-phone files, newest first) into the share folder.
     *
     * @throws java.io.IOException when the copy cannot be made, typically a full disk.
     */
    fun prepare(context: Context, sessions: List<File>, subject: String): Prepared {
        require(sessions.isNotEmpty()) { "nothing to send" }
        val dir = ShareProvider.directory(context).apply { mkdirs() }
        dropStale(dir)
        val phoneId = InstallId.get(context)
        val described = sessions.map { describe(it, phoneId) }

        if (described.size == 1) {
            val one = described.single()
            val out = File(dir, one.sharedName)
            val partial = File(dir, out.name + ".part")
            try {
                one.source.copyTo(partial, overwrite = true)
                out.delete()
                if (!partial.renameTo(out)) throw java.io.IOException("could not finish ${out.name}")
            } finally {
                partial.delete()
            }
            return Prepared(out, ShareProvider.mimeType(out.name), subject)
        }

        val newest = described.first()
        val out = File(
            dir,
            ShareName.forBundle(
                newestOnPhoneName = newest.source.name,
                manufacturer = newest.manufacturer,
                model = newest.model,
                phoneId = phoneId,
                count = described.size,
            ),
        )
        writeBundle(described.map { it.source to it.sharedName }, out)
        return Prepared(out, ShareProvider.mimeType(out.name), subject)
    }

    /**
     * Zips [entries] (file, name inside the zip) into [out], atomically.
     *
     * Written to `<out>.part` and renamed only when complete, so the provider can never
     * serve half a zip: `.part` is not a name `ShareName.isShareable` accepts. No Android
     * types, so `SessionShareTest` checks the bytes survive the round trip.
     */
    fun writeBundle(entries: List<Pair<File, String>>, out: File) {
        val partial = File(out.parentFile, out.name + ".part")
        try {
            ZipOutputStream(partial.outputStream().buffered()).use { zip ->
                for ((source, name) in entries) {
                    zip.putNextEntry(ZipEntry(name).apply { time = source.lastModified() })
                    source.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            if (!partial.renameTo(out)) throw java.io.IOException("could not finish ${out.name}")
        } finally {
            partial.delete()
        }
    }

    /** What one session will be called, read from its own manifest. */
    data class Described(
        val source: File,
        val sharedName: String,
        val manufacturer: String?,
        val model: String?,
    )

    fun describe(session: File, phoneId: String): Described {
        val manifest = readManifest(session)
        val identity = manifest?.deviceProfile?.device
        return Described(
            source = session,
            sharedName = ShareName.forSession(
                onPhoneName = session.name,
                manufacturer = identity?.manufacturer,
                model = identity?.model,
                appVersion = manifest?.appVersion,
                phoneId = phoneId,
            ),
            manufacturer = identity?.manufacturer,
            model = identity?.model,
        )
    }

    /**
     * The first manifest record, or null if the log has none we can read.
     *
     * The writer puts it first; looking at the first few records rather than one is
     * cheap insurance against that ever changing, and stops long before the sensor data.
     */
    private fun readManifest(session: File): SessionManifest? = runCatching {
        LogReader.open(session).use { reader ->
            reader.records().take(MANIFEST_SEARCH_RECORDS)
                .filterIsInstance<LogRecord.Manifest>()
                .firstOrNull()
                ?.let { SessionManifest.fromJson(it.json) }
        }
    }.getOrNull()

    private const val MANIFEST_SEARCH_RECORDS = 8

    /** The share sheet, with a read grant on exactly this one file. */
    fun chooser(context: Context, prepared: Prepared, title: String): Intent {
        val uri = ShareProvider.uriFor(context, prepared.file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = prepared.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, prepared.subject)
            // The grant travels on the ClipData; set it explicitly rather than relying on
            // the framework migrating EXTRA_STREAM, so the chosen target is granted too.
            clipData = ClipData.newRawUri(prepared.file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun dropStale(dir: File) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || now - f.lastModified() > STALE_MS) f.delete()
        }
    }
}

/**
 * A short random id for this install of the app, made once and kept.
 *
 * The one thing that tells two riders' files apart when they all run the same APK on
 * the same model of phone — see [ShareName]. Random rather than derived from anything
 * on the phone, so it identifies nothing but the install: no IMEI, no account, no
 * Android ID. Four characters from an alphabet without look-alikes (no 0/o, 1/l/i), so
 * it can be read off the screen and written on a piece of tape.
 *
 * Kept in internal storage. `allowBackup` is false, so uninstalling and reinstalling
 * makes a new id; that is correct, since a reinstall is a new device profile too.
 */
internal object InstallId {

    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
    private const val LENGTH = 4

    @Volatile private var cached: String? = null

    @Synchronized
    fun get(context: Context): String {
        cached?.let { return it }
        val file = File(context.filesDir, "install-id")
        val existing = runCatching { file.readText().trim() }.getOrNull()
            ?.takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
        val id = existing ?: run {
            val random = SecureRandom()
            val made = (1..LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
            runCatching { file.writeText(made) }
            made
        }
        cached = id
        return id
    }
}
