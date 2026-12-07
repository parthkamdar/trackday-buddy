package com.trackdaybuddy.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackdaybuddy.app.ui.AttemptText
import com.trackdaybuddy.app.ui.SessionListItem
import com.trackdaybuddy.app.ui.SessionSummary
import com.trackdaybuddy.app.ui.SummaryCodec
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.session.SessionCatalog
import com.trackdaybuddy.core.session.SessionEntry
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * The list of recordings, and what can be done to one: send it, save it, delete it.
 *
 * It is the old activity's session section with the views taken out. The row's wording is
 * decided by `ui/SessionListItem`; this class lists the folder, keeps each ride's
 * summary, and runs the share and save flows.
 *
 * **Summaries are never worked out while a recording is running.** Reading a 35 MB log
 * and running the debrief is real CPU, the phone is in a breast pocket in 40 degree heat
 * and thermal headroom is a feature (handbook/00 derived rule 5), and the rows can wait.
 */
internal class SessionsController(
    private val activity: ComponentActivity,
    private val sessionsDir: () -> File,
    private val isRecording: () -> Boolean,
    private val riderLabel: () -> String?,
    private val log: (String) -> Unit,
) {

    class Row(val entry: SessionEntry, val item: SessionListItem)

    var rows: List<Row> by mutableStateOf(emptyList())
        private set

    /** Files in the folder that are not recordings, named so the rider can see them. */
    val unreadable = mutableStateListOf<String>()

    var message: String? by mutableStateOf(null)
        private set

    /** A share or save is being prepared. */
    var busy: Boolean by mutableStateOf(false)
        private set

    private val summaries = mutableStateMapOf<String, SessionSummary>()
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "session-summaries").apply { isDaemon = true } }
    private val queued = HashSet<String>()
    private var pendingSave: File? = null

    private val saveLauncher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val source = pendingSave
        pendingSave = null
        val target = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || target == null) return@registerForActivityResult
        if (source == null || !source.isFile) {
            message = activity.getString(R.string.save_failed, "the prepared copy is gone")
            return@registerForActivityResult
        }
        thread(name = "save-write") {
            val outcome = runCatching {
                activity.contentResolver.openOutputStream(target)?.use { out ->
                    source.inputStream().use { it.copyTo(out) }
                } ?: error("the picker gave nothing to write to")
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                outcome
                    .onSuccess {
                        log("\nSaved ${source.name} (${source.length()} bytes)")
                        message = activity.getString(R.string.save_done, source.name)
                    }
                    .onFailure {
                        message = activity.getString(R.string.save_failed, it.message ?: it.javaClass.simpleName)
                    }
            }
        }
    }

    /** Re-read the folder. Cheap; called when the list comes into view and after changes. */
    fun refresh() {
        val catalog = SessionCatalog.ofDirectory(sessionsDir(), zone)
        if (!isRecording()) {
            for (name in catalog.staleAttempts) File(sessionsDir(), name).delete()
        }
        unreadable.clear()
        unreadable.addAll(catalog.unreadable)
        rows = catalog.entries.map { entry ->
            Row(
                entry,
                SessionListItem.of(
                    entry = entry,
                    summary = summaries[entry.fileName],
                    zone = zone,
                    attemptReason = entry.attempt?.let { activity.getString(AttemptText.reason(it)) },
                ),
            )
        }
        if (!isRecording()) {
            for (entry in catalog.entries) {
                if (!entry.isEmpty && entry.attempt == null) summarise(entry)
            }
        }
    }

    private fun summarise(entry: SessionEntry) {
        val file = File(sessionsDir(), entry.fileName)
        val key = cacheKey(file)
        if (summaries.containsKey(entry.fileName)) return
        val cached = cacheFile(entry.fileName).takeIf { it.isFile }
            ?.let { runCatching { SummaryCodec.decode(key, it.readText()) }.getOrNull() }
        if (cached != null) {
            summaries[entry.fileName] = cached
            return
        }
        if (!queued.add(entry.fileName)) return
        worker.execute {
            val summary = if (isRecording()) null else runCatching { compute(file) }.getOrNull()
            activity.runOnUiThread {
                queued.remove(entry.fileName)
                if (summary != null && !activity.isDestroyed) {
                    summaries[entry.fileName] = summary
                    runCatching {
                        cacheFile(entry.fileName).apply { parentFile?.mkdirs() }
                            .writeText(SummaryCodec.encode(key, summary))
                    }
                    refreshRowsOnly()
                }
            }
        }
    }

    private fun refreshRowsOnly() {
        rows = rows.map { row ->
            val s = summaries[row.entry.fileName]
            if (s == null || row.item.lapsText != null) {
                row
            } else {
                Row(
                    row.entry,
                    SessionListItem.of(row.entry, s, zone, null),
                )
            }
        }
    }

    private fun compute(file: File): SessionSummary? {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull() ?: return null
        val match = TrackMatch.nearest(TrackStore(activity).all(), first.geo)
        val result = DebriefPipeline.run(session, match?.track, MetricExposure.IN_USE)
        val card = result.debrief.card
        return SessionSummary(
            place = match?.takeIf { it.isPlausible }?.track?.name,
            lapCount = card.totalLaps,
            cleanLapCount = card.cleanLaps,
            bestLapSeconds = card.bestLapSeconds,
            rideSeconds = session.durationSeconds,
        )
    }

    /** A log, a build and a size and time that all have to match for a summary to be reused. */
    private fun cacheKey(file: File) =
        "${file.length()}:${file.lastModified()}:${BuildConfig.VERSION_NAME}"

    private fun cacheFile(name: String) = File(File(activity.filesDir, "summaries"), "$name.txt")

    fun dismissMessage() {
        message = null
    }

    // ---- Send, save, delete -------------------------------------------------------

    fun fileOf(entry: SessionEntry) = File(sessionsDir(), entry.fileName)

    fun send(entries: List<SessionEntry>) {
        if (busy || isRecording() || entries.isEmpty()) return
        val label = if (entries.size == 1) {
            entries.first().label(zone)
        } else {
            "${entries.size} × " + entries.last().label(zone) + " … " + entries.first().label(zone)
        }
        prepare(entries.map(::fileOf), label) { prepared ->
            log("\nSending ${prepared.file.name} (${prepared.file.length()} bytes)")
            try {
                activity.startActivity(
                    SessionShare.chooser(activity, prepared, activity.getString(R.string.share_chooser_title)),
                )
            } catch (_: ActivityNotFoundException) {
                message = activity.getString(R.string.share_no_app)
            }
        }
    }

    fun save(entry: SessionEntry) {
        if (busy || isRecording()) return
        prepare(listOf(fileOf(entry)), entry.label(zone)) { prepared ->
            pendingSave = prepared.file
            try {
                saveLauncher.launch(
                    Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(prepared.mimeType)
                        .putExtra(Intent.EXTRA_TITLE, prepared.file.name),
                )
            } catch (_: ActivityNotFoundException) {
                pendingSave = null
                message = activity.getString(R.string.save_chooser_unavailable)
            }
        }
    }

    private fun prepare(files: List<File>, label: String, then: (SessionShare.Prepared) -> Unit) {
        busy = true
        message = null
        val who = listOfNotNull(riderLabel(), "${Build.MANUFACTURER} ${Build.MODEL}").joinToString(", ")
        val subject = activity.getString(R.string.share_subject, who, label)
        thread(name = "share-prepare") {
            val prepared = runCatching { SessionShare.prepare(activity, files, subject) }
            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                prepared
                    .onSuccess(then)
                    .onFailure {
                        message = activity.getString(R.string.share_failed, it.message ?: it.javaClass.simpleName)
                    }
            }
        }
    }

    fun delete(entry: SessionEntry) {
        if (isRecording()) return
        val file = fileOf(entry)
        val deleted = file.delete() || !file.exists()
        SessionCache.forget(file.absolutePath)
        cacheFile(entry.fileName).delete()
        summaries.remove(entry.fileName)
        log("\nDeleted ${file.name}: $deleted")
        if (!deleted) message = activity.getString(R.string.delete_failed, entry.label(zone))
        refresh()
    }

    fun onDestroy() {
        worker.shutdownNow()
    }
}
