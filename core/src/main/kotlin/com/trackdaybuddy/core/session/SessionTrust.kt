package com.trackdaybuddy.core.session

import java.util.Locale

/**
 * Whether this session's position data is good enough to time, decided before anything
 * is timed.
 *
 * Aruani, 2026-11-01: session 3 was recorded at 24 m median position accuracy with 24 %
 * of its fixes missing, and the app opened on a lap time of 5:06 for a circuit a rider
 * laps in a minute. Every number it needed to know better was already in the log —
 * accuracy, satellite count, fix loss — and none of them held it back
 * ([handbook/17-first-trackday-rca.html][17] F6). This is the thing that holds it back.
 *
 * **It judges the receiver, not the ride.** Nothing here looks at laps, distance or
 * speed: those are the outputs that go wrong, and a verdict derived from them would be
 * the same circular reasoning that made the lap debounce reject genuine laps (17 F3).
 * The inputs are the five channels the receiver reports about itself.
 *
 * **It is not a claim that a trusted session is accurate.** No session this project
 * holds has been checked against a reference at a circuit, so [Verdict.NOMINAL] means
 * "nothing the receiver said about itself is outside what we have measured" and no more
 * than that. Session 1 at Aruani passes the accuracy threshold and its distance was
 * still 26 % low (17 §4). The verdict can withhold trust; it cannot grant it.
 *
 * ### Where the thresholds come from
 *
 * Every number below is measured. Each constant's KDoc names its source, and
 * `SessionTrustFixtureTest` checks them against the three Aruani sessions and the two
 * road sessions, which are committed fixtures.
 *
 * [17]: ../../../../../../../../handbook/17-first-trackday-rca.html
 */
