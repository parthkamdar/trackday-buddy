package com.trackdaybuddy.app.ui

/**
 * What a session log is called once it has left the phone.
 *
 * On the phone a session is `20261108-112319.tdblog` — the moment capture started, and
 * nothing else. That is enough when every log comes from one phone. It stops being
 * enough the day four of them arrive in one downloads folder from three riders, because
 * nothing in the name says which phone wrote which.
 *
 * The scheme is
 *
 * ```
 * tdb_<stamp>_<device>_<phoneId>_<build>.tdblog
 * tdb_20261108-112319_Google-Pixel-10_k7q2_5a9c1c6-share.tdblog
 * ```
 *
 * and each field is there for a reason:
 *
 *  - **`tdb_`** so a search for `tdb_` in a downloads folder finds every log and nothing
 *    else. Messaging apps drop documents in beside photos and voice notes.
 *  - **`<stamp>`** first, unchanged from the on-phone name, so a folder sorted by name is
 *    sorted by time, and so the rider can still match a shared file to the row he saw on
 *    the phone. It is local time, as on the phone.
 *  - **`<device>`** is manufacturer and model from the session's own manifest — the
 *    device profile the session was recorded under, not whatever phone shares it. In
 *    practice they are the same phone, since sessions never move between installs, but
 *    the manifest is the record and the name should agree with it.
 *  - **`<phoneId>`** is a random four-character id made once per install
 *    (`InstallId`). It is the only field that tells two riders apart: everyone is handed
 *    the same APK, so the build stamp is identical across all of them, and two friends
 *    with the same model would otherwise produce names that differ only in the time. It
 *    carries no personal information and is shown on the main screen, so the rider can
 *    note which id is whose when he hands the phone back.
 *  - **`<build>`** is the part of the manifest's `appVersion` after the `+`: the commit,
 *    plus `-dirty.<hash>` for an uncommitted build and the build type's suffix
 *    (`-share`, `-probe`). It names the code that wrote the bytes.
 *
 * Everything is reduced to `[A-Za-z0-9.-]`, with `_` reserved as the field separator, so
 * the name survives every messaging app, every filesystem and a content URI without
 * escaping, and so it can be split back into its fields. Fields that could not be read
 * say so (`unknown-device`, `unknown-build`) rather than being dropped, because a name
 * with a missing field silently shifts every field after it.
 *
 * **What is inside the log does not change.** This is only the name of the copy that is
 * sent; the file on the phone keeps its own name, which `SessionCatalog` parses.
 */
internal object ShareName {

    const val PREFIX: String = "tdb"
    const val LOG_EXTENSION: String = ".tdblog"
    const val BUNDLE_EXTENSION: String = ".zip"

    const val UNKNOWN_DEVICE: String = "unknown-device"
    const val UNKNOWN_BUILD: String = "unknown-build"
    const val UNKNOWN_STAMP: String = "unknown-time"

    /** Long enough for any real model name; short enough that a name stays readable. */
    private const val MAX_FIELD = 32

    /**
     * The name for one session.
     *
     * @param onPhoneName the file's own name, e.g. `20261108-112319.tdblog`.
     * @param manufacturer from the manifest's device identity, or null if unreadable.
     * @param model as [manufacturer].
     * @param appVersion the manifest's `appVersion`, e.g. `0.1.0-phase0+5a9c1c6-share`.
     * @param phoneId this install's id.
     */
    fun forSession(
        onPhoneName: String,
        manufacturer: String?,
        model: String?,
        appVersion: String?,
        phoneId: String,
    ): String = listOf(
        PREFIX,
        stamp(onPhoneName),
        device(manufacturer, model),
        clean(phoneId).ifEmpty { "nophoneid" },
        build(appVersion),
    ).joinToString("_") + LOG_EXTENSION

    /**
     * The name for several sessions sent as one zip.
     *
     * Named for the newest session in it, because that is the one just recorded and the
     * one the rider is waiting for, and carrying the count so a zip of two is not
     * mistaken for a zip of five. No build field: sessions in one zip can come from
     * different builds, and each entry inside carries its own.
     */
    fun forBundle(
        newestOnPhoneName: String,
        manufacturer: String?,
        model: String?,
        phoneId: String,
        count: Int,
    ): String = listOf(
        PREFIX,
        stamp(newestOnPhoneName),
        device(manufacturer, model),
        clean(phoneId).ifEmpty { "nophoneid" },
        "$count-sessions",
    ).joinToString("_") + BUNDLE_EXTENSION

    /** The on-phone stem, which is already `yyyyMMdd-HHmmss`. */
    internal fun stamp(onPhoneName: String): String =
        clean(onPhoneName.removeSuffix(LOG_EXTENSION)).ifEmpty { UNKNOWN_STAMP }

    /**
     * `Google-Pixel-10`, `samsung-SM-N970F`.
     *
     * The manufacturer is dropped when the model already starts with it, which some
     * vendors do (`OnePlus` / `OnePlus 12`), so the name does not stutter.
     */
    internal fun device(manufacturer: String?, model: String?): String {
        val m = clean(model.orEmpty())
        val maker = clean(manufacturer.orEmpty())
        val joined = when {
            m.isEmpty() && maker.isEmpty() -> return UNKNOWN_DEVICE
            m.isEmpty() -> maker
            maker.isEmpty() -> m
            m.startsWith(maker, ignoreCase = true) -> m
            else -> "$maker-$m"
        }
        return joined.take(MAX_FIELD).trimEnd('-', '.')
    }

    /** Everything after the `+` in the version name — the build stamp. */
    internal fun build(appVersion: String?): String {
        val stamp = appVersion?.substringAfter('+', missingDelimiterValue = appVersion)
        return clean(stamp.orEmpty()).take(MAX_FIELD).trimEnd('-', '.').ifEmpty { UNKNOWN_BUILD }
    }

    /**
     * Reduces [raw] to `[A-Za-z0-9.-]`: anything else becomes `-`, runs collapse, and
     * the ends are trimmed. `_` is the field separator, so it is never allowed through.
     */
    internal fun clean(raw: String): String {
        val out = StringBuilder(raw.length)
        for (c in raw.trim()) {
            val ok = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-'
            val next = if (ok) c else '-'
            if (next == '-' && out.isNotEmpty() && out.last() == '-') continue
            out.append(next)
        }
        return out.toString().trim('-', '.')
    }

    /** Whether [name] could have come from this object. The provider serves nothing else. */
    fun isShareable(name: String): Boolean =
        name.startsWith(PREFIX + "_") &&
            (name.endsWith(LOG_EXTENSION) || name.endsWith(BUNDLE_EXTENSION)) &&
            name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" } &&
            !name.contains("..")
}
