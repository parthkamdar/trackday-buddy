package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.CornerSummary
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionDigest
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
 * (handbook/10-product-spec.html, progressive disclosure).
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
        /**
         * Did it record? Always shown, always first.
         *
         * A rider's first question after a ride is whether the thing in their pocket
         * actually worked, and no other number on this page answers it. A screen that
         * opens on "0 of 0 laps" for a 13 MB session full of good fixes has told them
         * their capture failed, which is a lie — and it is the lie this app can most
         * easily tell, because the two look identical.
         */
        public val capture: Capture,
        /**
         * Whether anything timed on this page may be believed.
         *
         * Above the capture block when it has anything to say, and silent when it
         * does not. The capture block answers "did it record", which is a rider's
         * first question — but a session whose positions cannot carry a lap time has
         * to be introduced by that fact and not by "Recorded 15m 30s, 706 GPS fixes"
         * in green (handbook/17-first-trackday-rca.html F6).
         */
        public val trust: Trust,
        /**
         * Why there are no laps, when the reason is the track rather than the ride.
         *
         * Empty when laps were found, or when the track is right and the laps simply
         * are not there. "We have no track for where you rode" and "your ride has no
         * laps in it" need different answers from the rider, so they get different
         * sentences.
         */
        public val noTrackHere: String,
        /** Layer 1. At most three, already ranked. */
        public val things: List<Thing>,
        /**
         * Why there are no things, when there are none.
         *
         * A blank page is indistinguishable from a session with nothing wrong in it,
         * which is the most misleading thing this screen could show.
         */
        public val nothingToShow: String,
        /**
         * What the ride contained, whether or not it was laps.
         *
         * Distance, top speed, time moving, hardest braking. None of it needs a
         * track, a start/finish line or a second lap to compare against, and all of
         * it was unavailable on the phone until ADR 0010 — not because anyone decided
         * a rider should not see it, but because a lap had become the unit of
         * everything. It is above the lap card deliberately: on a road ride it is the
         * whole screen, and on a track day it is the context the lap times sit in.
         */
        public val ride: List<Line>,
        /**
         * What must be read alongside [ride] for it not to mislead.
         *
         * Kept apart from [limitations], which is about what the *pipeline* could not
         * do. These are about what the *receiver* saw, and they belong beside the
         * figures they qualify rather than in a footer four screens down.
         */
        public val rideNotes: List<String>,
        /** Layer 2, label and value, in reading order. */
        public val card: List<Line>,
        public val laps: List<LapLine>,
        /**
         * The four numbers at the head of the lap tab.
         *
         * Empty when there are no laps, because a tile saying "0 laps" in 30-point type
         * is the least useful thing this screen could put at the top of itself.
         */
        public val tiles: List<Tile>,
        /** The lap tab's table. Empty when nothing timed the ride into laps. */
        public val lapTable: List<LapRow>,
        /** Layer 3. */
        public val corners: List<CornerLine>,
        /** Footnotes: what this session could not be told, and why. */
        public val limitations: List<String>,
        /**
         * True when [corners] holds figures nobody has checked against a reference.
         *
         * They are on screen because [com.trackdaybuddy.core.metric.MetricExposure] was
         * opened, not because anything was validated, and the heading says so.
         */
        public val cornersUnvalidated: Boolean = false,
    ) : DebriefScreen

    /**
     * Proof the session recorded, in the rider's terms.
     *
     * [isGood] is deliberately generous: a session with fixes and a duration recorded,
     * whatever else is true of it. Dropouts and poor accuracy are reported in [detail]
     * rather than downgrading the verdict, because "it recorded, here is what was
     * imperfect" and "it did not record" are different news.
     */
    public data class Capture(
        public val headline: String,
        public val detail: String,
        public val isGood: Boolean,
    )

    /**
     * How far the receiver's own numbers let this page be read.
     *
     * [headline] is empty on an ordinary session, which is what keeps this out of the
     * way of every debrief that does not need it. [reasons] are the measured sentences
     * behind it, and [mapWarning] is the one line the map has to carry — the trace is
     * the most convincing thing in the app and the easiest to believe.
     */
    public data class Trust(
        public val headline: String,
        public val reasons: List<String>,
        public val canTimeLaps: Boolean,
        public val mapWarning: String,
    )

    /** One of the three things. [detail] is Layer 2's backing for it. */
    public data class Thing(
        public val headline: String,
        public val detail: String,
        /**
         * True when what this rests on was never checked against a reference at a track
         * ([com.trackdaybuddy.core.debrief.Finding.isUnvalidated]). Carried per thing so
         * the screen can say so beside the sentence, and not once in a footer.
         */
        public val isUnvalidated: Boolean = false,
    )

    public data class Line(
        public val label: String,
        public val value: String,
        /** Why [value] is [UNKNOWN], when the figure was withheld; "" otherwise. */
        public val why: String = "",
    ) {
        public val isWithheld: Boolean get() = why.isNotEmpty()
    }

    /**
     * One lap, with its own absolute figures beside its time.
     *
     * [topSpeed] and [distance] are the lap's own, not the session's. A comparison
     * between laps tells a rider whether they improved; an absolute tells them what
     * they actually did, and is there from the first lap rather than the third.
     */
    public data class LapLine(
        public val number: Int,
        public val time: String,
        public val isClean: Boolean,
        /** Why it is not clean, or why it is worth noticing. Empty for an ordinary lap. */
        public val note: String,
        public val topSpeed: String = UNKNOWN,
        public val distance: String = UNKNOWN,
    )

    /**
     * One big number at the top of the lap table.
     *
     * A rider coming off a session reads four things before they read anything else,
     * and they read them standing up, in gloves, in sunlight. Tiles exist so those four
     * are the largest thing on the page rather than four rows of a table that happen to
     * be near the top.
     */
    public data class Tile(
        public val value: String,
        public val label: String,
        /** Why [value] is [UNKNOWN], when the figure was withheld; "" otherwise. */
        public val why: String = "",
    ) {
        public val isWithheld: Boolean get() = why.isNotEmpty()
    }

    /**
     * One lap, as the lap table lists it.
     *
     * Distinct from [LapLine], which is the terse form used under the raw figures.
     * This one carries what a table needs: a gap to the best lap, which is what a rider
     * actually scans a lap list for, and the [lapIndex] needed to open the lap's own
     * page.
     */
    public data class LapRow(
        /** Position in the session, from 1. What the rider calls "lap 3". */
        public val number: Int,
        /** Key into [DebriefPipeline.Result.lapDigests]. Not the same as [number]. */
        public val lapIndex: Int,
        public val time: String,
        /** Gap to the best clean lap: "+1.24", or empty on the best lap itself. */
        public val deltaToBest: String,
        public val topSpeed: String,
        public val distance: String,
        public val isClean: Boolean,
        public val isBest: Boolean,
        /** Why it is not clean. Empty for an ordinary lap. */
        public val note: String,
        /** Seconds slower than the best clean lap; 0 for the best, null when there is no best. */
        public val deltaSeconds: Double? = null,
        /**
         * Something true about a lap we are keeping, which is not a reason to doubt it:
         * [note] is why a lap is excluded, this is what to know about one that is not.
         */
        public val keptNote: String = "",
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
        /** Why the corner's figures are withheld, when they are; "" otherwise. */
        public val why: String = "",
    )

    public companion object {

        /** Shown in a metric's place while nothing has been validated. */
        public const val UNKNOWN: String = "—"

        /**
         * @param match the nearest track, or null when there is none. Null is an
         *   ordinary case, not an error: a rider on a road, or at a venue nobody has
         *   mapped, still rode and is still shown what they rode.
         */
        public fun of(
            sessionName: String,
            match: TrackMatch.Match?,
            result: DebriefPipeline.Result,
            session: Session,
        ): Ready {
            val debrief = result.debrief
            return Ready(
                sessionName = sessionName,
                trackName = match?.track?.name ?: "This ride",
                trackWarning = match?.warning.orEmpty(),
                capture = capture(session),
                trust = Trust(
                    headline = result.trust.headline,
                    reasons = result.trust.reasons,
                    canTimeLaps = result.trust.canTimeLaps,
                    mapWarning = result.trust.mapWarning,
                ),
                // Only when timing was attempted. "You never crossed the start/finish
                // line" is a false explanation for a session that was never timed, and
                // it is the sentence this screen would otherwise have shown for it.
                noTrackHere = if (result.trust.canTimeLaps) {
                    noTrackHere(match, debrief.card.totalLaps)
                } else {
                    ""
                },
                things = debrief.findings.map { Thing(it.headline, it.detail, it.isUnvalidated) },
                nothingToShow = if (debrief.findings.isEmpty()) nothingToShow(debrief) else "",
                ride = ride(result.digest),
                rideNotes = result.digest.notes,
                card = card(debrief),
                // The card decides which laps are clean and why; this reads that
                // decision rather than making it again from the LapSet. Two places
                // judging the same lap is two places that can disagree about it.
                laps = debrief.card.laps.mapIndexed { position, lap ->
                    val own = result.lapDigests[lap.index]
                    LapLine(
                        number = position + 1,
                        time = seconds(lap.seconds),
                        isClean = lap.isClean,
                        note = lap.reason,
                        topSpeed = own?.let { kmh(it.topSpeedMps) } ?: UNKNOWN,
                        distance = own?.let { metres(it.distanceM) } ?: UNKNOWN,
                    )
                },
                tiles = tiles(debrief, result.digest),
                lapTable = lapTable(debrief, result),
                corners = corners(result.table),
                limitations = result.limitations,
                cornersUnvalidated = result.table.rows.any {
                    it.minSpeed is Metric.Known || it.exitSpeed is Metric.Known ||
                        it.brakePoint is Metric.Known
                },
            )
        }

        /**
         * The four figures a rider reads first.
         *
         * Best lap, then laps completed, then the two that need no laps at all. Best
         * lap leads because it is the one number a trackday rider carries home; the
         * absolutes follow because they are true from the first lap, and on a session
         * cut short by a red flag they are all there is.
         */
        private fun tiles(debrief: Debrief, digest: SessionDigest): List<Tile> {
            if (debrief.card.totalLaps == 0) return emptyList()
            return buildList {
                add(
                    Tile(
                        debrief.card.bestLapSeconds?.let { RiderUnits.lapClock(it) } ?: UNKNOWN,
                        "best lap",
                    ),
                )
                add(Tile("${debrief.card.cleanLaps}/${debrief.card.totalLaps}", "clean laps"))
                addAll(absoluteTiles(digest))
            }
        }

        /** The two tiles that need no laps. A withheld one carries its reason, never a bare dash. */
        internal fun absoluteTiles(digest: SessionDigest): List<Tile> = listOf(
            Tile(RiderUnits.kmhShort(digest.topSpeedMps), "top km/h", RiderUnits.why(digest.topSpeedMps)),
            Tile(RiderUnits.metresShort(digest.distanceM), "ridden", RiderUnits.why(digest.distanceM)),
        )

        /**
         * Every lap, with the gap that makes a list of times readable.
         *
         * The gap is to the best **clean** lap, and an unclean lap still gets one. A
         * lap that was 4 seconds quick because the rider cut a corner is information,
         * and hiding its gap would make the table look tidier than the session was.
         */
        private fun lapTable(debrief: Debrief, result: DebriefPipeline.Result): List<LapRow> {
            val best = debrief.card.bestLapSeconds
            return debrief.card.laps.mapIndexed { position, lap ->
                val own = result.lapDigests[lap.index]
                LapRow(
                    number = position + 1,
                    lapIndex = lap.index,
                    time = RiderUnits.lapClock(lap.seconds),
                    deltaToBest = when {
                        best == null -> ""
                        kotlin.math.abs(lap.seconds - best) < 1e-9 -> ""
                        else -> RiderUnits.delta(lap.seconds - best)
                    },
                    topSpeed = own?.let { RiderUnits.kmhShort(it.topSpeedMps) } ?: UNKNOWN,
                    distance = own?.let { RiderUnits.metresShort(it.distanceM) } ?: UNKNOWN,
                    isClean = lap.isClean,
                    isBest = best != null && kotlin.math.abs(lap.seconds - best) < 1e-9,
                    note = lap.reason,
                    deltaSeconds = best?.let { lap.seconds - it },
                    keptNote = lap.note,
                )
            }
        }

        /**
         * What the ride contained.
         *
         * Every line here is an observation, not a coaching claim — the receiver's own
         * channels restated, with the receiver's own accuracy as the uncertainty. That
         * is why these show while the corner table stays suppressed
         * ([com.trackdaybuddy.core.metric.MetricValidation.OBSERVATIONS], ADR 0010).
         */
        internal fun ride(digest: SessionDigest): List<Line> = buildList {
            add(Line("distance", metres(digest.distanceM), RiderUnits.why(digest.distanceM)))
            add(Line("top speed", kmh(digest.topSpeedMps), RiderUnits.why(digest.topSpeedMps)))
            add(Line("moving", duration(digest.movingSeconds), RiderUnits.why(digest.movingSeconds)))
            add(Line("average", kmh(digest.meanMovingSpeedMps), RiderUnits.why(digest.meanMovingSpeedMps)))
            add(Line("hardest brake", gForce(digest.hardestBrakingMps2), RiderUnits.why(digest.hardestBrakingMps2)))
            add(Line("hardest drive", gForce(digest.hardestAccelerationMps2), RiderUnits.why(digest.hardestAccelerationMps2)))
            // Named for what it is. It is not lean angle and must never read as lean
            // angle: a phone in a breast pocket cannot know the bike's attitude
            // (handbook/13-metrics-feasibility.html).
            // Labelled when it is a figure at all, because it is the one line here that
            // is not an observation: it passes only while MetricExposure is open.
            add(
                Line(
                    if (digest.peakLateralMps2 is Metric.Known) "hardest turn (unvalidated)" else "hardest turn",
                    gForce(digest.peakLateralMps2),
                    RiderUnits.why(digest.peakLateralMps2),
                ),
            )
            digest.medianHorizontalAccuracyM?.let {
                add(Line("GPS accuracy", "%.1f m typical".format(Locale.ROOT, it)))
            }
        }

        /** Did it record, in the terms a rider cares about. */
        private fun capture(session: Session): Capture {
            val fixes = session.usableFixes.size
            val minutes = (session.durationSeconds / 60).toInt()
            val seconds = (session.durationSeconds % 60).toInt()
            if (fixes == 0) {
                return Capture(
                    headline = "No GPS fixes recorded",
                    detail = "The sensors may have recorded, but without position there " +
                        "is nothing to time. Was the phone under open sky?",
                    isGood = false,
                )
            }
            val dropouts = session.ingest.gaps.size
            return Capture(
                headline = "Recorded %dm %02ds, %d GPS fixes".format(minutes, seconds, fixes),
                detail = buildString {
                    val rejected = session.ingest.totalFixes - session.ingest.usableFixes
                    if (rejected > 0) append("$rejected poor fixes dropped. ")
                    if (dropouts > 0) {
                        append("$dropouts GPS dropout${if (dropouts == 1) "" else "s"}.")
                    } else {
                        append("No dropouts.")
                    }
                }.trim(),
                isGood = true,
            )
        }

        /**
         * Why there are no laps, when it is the track's fault and not the ride's.
         *
         * The rider is 16 km from the only circuit we hold. That is not a lap-detection
         * failure, it is a missing track — and we can say exactly what to do about it,
         * because placing a start/finish by hand is a thing this app does.
         */
        private fun noTrackHere(match: TrackMatch.Match?, laps: Int): String {
            if (laps > 0) return ""
            if (match == null) {
                return "We hold no track anywhere near here, so there is nothing to " +
                    "time your laps against. Open the map and place a start/finish on " +
                    "your own loop. Everything above was measured without one."
            }
            return if (!match.isPlausible) {
                // Parenthesised deliberately: `.format` binds tighter than `+`, so on
                // a concatenation it formats only the last literal and the earlier
                // placeholders reach the rider as "%.0f". Third time this has bitten.
                (
                    "Your ride recorded fine — there is just no track here to time it " +
                        "against. The nearest one we hold is ${match.track.name}, " +
                        "%.0f km away. Open the map and place a start/finish on your " +
                        "own loop to get lap times."
                    ).format(Locale.ROOT, match.distanceKm)
            } else {
                "No laps: you never crossed ${match.track.name}'s start/finish line. " +
                    "Open the map to check the line is where you think it is."
            }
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
            debrief.card.totalLaps == 0 ->
                // The reason lives in noTrackHere, which is more specific than
                // anything that can be said from the debrief alone.
                ""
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
                add(
                    Line(
                        if (c.lapTimeSigma is Metric.Known) "consistency (unvalidated)" else "consistency",
                        metric(c.lapTimeSigma, "s"),
                        RiderUnits.why(c.lapTimeSigma),
                    ),
                )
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
                    why = listOf(
                        rows.firstOrNull()?.minSpeed, rows.firstOrNull()?.exitSpeed,
                        rows.firstOrNull()?.brakePoint, corner.minSpeedConsistency,
                    ).map { RiderUnits.why(it) }.firstOrNull { it.isNotEmpty() }.orEmpty(),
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

        private fun metric(metric: Metric?, unit: String): String =
            RiderUnits.metric(metric, unit)

        private fun seconds(value: Double): String = RiderUnits.seconds(value)

        // ── rider units, applied here and nowhere earlier ─────────────────────────
        // SI runs the whole way through :core; the conversion happens at this edge
        // only (handbook/11-engineering.html §6), and it happens in one place, because two
        // screens now show the same lap. See [RiderUnits].

        private fun kmh(metric: Metric): String = RiderUnits.kmh(metric)

        private fun metres(metric: Metric): String = RiderUnits.metres(metric)

        private fun duration(metric: Metric): String = RiderUnits.duration(metric)

        private fun gForce(metric: Metric): String = RiderUnits.gForce(metric)

    }
}
