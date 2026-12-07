package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Two providers in one log, and the fix the receiver gave no speed for.
 *
 * Both are ADR 0014. The first is the measurement the next ride has to make; the second
 * is the defect that measurement would otherwise be built on — Android returns `0.0f`
 * from `getSpeed()` when `hasSpeed()` is false, so "unknown" was being logged as
 * "stationary" (handbook/17-first-trackday-rca.html §F4).
 */
class ProviderIngestTest {

    private fun fix(
        seconds: Double,
        speed: Float,
        provider: FixProvider,
        bearing: Float = 90f,
    ) = LogRecord.GnssFix(
        tNanos = (seconds * 1e9).toLong(),
        latDeg = 12.8768 + seconds * 1e-5,
        lonDeg = 77.7427,
        altM = 810.0,
        speedMps = speed,
        bearingDeg = bearing,
        horizontalAccuracyM = 6f,
        speedAccuracyMps = 0.3f,
        bearingAccuracyDeg = 5f,
        verticalAccuracyM = 10f,
        satellitesUsed = 20,
        provider = provider,
    )

    private fun both(): List<LogRecord> = buildList {
        for (i in 0..9) {
            add(fix(i.toDouble(), 10f, FixProvider.GNSS))
            // The fused stream is deliberately offset in time and faster: a merge would
            // look plausible and be meaningless.
            add(fix(i + 0.5, 14f, FixProvider.FUSED))
        }
    }

    @Test
    fun `each provider is ingested alone, never merged`() {
        val records = both()
        val gnss = SessionIngest.ingest(records.asSequence(), FixProvider.GNSS)
        val fused = SessionIngest.ingest(records.asSequence(), FixProvider.FUSED)

        assertEquals(10, gnss.fixes.size)
        assertEquals(10, fused.fixes.size)
        assertTrue(gnss.fixes.all { it.provider == FixProvider.GNSS })
        assertTrue(fused.fixes.all { it.provider == FixProvider.FUSED })
    }

    @Test
    fun `the default is GNSS, so every caller written before v3 is unchanged`() {
        // Source compatibility is the point: the whole pipeline calls ingest(records)
        // and must keep reading exactly the stream it always read.
        val records = both()
        assertEquals(
            SessionIngest.ingest(records.asSequence(), FixProvider.GNSS).fixes.size,
            SessionIngest.ingest(records.asSequence()).fixes.size,
        )
    }

    @Test
    fun `a fix the receiver gave no speed for is rejected, and said so`() {
        // NaN is how the capture side now says "the receiver reported no speed". It must
        // not reach the maths: speed is consumed in fifteen places in :core and a NaN
        // propagates silently through maxOf, minBy and coerceIn alike.
        val records = buildList {
            for (i in 0..9) add(fix(i.toDouble(), if (i == 4) Float.NaN else 10f, FixProvider.GNSS))
        }
        val session = SessionIngest.ingest(records.asSequence())

        assertEquals(10, session.fixes.size, "the fix is kept in the session")
        assertEquals(9, session.usableFixes.size, "but excluded from every metric")
        assertTrue(
            session.ingest.rejectedFixes.keys.any { "no speed" in it },
            "the reason must name itself: ${session.ingest.rejectedFixes}",
        )
    }

    @Test
    fun `no figure comes back as NaN when a fix had no speed`() {
        val records = buildList {
            for (i in 0..29) add(fix(i.toDouble(), if (i % 7 == 0) Float.NaN else 12f, FixProvider.GNSS))
        }
        val digest = SessionDigest.of(SessionIngest.ingest(records.asSequence()))
        for (metric in listOf(
            digest.distanceM, digest.topSpeedMps, digest.meanMovingSpeedMps,
            digest.movingSeconds, digest.hardestBrakingMps2, digest.peakLateralMps2,
        )) {
            val value = (metric as? com.trackdaybuddy.core.metric.Metric.Known)?.value
            assertTrue(value == null || value.isFinite(), "a NaN reached a rider: $metric")
        }
    }
}
