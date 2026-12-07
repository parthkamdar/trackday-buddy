package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricId
import com.trackdaybuddy.core.metric.valueOrNull

/**
 * What a finding is about. The order is the tie-break when two findings cannot be
 * priced in seconds, so it is a product decision rather than an arbitrary list.
 */
public enum class FindingKind {
    /** The rider is slower through one corner than they have already been through it. */
    TIME_LOST_AT_A_CORNER,

    /** Group B's headline: shy on one side, and almost nobody knows they are. */
    LEFT_RIGHT_ASYMMETRY,

    /** No reference point yet — the most actionable thing you can tell a beginner. */
    BRAKE_POINT_SCATTER,

    /** Repeatability. For a developing rider it *is* the skill. */
    LAP_TIME_SCATTER,
}

/**
 * One thing worth telling a rider, and everything needed to decide whether to.
 *
 * Layer 1 of the debrief is three of these, one sentence each
 * (handbook/10-product-spec.html, recovered in git history at `83171b3`). The rest of the
 * fields are Layer 2 and the audit trail: what it is worth, what it rests on, and
 * whether what it rests on may be shown at all.
 */
public data class Finding(
    val kind: FindingKind,
    /** Corners this is about, numbered the way a rider counts them. Empty means the session. */
    val corners: List<Int>,
    /**
     * What this is worth, in seconds a lap. The ranking key.
     *
     * The raw measurement, not gated by [com.trackdaybuddy.core.metric.MetricValidation]:
     * ranking is internal, and gating it would collapse every priced finding to zero
     * while nothing is validated — then the order would lurch the day one fixture
     * landed, for reasons nothing to do with the ride. [isShowable] is the single
     * gate and it sits on [backing].
     *
     * Suppressed when it cannot honestly be priced. Scatter in metres does not convert
     * to seconds without assuming how the rider would have ridden instead, and
     * inventing that conversion would put a made-up number at the top of a ranking
     * whose whole job is to be ordered by truth.
     */
    val timeCostSeconds: Metric,
    /** Layer 1: the one sentence. Names a corner and a specific change. */
    val headline: String,
    /** Layer 2: the numbers behind it. */
    val detail: String,
    val backedBy: MetricId,
    /** The metric this rests on. Suppressed means the finding is withheld, not shown. */
    val backing: Metric,
) {
    /** A finding may only be shown when the metric under it may be shown. */
    public val isShowable: Boolean get() = backing is Metric.Known

    /**
     * True when what this rests on was never checked against a reference.
     *
     * Derived from [backedBy] and not from how the debrief was built, so a surface that
     * shows a finding cannot forget to say so by forgetting a flag. While
     * [com.trackdaybuddy.core.metric.MetricValidation.VALIDATED] is empty this is true
     * of every finding that can be shown, and the only reason one is shown is
     * [com.trackdaybuddy.core.metric.MetricExposure.SHOW_UNVALIDATED].
     */
    public val isUnvalidated: Boolean
        get() = com.trackdaybuddy.core.metric.MetricValidation.isUnvalidated(backedBy)

    /** Seconds a lap when we can price it, zero when we cannot. The ranking key. */
    public val rankingSeconds: Double get() = timeCostSeconds.valueOrNull() ?: 0.0
}

/** One lap, as the session card lists it. */
public data class LapLine(
    val index: Int,
    val seconds: Double,
    val isClean: Boolean,
    /** Why it is not clean, in words a rider can read. Empty when it is. */
    val reason: String,
    /**
     * Something true about this lap that does not disqualify it. Empty when there is
     * nothing to add.
     *
     * Separate from [reason] because three callers legitimately drop [reason] when
     * [isClean] is true, and that invariant is worth keeping: "why this lap is excluded"
     * and "what to know about a lap we are keeping" are different sentences. A mid-lap
     * GNSS dropout is the case that forced the distinction — it leaves the lap time
     * exact but means part of the lap went unrecorded, so the sector times within it are
     * incomplete while the lap time beside them is not.
     */
    val note: String = "",
)

/**
 * Layer 2 — the session card.
 *
 * Best lap, theoretical best, the gap between them, how many laps were clean, how
 * repeatable they were, and every lap with its reason. Shown whether or not there are
 * any findings, because a rider who gets no findings still wants to know what they did.
 */
public data class SessionCard(
    val totalLaps: Int,
    val cleanLaps: Int,
    val bestLapSeconds: Double?,
    /** The lap available from the rider's own best sectors. Not a lap anyone rode. */
    val theoreticalBestSeconds: Double?,
    val gapSeconds: Double?,
    val lapTimeSigma: Metric,
    val laps: List<LapLine>,
    val topSpeedMps: Double?,
)

/**
 * The whole debrief: three things, the card, and an honest account of what was left out.
 */
public data class Debrief(
    /** Layer 1. At most three, ranked by time cost. */
    val findings: List<Finding>,
    /**
     * Findings we found and may not show, with the reason on each one's [Finding.backing].
     *
     * Not a debugging aid. While nothing is validated
     * (handbook/decisions/0008-build-and-validation-are-separate-tracks.html) this list is
     * the entire output, and a debrief that silently showed nothing would be
     * indistinguishable from a session with nothing wrong in it.
     */
    val withheld: List<Finding>,
    val card: SessionCard,
    val note: String,
) {
    public val hasFindings: Boolean get() = findings.isNotEmpty()
}
