package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.SectorTimes
import com.trackdaybuddy.core.track.SectorTiming
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackSegmentation
import com.trackdaybuddy.core.track.TrackTrace
import com.trackdaybuddy.core.track.TrackTraceBuilder
import com.trackdaybuddy.format.track.TrackDefinition

/**
 * Every stage from an ingested session to a debrief, wired once.
 *
 * There are three callers now — `tdb debrief`, `tdb corners` and the phone — and each
 * of them needs laps, then a track frame, then a segmentation, then a trace, then a
 * corner table, then findings, in that order and with the same decisions at each step.
 * Wiring that three times is how the phone and the harness come to disagree about the
 * same session, which is the one failure that would make every number in this app
 * unfalsifiable.
 *
 * Nothing here computes anything. It is the order of the stages, and what happens when
 * one of them cannot run.
 */
public object DebriefPipeline {

    /**
     * What came out, and what did not.
     *
     * A session with no centreline still has laps and still has a debrief — a thinner
     * one. Rather than returning null, the stages that could not run are null and
     * [limitations] says why, so the caller shows what there is instead of nothing.
     */
    public data class Result(
        public val laps: LapSet,
        public val frame: TrackFrame?,
        public val segmentation: TrackSegmentation?,
        public val trace: TrackTrace?,
        public val table: MetricTable,
        public val sectors: SectorTimes?,
        public val debrief: Debrief,
        /** Rider-facing sentences about what this session could not be told. */
        public val limitations: List<String>,
    )

    /**
     * Run the whole thing.
     *
     * @param track must carry a start/finish line; without one there are no laps and
     *   there is nothing to debrief. [run] returns null in that case rather than
     *   inventing a line, which is a rule the whole project turns on
     *   (docs/00-principles.md P6).
     */
    public fun run(session: Session, track: TrackDefinition): Result? {
        val startFinish = track.startFinish ?: return null

        val laps = LapDetector.detect(session, startFinish)
        val limitations = mutableListOf<String>()

        val frame = TrackFrame.of(track, session.frame)
        if (frame == null) {
            limitations += "This track has no centreline, so there is nothing to say " +
                "about corners. Lap and sector times still work."
        }

        val segmentation = frame?.let { AutoSectors.segment(it) }
        val trace = frame?.let { TrackTraceBuilder.build(session, laps, it) }
        val table = if (trace != null && segmentation != null) {
            CornerMetrics.build(trace, segmentation)
        } else {
            emptyTable()
        }
        val sectors = if (trace != null && segmentation != null) {
            SectorTiming.analyse(trace, AutoSectors.sectors(segmentation))
        } else {
            null
        }

        if (laps.cleanLaps.isEmpty()) {
            limitations += if (laps.laps.isEmpty()) {
                "No laps: ${laps.note.ifBlank { "the start/finish line was never crossed" }}."
            } else {
                "No clean laps, so nothing here is compared against anything."
            }
        }

        val debrief = DebriefBuilder.build(laps, table, sectors)
        if (debrief.note.isNotBlank()) limitations += "${debrief.note}."

        return Result(
            laps = laps,
            frame = frame,
            segmentation = segmentation,
            trace = trace,
            table = table,
            sectors = sectors,
            debrief = debrief,
            limitations = limitations,
        )
    }

    private fun emptyTable() = MetricTable(
        rows = emptyList(),
        corners = emptyList(),
        leftRightAsymmetry = Metric.suppressed(SuppressionReason.CORNER_NOT_SEGMENTED),
        note = "no centreline",
    )
}
