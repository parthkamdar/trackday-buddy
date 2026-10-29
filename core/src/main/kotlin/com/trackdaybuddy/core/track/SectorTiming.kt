package com.trackdaybuddy.core.track

/** One lap, split at the sector boundaries. */
public data class SectorSplit(
    val lapIndex: Int,
    /** Seconds in each sector, in order from the start/finish line. */
    val sectorSeconds: List<Double>,
) {
    public val totalSeconds: Double get() = sectorSeconds.sum()
}

public data class SectorTimes(
    val boundaries: List<SectorBoundary>,
    val splits: List<SectorSplit>,
    /** The rider's best time in each sector, across the session. */
    val bestPerSector: List<Double>,
    val note: String,
) {
    public val sectorCount: Int get() = boundaries.size

    /**
     * The lap available from sectors the rider has already ridden.
     *
     * Not a lap anyone did. It is what they would have if they joined up their own
     * best pieces, which is a target they have already proved is reachable — unlike a
     * record someone else set on different tyres.
     */
    public val theoreticalBestSeconds: Double get() = bestPerSector.sum()

    public val bestLap: SectorSplit? get() = splits.minByOrNull { it.totalSeconds }

    /** Per-sector difference between [lapIndex] and the best anyone did in that sector. */
    public fun lossAgainstBest(lapIndex: Int): List<Double>? {
        val lap = splits.firstOrNull { it.lapIndex == lapIndex } ?: return null
        return lap.sectorSeconds.mapIndexed { i, seconds -> seconds - bestPerSector[i] }
    }
}

/**
 * Sector times, from a track trace and a set of boundaries.
 *
 * Sectors are coarse on purpose. Micro-sectors say where in a corner the time went;
 * sectors say which third of the lap is worth looking at, which is the question a
 * rider asks first and the one a three-line debrief answers.
 */
public object SectorTiming {

    /**
     * Returns null when no lap could be split — fewer than one complete lap, or a
     * boundary no lap reached. A partial answer here would be worse than none: a
     * missing sector reads as a fast one.
     */
    public fun analyse(trace: TrackTrace, boundaries: List<SectorBoundary>): SectorTimes? {
        if (boundaries.isEmpty() || trace.laps.isEmpty()) return null

        val interior = boundaries.map { it.sM }.sorted().drop(1)
        val dropped = mutableListOf<String>()

        val splits = trace.laps.mapNotNull { lap ->
            // The first and last edges are the start/finish line, and `LapDetector`
            // has already solved both crossings inside the 1 Hz interval. Taking them
            // from the trace instead would cost up to a second a lap at each end —
            // the fixes fall where they fall, and never on the line.
            val inner = interior.map { lap.timeAt(it) }
            if (inner.any { it == null }) {
                dropped += "lap ${lap.lapIndex}: did not reach every boundary"
                return@mapNotNull null
            }
            val t = listOf(lap.startSeconds) + inner.filterNotNull() + lap.endSeconds
            SectorSplit(lap.lapIndex, t.zipWithNext { a, b -> b - a })
        }

        if (splits.isEmpty()) return null

        val count = splits.first().sectorSeconds.size
        val best = (0 until count).map { i -> splits.minOf { it.sectorSeconds[i] } }

        return SectorTimes(
            boundaries = boundaries.sortedBy { it.sM },
            splits = splits,
            bestPerSector = best,
            note = dropped.joinToString("; "),
        )
    }
}
