package com.trackdaybuddy.replay

import com.trackdaybuddy.core.compare.LapComparison

/**
 * Times a session with our pipeline, reads another system's lap list, and reports
 * where the two disagree.
 *
 * This is the trackday evening, as one command. Without it, every comparison is a
 * spreadsheet built by hand from two apps' outputs, which is slow enough that it gets
 * done once and then not again — and the competitive-baseline gate in
 * docs/11-engineering.md §5 is a gate precisely because it has to be re-run on every
 * fixture, forever.
 *
 * ```
 * tdb compare <session.tdblog> --track <file.tdbtrack> --reference <export.csv>
 * ```
 *
 * Exit codes follow the rest of the CLI: 0 when the gate passes, 1 when it fails or
 * the two lap lists could not be aligned, 2 for a usage or file error.
 */
internal object Compare {

    fun run(args: List<String>): Int = TODO("packet 0002")

    /**
     * The report, as text, with no file or clock in it so a test can pin it.
     *
     * Leads with the alignment — how many laps matched, at what shift, and how many
     * fell off each end — because every number under it is conditional on that being
     * right. A σ computed over four laps of an eleven-lap session is not a baseline,
     * it is a coincidence, and the reader has to see that before the verdict.
     */
    fun render(
        comparison: LapComparison,
        ourSource: String,
        referenceSource: String,
    ): String = TODO("packet 0002")
}
