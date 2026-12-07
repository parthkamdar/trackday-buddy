package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.debrief.LapLine
import com.trackdaybuddy.core.session.SessionDigest

/**
 * One lap, on its own page, decided without reference to any view.
 *
 * The reason this screen exists at all is ADR 0010 followed through. A lap's absolute
 * figures — how far, how fast, how hard it was braked — are available from the *first*
 * lap, where a comparison between laps needs three. A rider who gets one flying lap
 * before a red flag has a benchmark, and until now the app showed them a time and
 * nothing else.
 *
 * It is deliberately richer than the table it is opened from. The table is scanned
 * standing up between sessions; this is read sitting down, so it can afford to say what
 * each number is and what it is not — the lateral figure in particular, which is the
 * rider's path curving and is **not** lean angle
 * (handbook/13-metrics-feasibility.html).
 *
 * Free of any Android type, like [DebriefScreen]: the activity renders this and decides
 * nothing.
 */
public sealed interface LapDetailScreen {

    public data class Loading(public val label: String) : LapDetailScreen

    public data class Failed(
        public val label: String,
        public val reason: String,
        public val suggestion: String = "",
    ) : LapDetailScreen

    public data class Ready(
        /** "Lap 3 of 7", which is what the rider came here holding. */
        public val headline: String,
        public val trackName: String,
        public val sessionName: String,
        /** The lap time, large. The reason the page was opened. */
        public val time: String,
        /** Gap to the best clean lap, or a sentence saying this is it. */
        public val standing: String,
        /** Amber when the lap is not comparable with the others, empty when it is. */
        public val warning: String,
        /** Something true about this lap that does not disqualify it; "" when nothing. */
        public val keptNote: String,
        public val sections: List<Section>,
        /** What must be read alongside the figures for them not to mislead. */
        public val notes: List<String>,
    ) : LapDetailScreen

    public data class Section(
        public val title: String,
        public val lines: List<DebriefScreen.Line>,
    )

    public companion object {

        /**
         * @param position the lap's place in the session, from 1.
         * @param total how many laps the session held, for "3 of 7".
         * @param digest the lap's own figures, or null when the lap fell outside the
         *   usable fixes entirely — which can happen when a dropout swallowed it.
         * @param bestSeconds the best clean lap in the session, or null when none was.
         * @param previousSeconds the lap before this one, or null on the first.
         */
        public fun of(
            trackName: String,
            sessionName: String,
            position: Int,
            total: Int,
            lap: LapLine,
            digest: SessionDigest?,
            bestSeconds: Double?,
            previousSeconds: Double?,
        ): Ready = Ready(
            headline = "Lap $position of $total",
            trackName = trackName,
            sessionName = sessionName,
            time = RiderUnits.lapClock(lap.seconds),
            standing = standing(lap, bestSeconds, previousSeconds),
            warning = if (lap.isClean) "" else lap.reason,
            keptNote = lap.note,
            sections = sections(digest),
            notes = digest?.notes.orEmpty(),
        )

        /**
         * Where this lap stands, in one line.
         *
         * Against the best clean lap and against the lap before it, because those are
         * two different questions: the first is "how close am I to my own ceiling", the
         * second is "am I still improving or am I cooking the tyres".
         */
        private fun standing(
            lap: LapLine,
            bestSeconds: Double?,
            previousSeconds: Double?,
        ): String {
            val parts = buildList {
                when {
                    bestSeconds == null -> Unit
                    kotlin.math.abs(lap.seconds - bestSeconds) < 1e-9 ->
                        add("your best clean lap")
                    else -> add("${RiderUnits.delta(lap.seconds - bestSeconds)} s on your best")
                }
                previousSeconds?.let {
                    add("${RiderUnits.delta(lap.seconds - it)} s on the lap before")
                }
            }
            return parts.joinToString("   ·   ")
        }

        private fun sections(digest: SessionDigest?): List<Section> {
            if (digest == null) {
                return listOf(
                    Section(
                        "NOTHING WAS RECORDED INSIDE THIS LAP",
                        listOf(
                            DebriefScreen.Line(
                                "why",
                                "The crossings either side are good, so the time is " +
                                    "right, but no usable fix fell between them.",
                            ),
                        ),
                    ),
                )
            }
            return buildList {
                add(
                    Section(
                        "SPEED",
                        listOf(
                            DebriefScreen.Line("top", RiderUnits.kmh(digest.topSpeedMps), RiderUnits.why(digest.topSpeedMps)),
                            DebriefScreen.Line(
                                "average moving",
                                RiderUnits.kmh(digest.meanMovingSpeedMps),
                                RiderUnits.why(digest.meanMovingSpeedMps),
                            ),
                        ),
                    ),
                )
                add(
                    Section(
                        "DISTANCE AND TIME",
                        listOf(
                            DebriefScreen.Line("lap distance", RiderUnits.metres(digest.distanceM), RiderUnits.why(digest.distanceM)),
                            DebriefScreen.Line("moving", RiderUnits.duration(digest.movingSeconds), RiderUnits.why(digest.movingSeconds)),
                            DebriefScreen.Line("wall clock", RiderUnits.duration(digest.wallSeconds)),
                        ),
                    ),
                )
                add(
                    Section(
                        "HOW HARD",
                        listOf(
                            DebriefScreen.Line(
                                "hardest brake",
                                RiderUnits.gForce(digest.hardestBrakingMps2),
                                RiderUnits.why(digest.hardestBrakingMps2),
                            ),
                            DebriefScreen.Line(
                                "hardest drive",
                                RiderUnits.gForce(digest.hardestAccelerationMps2),
                                RiderUnits.why(digest.hardestAccelerationMps2),
                            ),
                            // Named for what it is, and never for what it is not.
                            DebriefScreen.Line(
                                "hardest turn",
                                RiderUnits.gForce(digest.peakLateralMps2),
                                RiderUnits.why(digest.peakLateralMps2),
                            ),
                        ),
                    ),
                )
                add(
                    Section(
                        "WHAT THE RECEIVER SAW",
                        buildList {
                            add(DebriefScreen.Line("fixes in this lap", "${digest.fixCount}"))
                            add(
                                DebriefScreen.Line(
                                    "dropouts",
                                    if (digest.dropouts == 0) "none" else "${digest.dropouts}",
                                ),
                            )
                            digest.medianHorizontalAccuracyM?.let {
                                add(
                                    DebriefScreen.Line(
                                        "position accuracy",
                                        "%.1f m typical".format(java.util.Locale.ROOT, it),
                                    ),
                                )
                            }
                            digest.medianSpeedAccuracyMps?.let {
                                add(
                                    DebriefScreen.Line(
                                        "speed accuracy",
                                        "%.2f m/s typical".format(java.util.Locale.ROOT, it),
                                    ),
                                )
                            }
                        },
                    ),
                )
            }
        }
    }
}