public data class SessionTrust(
    public val verdict: Verdict,
    /**
     * The sentence the debrief leads with, or empty when there is nothing to lead with.
     *
     * Rider-facing and deliberately absolute: a session that cannot be timed must not
     * be introduced by a hedge, because the figures underneath it look exactly like
     * figures from a good session.
     */
    public val headline: String,
    /** Why, one measured sentence each, in the order the checks are argued below. */
    public val reasons: List<String>,
    /** Over every fix, including rejected ones, so it reproduces 17 §1's table. */
    public val medianHorizontalAccuracyM: Double?,
    public val medianSatellitesUsed: Int?,
    /** Fraction of the fixes a 1 Hz receiver should have produced that are not there. */
    public val fixLossFraction: Double,
    public val usableFixRatio: Double,
    public val rejectedFixes: Int,
    /** Gaps longer than [SessionIngest.GAP_THRESHOLD_SECONDS] between usable fixes. */
    public val dropouts: Int,
) {

    /**
     * How much of the session's own output may be believed.
     *
     * Three levels and not two, because "the receiver collapsed" and "the receiver was
     * not at its best" need different answers from a rider: the first means the session
     * cannot be timed at all, the second means the numbers are there and should be read
     * with their caveats.
     */
    public enum class Verdict {
        /**
         * Nothing the receiver reported about itself is outside what has been measured
         * on a session whose figures could be checked. **Not a validation.**
         */
        NOMINAL,

        /** Timeable, and at least one channel is worse than any confirmed session's. */
        DEGRADED,

        /**
         * The position data is too poor to time this session.
         *
         * Laps are suppressed entirely rather than shown unclean (17 F6), and the map
         * carries a health warning.
         */
        UNTIMEABLE,
    }

    /** Laps may only be detected and shown when the positions can carry a gate crossing. */
    public val canTimeLaps: Boolean get() = verdict != Verdict.UNTIMEABLE

    /**
     * What has to be drawn on the map, in one line, or empty when nothing does.
     *
     * The trace is the most convincing thing in the app and the easiest to believe: a
     * line on satellite imagery looks surveyed. At Aruani it was a shrunken tangle
     * inside a circuit 168 m across, drawn from positions uncertain by 24 m
     * (17 F1, §4), and nothing on the screen said so.
     */
    public val mapWarning: String
        get() {
            if (verdict == Verdict.NOMINAL) return ""
            val accuracy = medianHorizontalAccuracyM ?: return "GPS accuracy here is unknown."
            val tail = if (canTimeLaps) {
                "Treat this trace as approximate."
            } else {
                "This trace shows roughly where the bike went, not where it was."
            }
            return "GPS accuracy was about %.0f m for half of this session. %s"
                .format(Locale.ROOT, accuracy, tail)
        }

    public companion object {

        /**
         * Above this median horizontal accuracy a gate crossing cannot be relied on,
         * so the session is not timed.
         *
         * **Measured, in both directions.** handbook/16 §"A timing gate must be sized for
         * the receiver" simulated eight laps of Aruani at three noise levels: a 40–45 m
         * gate — which is what `tracks/aruani-grid.tdbtrack` carries, at 42 m — found
         * 7 of 7 laps at 5 m, 8 m **and 12 m** of position noise. 12 m is the worst
         * noise at which gate timing has ever been measured to work.
         *
         * In the other direction, 17 F2 measures the same 42 m gate failing at the 24 m
         * noise of sessions 2 and 3: geometric passes within 30 m of the start/finish
         * point were 12 / 19 / 8 against 3 / 4 / 1 laps actually detected.
         *
         * Nothing between 12 m and 24 m has been measured, so the threshold is set at
         * the top of the working window rather than anywhere inside the untested gap.
         * The receiver's own accuracy ladder has a rung at 16 m (16 §1), so the first
         * value that can actually fail this test is 16 m.
         */
        public const val MAX_TIMEABLE_MEDIAN_ACCURACY_M: Double = 12.0

        /**
         * Below this median satellite count the position solution has collapsed.
         *
         * handbook/16 §"What the Note 10 actually is" measured this receiver using
         * **17–36 satellites while riding** on the capability probe. 17 is the bottom
         * of that measured range, and both Aruani sessions whose lap counts were wrong
         * sat at a median of 9 (17 §1), against 23 and 25 on the two road fixtures.
         *
         * Degraded rather than untimeable: the satellite count is the *mechanism* of
         * 17 F1, and the consequence it produces — position accuracy — is what the
         * timing threshold above is measured against. Suppressing on both would be
         * counting one failure twice.
         */
        public const val MIN_RIDING_SATELLITES: Int = 17

        /**
         * Fix loss above this has never been seen on a session whose distance could be
         * confirmed.
         *
         * The 34-minute road ride to the circuit on 2026-11-01 recorded **1998 fixes in
         * 2025 s** — 1.3 % short of a 1 Hz expectation — and its Doppler distance agrees
         * with chord-summing to 3 % over 22 km (16, 17 F1/§3). The two road fixtures lose
         * nothing measurable. Against that: 3 % on session 1, 13 % on session 2 and 24 %
         * on session 3 (17 §1).
         *
         * Degraded, not untimeable: nothing measured says at what fix loss timing stops
         * working, and the three track sessions do not separate it from the accuracy
         * collapse they also carry. See ADR 0015.
         */
        public const val MAX_CONFIRMED_FIX_LOSS: Double = 0.013

        /**
         * Below this fraction of fixes surviving the quality filter, say so.
         *
         * The thigh-bag road fixture — the hardest good session we hold, urban
         * multipath at night — had 12 of 1294 fixes rejected, so 99.1 % usable (16 §1).
         * The pocket fixture is 99.7 %. Sessions 2 and 3 at Aruani are 86 % and 87 %.
         *
         * Degraded, not untimeable, and deliberately so: 17 §3 measured that rejecting
         * poor fixes costs **less than 1 % of distance**, so the filter is not what
         * breaks a session. A low ratio is a symptom worth printing, not a cause.
         */
        public const val MIN_USABLE_FIX_RATIO: Double = 0.99

        /**
         * The rate this receiver produces fixes at, for the fix-loss arithmetic.
         *
         * Measured at **1.00 Hz** on both 2026-10-28 capture sessions, and the Note 10
         * answers at 1 Hz whether or not a faster interval is requested (16, STATUS).
         */
        public const val EXPECTED_FIX_RATE_HZ: Double = 1.0

        public fun of(session: Session): SessionTrust {
            val all = session.fixes
            val usable = session.usableFixes
            val report = session.ingest
            val rejected = report.totalFixes - report.usableFixes

            if (usable.size < 2) {
                return SessionTrust(
                    verdict = Verdict.UNTIMEABLE,
                    headline = "This session has no usable position data, so there is " +
                        "nothing to time.",
                    reasons = listOf(
                        "${usable.size} of ${all.size} fixes were good enough to use. " +
                            "Two is the minimum for any measurement at all.",
                    ),
                    medianHorizontalAccuracyM = median(all.map { it.horizontalAccuracyM }),
                    medianSatellitesUsed = median(all.map { it.satellitesUsed.toDouble() })?.toInt(),
                    fixLossFraction = 0.0,
                    usableFixRatio = if (all.isEmpty()) 0.0 else usable.size.toDouble() / all.size,
                    rejectedFixes = rejected,
                    dropouts = report.gaps.size,
                )
            }

            // Over every fix rather than the usable ones, so this is the same figure
            // 17 §1 tabulates and can be checked against it by eye. The usable-only
            // median is better than the session was, by construction: it is taken
            // after the worst fixes have been removed.
            val medianAccuracy = median(all.map { it.horizontalAccuracyM })
            val medianSatellites = median(all.map { it.satellitesUsed.toDouble() })?.toInt()
            val wallSeconds = (all.last().tNanos - all.first().tNanos) / 1e9
            val expected = wallSeconds * EXPECTED_FIX_RATE_HZ
            val fixLoss = if (expected <= 0.0) 0.0 else (1.0 - all.size / expected).coerceAtLeast(0.0)
            val usableRatio = usable.size.toDouble() / all.size

            val fatal = mutableListOf<String>()
            val warnings = mutableListOf<String>()

            if (medianAccuracy != null && medianAccuracy > MAX_TIMEABLE_MEDIAN_ACCURACY_M) {
                // Parenthesised deliberately: `.format` binds tighter than `+`, so on a
                // concatenation it formats only the last literal and the earlier
                // placeholders reach the rider as "%.0f".
                fatal += (
                    "Position accuracy was %.0f m for half of this session, and a " +
                        "timing line has only ever been shown to work out to %.0f m."
                    ).format(Locale.ROOT, medianAccuracy, MAX_TIMEABLE_MEDIAN_ACCURACY_M)
            }
            if (medianSatellites != null && medianSatellites < MIN_RIDING_SATELLITES) {
                warnings += "The receiver used $medianSatellites satellites for half " +
                    "this session, where this phone normally uses at least " +
                    "$MIN_RIDING_SATELLITES while riding."
            }
            if (fixLoss > MAX_CONFIRMED_FIX_LOSS) {
                warnings += "%.0f%% of the expected position fixes are missing."
                    .format(Locale.ROOT, fixLoss * 100.0)
            }
            if (usableRatio < MIN_USABLE_FIX_RATIO) {
                warnings += "$rejected of ${all.size} fixes were too poor to use."
            }

            val verdict = when {
                fatal.isNotEmpty() -> Verdict.UNTIMEABLE
                warnings.isNotEmpty() -> Verdict.DEGRADED
                else -> Verdict.NOMINAL
            }

            return SessionTrust(
                verdict = verdict,
                headline = when (verdict) {
                    Verdict.UNTIMEABLE ->
                        "The position data from this session is too poor to time it. " +
                            "Lap times are not shown, because any we produced would be wrong."
                    Verdict.DEGRADED ->
                        "The position data from this session is worse than this phone " +
                            "usually manages. Read everything below with that in mind."
                    Verdict.NOMINAL -> ""
                },
                reasons = fatal + warnings,
                medianHorizontalAccuracyM = medianAccuracy,
                medianSatellitesUsed = medianSatellites,
                fixLossFraction = fixLoss,
                usableFixRatio = usableRatio,
                rejectedFixes = rejected,
                dropouts = report.gaps.size,
            )
        }

        private fun median(values: List<Double>): Double? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[middle]
            } else {
                (sorted[middle - 1] + sorted[middle]) / 2.0
            }
        }
    }
}
