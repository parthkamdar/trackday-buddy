package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionDigest
import com.trackdaybuddy.core.session.SessionTrust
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
        /**
         * What the ride contained, needing no laps at all.
         *
         * Always present, including when [laps] is empty. A session with no start/finish
         * to time it against still happened, and the rider is entitled to know what was
         * in it (ADR 0010).
         */
        public val digest: SessionDigest,
        /** The same figures per lap, keyed by [com.trackdaybuddy.core.lap.Lap.index]. */
        public val lapDigests: Map<Int, SessionDigest>,
        /**
         * Whether the receiver's own numbers say this session can be timed at all.
         *
         * Decided before any of the stages below run, and when it says no, [laps] is
         * empty because lap detection was never asked — not because it failed. The
         * sentence it leads with is the first entry in [limitations].
         */
        public val trust: SessionTrust,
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
     * **Never returns null.** It used to, whenever the track carried no start/finish
     * line, and that was the single decision that made a road ride look like a failed
     * capture: no line meant no laps meant no pipeline meant an empty screen, for a
     * session holding 700,000 good records. No line still means no laps — a line is
     * never invented, which is a rule the whole project turns on (P6) — but a ride
     * that happened is still described. What could not run is a null field and a
     * sentence in [Result.limitations], and [Result.digest] is always there.
     *
     * @param track the matched track, or null when none is near. Both are ordinary
     *   cases: the primary track-creation path is a rider arriving somewhere we have
     *   never heard of (P6).
     * @param exposure how much of what was computed may be returned. Strict by default
     *   so that a caller which does not think about it gets the rule; the phone and
     *   `tdb` pass [MetricExposure.IN_USE], which is where it is actually decided.
     *   Applied at every gate in the pipeline — corner table, findings, session card
     *   and digests — so that one session cannot be half-shown.
     */
    public fun run(
        session: Session,
        track: TrackDefinition?,
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): Result {
        val startFinish = track?.startFinish
        val limitations = mutableListOf<String>()

        // Before anything else, and ahead of lap detection rather than after it. A
        // session whose positions cannot carry a gate crossing is not timed at all:
        // 17 F6 is that the app had every number it needed to know that and printed
        // three lap times anyway. "Shown unclean" was not enough — every lap on that
        // screen was already flagged "0 clean of 3" and the times were read regardless.
        val trust = SessionTrust.of(session)
        if (!trust.canTimeLaps) {
            limitations += trust.headline
            limitations += trust.reasons
        }

        // Built before the laps, not after, because the detector needs it: the floor on
        // what can count as a lap comes from the circuit's own length (ADR 0015), and a
        // detector that does not get the frame falls back to the median gap between the
        // crossings it found — which is the self-reinforcing rule that ADR replaced.
        val frame = track?.let { TrackFrame.of(it, session.frame) }

        val laps = if (startFinish != null && trust.canTimeLaps) {
            LapDetector.detect(session, startFinish, frame)
        } else if (startFinish != null) {
            LapSet(emptyList(), emptyList(), 0.0, "the position data is too poor to time this session")
        } else {
            limitations += if (track == null) {
                "There is no track here, so nothing times this ride into laps. " +
                    "Place a start/finish on the map to get lap times."
            } else {
                "${track.name} has no start/finish line, so it cannot time laps. " +
                    "Place one on the map."
            }
            LapSet(emptyList(), emptyList(), 0.0, "no start/finish line")
        }

        if (track != null && frame == null) {
            limitations += "This track has no centreline, so there is nothing to say " +
                "about corners. Lap and sector times still work."
        }

        val segmentation = frame?.let { AutoSectors.segment(it) }
        val trace = frame?.let { TrackTraceBuilder.build(session, laps, it) }
        val table = if (trace != null && segmentation != null) {
            CornerMetrics.build(trace, segmentation, exposure)
        } else {
            emptyTable()
        }
        val sectors = if (trace != null && segmentation != null) {
            SectorTiming.analyse(trace, AutoSectors.sectors(segmentation))
        } else {
            null
        }

        // Only when timing was attempted. When it was not, the reason is the trust
        // verdict already at the head of the list, and "you never crossed the line" or
        // "no clean laps" would both be inventions on top of it.
        if (startFinish != null && trust.canTimeLaps && laps.cleanLaps.isEmpty()) {
            limitations += if (laps.laps.isEmpty()) {
                "No laps: ${laps.note.ifBlank { "the start/finish line was never crossed" }}."
            } else {
                "No clean laps, so nothing here is compared against anything."
            }
        }

        // A gate crossing we did not see is reported, never absorbed. Without this the
        // only trace of it is a lap whose time is the sum of two laps and a LONG
        // validity that reads like a rider going off — and the note that says so is
        // only surfaced above when *no* laps were found at all, which is the case where
        // it matters least. P4 requires that a number we cannot stand behind says so.
        val missed = laps.missedGates.sumOf { it.gatesMissed }
        if (missed > 0) {
            limitations += "$missed start/finish crossing(s) were missed, so " +
                "${laps.missedGates.size} of the laps below cover more than one lap " +
                "each and their times are the sum of several."
        }

        val debrief = DebriefBuilder.build(laps, table, sectors, exposure)
        if (debrief.note.isNotBlank()) limitations += "${debrief.note}."

        val fixes = session.usableFixes
        val digest = SessionDigest.of(fixes, session, exposure)
        val lapDigests = laps.laps.associate { lap ->
            lap.index to SessionDigest.forSpan(fixes, lap.startTNanos, lap.endTNanos, exposure)
        }

        return Result(
            laps = laps,
            digest = digest,
            lapDigests = lapDigests,
            trust = trust,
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
