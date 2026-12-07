package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.metric.Metric
import java.util.Locale

/**
 * SI turned into what a rider reads, in one place.
 *
 * The conversion happens at this edge and nowhere earlier: `:core` is metres, seconds
 * and metres per second the whole way through (handbook/11-engineering.html §6). What matters
 * here is that it happens *once*. Two screens now show the same lap — the session's lap
 * table and that lap's own page — and a second copy of "%.0f km/h" is a second place
 * that can round differently, drop an uncertainty, or print a dash for a different
 * reason than the first.
 *
 * Every function takes a [Metric], never a double, so a suppressed value cannot be
 * formatted into a number by accident.
 */
internal object RiderUnits {

    /** Shown in a metric's place when there is no honest number to show. */
    const val UNKNOWN: String = "—"

    /** Lap times to hundredths, which is what the lap-time accuracy target supports. */
    fun seconds(value: Double): String = "%.2f s".format(Locale.ROOT, value)

    /** A lap time as a clock reads it: 1:02.47, or 42.31 under a minute. */
    fun lapClock(value: Double): String {
        if (!value.isFinite() || value < 0) return UNKNOWN
        val minutes = (value / 60).toInt()
        val rest = value - minutes * 60
        return if (minutes == 0) {
            "%.2f".format(Locale.ROOT, rest)
        } else {
            "%d:%05.2f".format(Locale.ROOT, minutes, rest)
        }
    }

    /** A gap, signed, because the sign is the whole message. */
    fun delta(seconds: Double): String =
        if (!seconds.isFinite()) UNKNOWN else "%+.2f".format(Locale.ROOT, seconds)

    fun kmh(metric: Metric): String = when (metric) {
        is Metric.Known -> "%.0f km/h ±%.0f".format(
            Locale.ROOT, metric.value * 3.6, metric.uncertainty * 3.6,
        )
        else -> UNKNOWN
    }

    /** The same speed without its error bar, for a column too narrow to carry one. */
    fun kmhShort(metric: Metric): String = when (metric) {
        is Metric.Known -> "%.0f".format(Locale.ROOT, metric.value * 3.6)
        else -> UNKNOWN
    }

    /** Metres under a kilometre, kilometres above it. Nobody reads "11300 m". */
    fun metres(metric: Metric): String = when (metric) {
        is Metric.Known ->
            if (metric.value < 1_000.0) {
                "%.0f m ±%.0f".format(Locale.ROOT, metric.value, metric.uncertainty)
            } else {
                "%.2f km ±%.2f".format(
                    Locale.ROOT, metric.value / 1000.0, metric.uncertainty / 1000.0,
                )
            }
        else -> UNKNOWN
    }

    fun metresShort(metric: Metric): String = when (metric) {
        is Metric.Known ->
            if (metric.value < 1_000.0) {
                "%.0f m".format(Locale.ROOT, metric.value)
            } else {
                "%.2f km".format(Locale.ROOT, metric.value / 1000.0)
            }
        else -> UNKNOWN
    }

    fun duration(metric: Metric): String = when (metric) {
        is Metric.Known -> duration(metric.value)
        else -> UNKNOWN
    }

    fun duration(value: Double): String =
        if (!value.isFinite()) UNKNOWN else "%dm %02ds".format(
            Locale.ROOT, (value / 60).toInt(), (value % 60).toInt(),
        )

    /**
     * Acceleration in g.
     *
     * The unit a rider has a feel for. 1 g is about as hard as a sportbike stops on dry
     * tarmac, so the number is readable as "most of the tyre" or "a fraction of it"
     * without converting anything.
     */
    fun gForce(metric: Metric): String = when (metric) {
        is Metric.Known -> "%.2f g ±%.2f".format(
            Locale.ROOT, metric.value / G, metric.uncertainty / G,
        )
        else -> UNKNOWN
    }

    /**
     * A metric as a rider sees it, with its unit and its error bar.
     *
     * A suppressed metric is a dash, not its sentence: on a table the sentence is
     * identical in every cell and saying it thirty-six times buries the two things that
     * are known. The footnote carries the reason once.
     */
    fun metric(metric: Metric?, unit: String): String = when (metric) {
        is Metric.Known -> "%.1f %s ±%.1f".format(
            Locale.ROOT, metric.value, unit, metric.uncertainty,
        )
        else -> UNKNOWN
    }

    /**
     * Why a figure is not shown, in the rider's words, or "" when it is shown.
     *
     * A suppressed metric is a first-class state in this project, not an error, and "—"
     * alone throws away the one thing worth saying about it: why. The reason is
     * [com.trackdaybuddy.core.metric.SuppressionReason.riderFacing], unchanged.
     */
    fun why(metric: Metric?): String = when (metric) {
        is Metric.Suppressed -> metric.reason.riderFacing.replaceFirstChar { it.uppercase() }
        else -> ""
    }

    private const val G = 9.80665
}
