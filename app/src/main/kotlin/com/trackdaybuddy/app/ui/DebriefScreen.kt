package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.CornerSummary
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.track.TrackMatch
import java.util.Locale

/**
 * The debrief, decided without reference to any view.
 *
 * This is the first screen in the app a rider is meant to read rather than operate, and
 * every decision on it is a product decision: which three things, in what order, what
 * to say when there are none, and how to show a metric nobody has validated yet. None
 * of that belongs in an `Activity`, where it cannot be tested without a phone.
 *
 * Layer 1 is three sentences. Layer 2 is the session card. Layer 3 is the corner table,
 * and a rider must be able to stop after Layer 1 and have got the value
 * (docs/10-product-spec.md, progressive disclosure).
 *
 * Deliberately free of any Android type. The views read this; they do not define it.
 */
public sealed interface DebriefScreen {

    /** The pipeline is running. On a 20-minute session this takes a few seconds. */
    public data class Loading(public val sessionName: String) : DebriefScreen

    /**
     * There is no debrief, and the screen says why in a sentence a rider can act on.
     *
     * Separate from an empty [Ready] rather than a flag on it: a session that could not
     * be read and a session with nothing to report must never be able to render alike.
     */
    public data class Failed(
        public val sessionName: String,
        public val reason: String,
        /** What to do about it, when there is something. */
        public val suggestion: String = "",
    ) : DebriefScreen

    public data class Ready(
        public val sessionName: String,
        public val trackName: String,
        /** Empty unless the nearest track is implausibly far from the first fix. */
        public val trackWarning: String,
        /** Layer 1. At most three, already ranked. */
        public val things: List<Thing>,
        /**
         * Why there are no things, when there are none.
         *
         * A blank page is indistinguishable from a session with nothing wrong in it,
         * which is the most misleading thing this screen could show.
         */
        public val nothingToShow: String,
        /** Layer 2, label and value, in reading order. */
        public val card: List<Line>,
        public val laps: List<LapLine>,
        /** Layer 3. */
        public val corners: List<CornerLine>,
        /** Footnotes: what this session could not be told, and why. */
        public val limitations: List<String>,
    ) : DebriefScreen

    /** One of the three things. [detail] is Layer 2's backing for it. */
    public data class Thing(
        public val headline: String,
        public val detail: String,
    )

    public data class Line(public val label: String, public val value: String)

    public data class LapLine(
        public val number: Int,
        public val time: String,
        public val isClean: Boolean,
        /** Why it is not clean, or why it is worth noticing. Empty for an ordinary lap. */
        public val note: String,
    )

    /**
     * One corner, as Layer 3 shows it.
     *
     * [geometry] is what the track says and is always known. The four metrics are what
     * the rider did, and every one of them is currently suppressed — so they are held
     * as rendered strings with a single shared footnote rather than repeating the same
     * sentence thirty-six times down the page.
     */
    public data class CornerLine(
        public val number: Int,
        public val geometry: String,
        public val minSpeed: String,
        public val exitSpeed: String,
        public val brakePoint: String,
        public val consistency: String,
    )

    public companion object {

        /** Shown in a metric's place while nothing has been validated. */
        public const val UNKNOWN: String = "—"

        public fun of(
            sessionName: String,
            match: TrackMatch.Match,
            result: DebriefPipeline.Result,
        ): Ready {
            val debrief = result.debrief
            return Ready(
                sessionName = sessionName,
                trackName = match.track.name,
                trackWarning = match.warning,
                things = debrief.findings.map { Thing(it.headline, it.detail) },
                nothingToShow = if (debrief.findings.isEmpty()) nothingToShow(debrief) else "",
                card = card(debrief),
                laps = debrief.card.laps.mapIndexed { position, lap ->
                    LapLine(
                        number = position + 1,
                        time = seconds(lap.seconds),
                        isClean = lap.isClean,
                        note = lap.reason,
                    )
                },
                corners = corners(result.table),
                limitations = result.limitations,
            )
        }

        /**
         * The sentence shown where the three things would be.
         *
         * Three different situations, and they must not be confused: nothing was
         * measured, everything measured was withheld, or everything measured was fine.
         */
        private fun nothingToShow(debrief: Debrief): String = when {
            debrief.withheld.isNotEmpty() -> debrief.note.ifBlank {
                "Findings were made and none may be shown yet."
            }
            debrief.card.cleanLaps < 2 ->
                "Two clean laps are needed before anything can be compared."
            else ->
                "Nothing stands out. Your laps were close to each other all session."
        }

        private fun card(debrief: Debrief): List<Line> {
            val c = debrief.card
            return buildList {
                add(Line("laps", "${c.cleanLaps} of ${c.totalLaps} clean"))
                c.bestLapSeconds?.let { add(Line("best", seconds(it))) }
                c.theoreticalBestSeconds?.let { add(Line("theoretical", seconds(it))) }
                c.gapSeconds?.let { add(Line("on the table", seconds(it))) }
                add(Line("consistency", metric(c.lapTimeSigma, "s")))
            }
        }

        private fun corners(table: MetricTable): List<CornerLine> =
            table.corners.mapIndexed { ordinal, corner ->
                val rows = table.rows.filter { it.cornerIndex == corner.cornerIndex }
                CornerLine(
                    number = ordinal + 1,
                    geometry = geometry(corner),
                    minSpeed = metric(rows.firstOrNull()?.minSpeed, "m/s"),
                    exitSpeed = metric(rows.firstOrNull()?.exitSpeed, "m/s"),
                    brakePoint = metric(rows.firstOrNull()?.brakePoint, "m"),
                    consistency = metric(corner.minSpeedConsistency, "m/s"),
                )
            }

        private fun geometry(corner: CornerSummary): String {
            val hand = if (corner.isLeft) "left" else "right"
            val radius = if (corner.radiusM.isFinite() && corner.radiusM > 0) {
                "%.0f m".format(Locale.ROOT, corner.radiusM)
            } else {
                UNKNOWN
            }
            val passes = if (corner.passes == 0) "no passes" else "${corner.passes} laps"
            return "$hand · $radius · $passes"
        }

        /**
         * A metric as a rider sees it.
         *
         * A suppressed metric is a dash, not its sentence: the sentence is identical
         * for every cell on the page and saying it thirty-six times buries the two
         * things that are known. The footnote carries the reason once.
         */
        private fun metric(metric: Metric?, unit: String): String = when (metric) {
            is Metric.Known -> "%.1f %s ±%.1f".format(
                Locale.ROOT, metric.value, unit, metric.uncertainty,
            )
            else -> UNKNOWN
        }

        /** Lap times to hundredths, which is what the lap-time accuracy target supports. */
        private fun seconds(value: Double): String = "%.2f s".format(Locale.ROOT, value)
    }
}
