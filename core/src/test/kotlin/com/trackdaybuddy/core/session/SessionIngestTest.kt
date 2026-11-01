package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SessionIngestTest {

    private fun ingest(block: LogWriter.() -> Unit): Session {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { it.block() }
        return SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }

    private fun LogWriter.fix(
        seconds: Double,
        latDeg: Double = 12.9716,
        lonDeg: Double = 77.5946,
        accuracyM: Float = 6f,
        satellites: Int = 20,
        speedMps: Float = 20f,
        speedAccuracyMps: Float = 0.4f,
    ) = writeGnssFix(
        tNanos = (seconds * 1e9).toLong(),
        latDeg = latDeg,
        lonDeg = lonDeg,
        altM = 900.0,
        speedMps = speedMps,
        bearingDeg = 90f,
        horizontalAccuracyM = accuracyM,
        speedAccuracyMps = speedAccuracyMps,
        bearingAccuracyDeg = 2f,
        verticalAccuracyM = 3f,
        satellitesUsed = satellites,
        provider = FixProvider.GNSS,
    )

    @Test
    fun `the frame origin skips the rubbish a cold receiver emits first`() {
        // Exactly the shape of the real 2026-10-28 session: it opens at 96 m claimed
        // accuracy on 8 satellites, 100 m from where the bike actually was. Anchoring
        // the session frame there would offset every position for the whole session,
        // consistently, invisibly.
        val session = ingest {
            fix(0.0, latDeg = 12.9725, accuracyM = 96f, satellites = 8)
            fix(1.0, latDeg = 12.9724, accuracyM = 48f, satellites = 9)
            fix(2.0, latDeg = 12.9716, accuracyM = 6f, satellites = 20)
            fix(3.0, latDeg = 12.9716, accuracyM = 6f, satellites = 20)
        }

        assertEquals(2, session.ingest.frameOriginFixIndex, "origin must be the first GOOD fix")
        assertEquals(0.0, session.fixes[2].enu.x, 1e-6)
        assertEquals(0.0, session.fixes[2].enu.y, 1e-6)
        // The early fixes keep their real offset rather than being quietly moved.
        assertTrue(session.fixes[0].enu.y > 50.0, "the bad opening fix is still where it claimed")
    }

    @Test
    fun `a fix too coarse to use is rejected but not deleted`() {
        val session = ingest {
            fix(0.0, accuracyM = 6f)
            fix(1.0, accuracyM = 48f)   // beyond MAX_USABLE
            fix(2.0, accuracyM = 6f)
        }
        assertEquals(3, session.fixes.size, "nothing is dropped from the record")
        assertEquals(2, session.ingest.usableFixes)
        assertEquals(FixQuality.REJECTED, session.fixes[1].quality)
        assertTrue(session.ingest.rejectedFixes.isNotEmpty(), "and the reason is reported")
    }

    @Test
    fun `a coarse but usable fix is marginal, not good and not gone`() {
        val session = ingest {
            fix(0.0, accuracyM = 6f)
            fix(1.0, accuracyM = 24f)
            fix(2.0, accuracyM = 6f, speedAccuracyMps = 5f)
        }
        assertEquals(FixQuality.GOOD, session.fixes[0].quality)
        assertEquals(FixQuality.MARGINAL, session.fixes[1].quality, "coarse position")
        assertEquals(FixQuality.MARGINAL, session.fixes[2].quality, "poor speed accuracy")
        assertEquals(3, session.usableFixes.size)
    }

    @Test
    fun `time going backwards is dropped and counted, never silently re-sorted`() {
        val session = ingest {
            fix(0.0)
            fix(1.0)
            fix(0.5)   // the clock went backwards
            fix(2.0)
        }
        assertEquals(3, session.fixes.size)
        assertEquals(1, session.ingest.outOfOrderDropped)
        assertTrue(!session.ingest.isClean, "a session with a clock problem is not clean")
        assertTrue(
            session.fixes.zipWithNext().all { (a, b) -> b.tNanos > a.tNanos },
            "what survives must be strictly increasing",
        )
    }

    @Test
    fun `a dropout is reported as a gap`() {
        val session = ingest {
            fix(0.0); fix(1.0); fix(2.0)
            fix(9.0)   // seven seconds of nothing
            fix(10.0)
        }
        assertEquals(1, session.ingest.gaps.size)
        assertEquals(7.0, session.ingest.gaps.single().durationSeconds, 1e-6)
    }

    @Test
    fun `a session with no fixes at all does not explode`() {
        val session = ingest { }
        assertTrue(session.fixes.isEmpty())
        assertEquals(0.0, session.durationSeconds)
        assertEquals(-1, session.ingest.frameOriginFixIndex)
    }
}
