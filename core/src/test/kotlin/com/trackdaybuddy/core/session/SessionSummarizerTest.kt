package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.CaptureErrorKind
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.MarkerKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SessionSummarizerTest {

    private fun summarize(bytes: ByteArray): SessionSummary {
        val reader = LogReader.open(ByteArrayInputStream(bytes))
        val s = SessionSummarizer()
        reader.records().forEach(s::accept)
        return s.summarize(reader.truncated)
    }

    private fun log(block: LogWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { it.block() }
        return out.toByteArray()
    }

    @Test
    fun `measures the rate a channel actually delivered`() {
        val bytes = log {
            // 200 Hz for 10 s.
            repeat(2000) { writeAccel(it * 5_000_000L, 0f, 0f, 9.81f) }
        }
        val accel = summarize(bytes).channels.single { it.channel == "accel" }
        assertEquals(2000L, accel.count)
        assertEquals(200.0, accel.medianRateHz, 0.5)
        assertEquals(10.0, accel.durationSeconds, 0.01)
        assertTrue(accel.gaps.isEmpty())
    }

    @Test
    fun `per-satellite measurements are counted as epochs, not as a faster rate`() {
        // Eight satellites per epoch at 1 Hz must read as 1 Hz, not 8 Hz. Getting this
        // wrong would make every phone look like it had a high-rate chipset.
        val bytes = log {
            repeat(30) { epoch ->
                repeat(8) { sv ->
                    writeGnssMeasurement(
                        tNanos = epoch * 1_000_000_000L,
                        constellation = 1, svid = sv, cn0DbHz = 40f,
                        pseudorangeRateMps = 0.0, pseudorangeRateUncertaintyMps = 0.1f,
                        accumulatedDeltaRangeM = 0.0, adrState = 0,
                        carrierFrequencyHz = 1.57542e9f,
                    )
                }
            }
        }
        val ch = summarize(bytes).channels.single { it.channel == "gnss_meas" }
        assertEquals(240L, ch.count)
        assertEquals(30L, ch.epochCount)
        assertEquals(1.0, ch.medianRateHz, 0.01)
    }

    @Test
    fun `a dropout is reported as a gap`() {
        val bytes = log {
            repeat(20) { writeGnssFix1Hz(it.toLong()) }
            repeat(20) { writeGnssFix1Hz(it + 26L) } // six seconds missing
        }
        val ch = summarize(bytes).channels.single { it.channel == "gnss_fix" }
        assertEquals(1, ch.gaps.size)
        assertEquals(7.0, ch.gaps.single().durationSeconds, 0.01)
    }

    @Test
    fun `dual frequency needs two real bands, not two nearby ones`() {
        // GPS L1 and Galileo E1 are both ~1575 MHz. A naive distinct-count would call
        // that dual-frequency and wrongly promise L5 multipath resistance.
        val l1Only = log {
            writeGnssMeasurement(0L, 1, 1, 40f, 0.0, 0.1f, 0.0, 0, 1.57542e9f)
            writeGnssMeasurement(0L, 6, 2, 40f, 0.0, 0.1f, 0.0, 0, 1.57500e9f)
        }
        assertFalse(summarize(l1Only).gnss.dualFrequency)

        val l1AndL5 = log {
            writeGnssMeasurement(0L, 1, 1, 40f, 0.0, 0.1f, 0.0, 0, 1.57542e9f)
            writeGnssMeasurement(0L, 1, 2, 40f, 0.0, 0.1f, 0.0, 0, 1.17645e9f)
        }
        assertTrue(summarize(l1AndL5).gnss.dualFrequency)
    }

    @Test
    fun `carrier phase counts only when the ADR state says it is valid`() {
        val invalid = log {
            writeGnssMeasurement(0L, 1, 1, 40f, 0.0, 0.1f, 1234.5, 0, 1.57542e9f)
        }
        assertFalse(
            summarize(invalid).gnss.accumulatedDeltaRangeSeen,
            "a non-zero ADR with an invalid state must not count as carrier phase",
        )

        val valid = log {
            writeGnssMeasurement(0L, 1, 1, 40f, 0.0, 0.1f, 1234.5, 1, 1.57542e9f)
        }
        assertTrue(summarize(valid).gnss.accumulatedDeltaRangeSeen)
    }

    @Test
    fun `any loss makes a session not clean`() {
        val clean = log {
            writeMarker(0L, MarkerKind.SESSION_START, "")
            repeat(100) { writeAccel(it * 5_000_000L, 0f, 0f, 9.81f) }
            writeMarker(1_000_000_000L, MarkerKind.SESSION_END, "")
        }
        assertTrue(summarize(clean).integrity.isClean)

        val withError = log {
            repeat(100) { writeAccel(it * 5_000_000L, 0f, 0f, 9.81f) }
            writeCaptureError(1L, CaptureErrorKind.BUFFER_OVERRUN, "dropped 12")
        }
        val integrity = summarize(withError).integrity
        assertFalse(integrity.isClean)
        assertEquals(1, integrity.captureErrors.size)
        assertEquals(CaptureErrorKind.BUFFER_OVERRUN, integrity.captureErrors.single().kind)

        val truncatedBytes = clean.copyOfRange(0, clean.size - 5)
        assertFalse(summarize(truncatedBytes).integrity.isClean)
    }

    @Test
    fun `out-of-order timestamps are counted rather than silently sorted`() {
        val bytes = log {
            writeAccel(1_000L, 0f, 0f, 0f)
            writeAccel(3_000L, 0f, 0f, 0f)
            writeAccel(2_000L, 0f, 0f, 0f) // late arrival
            writeAccel(4_000L, 0f, 0f, 0f)
        }
        val integrity = summarize(bytes).integrity
        assertEquals(1L, integrity.outOfOrderTimestamps)
        assertEquals(mapOf("accel" to 1L), integrity.outOfOrderByStream)
    }

    /**
     * The total alone is not actionable, so the report names the stream.
     *
     * A fresh Pixel 10 log on 2026-11-13 read "1 out-of-order timestamps" out of 71,278
     * records with no way to tell whether that was a sensor channel — a curiosity — or a
     * fix stepping back against its own provider, which is a real defect. It was the
     * receiver clock. Nothing in the CLI could have said so.
     */
    @Test
    fun `the out-of-order count says which stream it was on`() {
        val bytes = log {
            writeAccel(1_000L, 0f, 0f, 0f)
            writeAccel(3_000L, 0f, 0f, 0f)
            writeAccel(2_000L, 0f, 0f, 0f)
            writeFix(1_000_000_000L, FixProvider.GNSS)
            writeFix(2_000_000_000L, FixProvider.GNSS)
            writeFix(1_500_000_000L, FixProvider.GNSS)
        }
        val integrity = summarize(bytes).integrity
        assertEquals(2L, integrity.outOfOrderTimestamps)
        assertEquals(
            mapOf("accel" to 1L, IntegrityReport.FIX_WITHIN_PROVIDER to 1L),
            integrity.outOfOrderByStream,
        )
        // A clean log says nothing rather than listing every channel with a zero.
        assertTrue(summarize(log { writeAccel(1_000L, 0f, 0f, 0f) }).integrity.outOfOrderByStream.isEmpty())
    }

    @Test
    fun `a fix behind another provider's later fix is a reorder, not an integrity failure`() {
        // The Pixel 2026-11-08 shape: FUSED stamped 27.31 s arrives before the GNSS fix
        // stamped 27.22 s. Each provider is in order; only the merged stream is not.
        val bytes = log {
            writeFix(26_000_000_000L, FixProvider.GNSS)
            writeFix(27_314_000_000L, FixProvider.FUSED)
            writeFix(27_222_000_000L, FixProvider.GNSS)
            writeFix(27_222_000_000L, FixProvider.GNSS_LEGACY_REQUEST)
            writeFix(28_000_000_000L, FixProvider.FUSED)
        }
        val integrity = summarize(bytes).integrity
        assertTrue(integrity.isClean)
        assertEquals(0L, integrity.outOfOrderTimestamps)
        assertEquals(2L, integrity.crossProviderReorders)
        assertEquals(92_000_000L, integrity.maxCrossProviderReorderNanos)
        assertTrue(integrity.outOfOrderByStream.isEmpty(), "a reorder is not an out-of-order record")
    }

    @Test
    fun `a provider stepping back against itself is still a failure`() {
        val bytes = log {
            writeFix(1_000_000_000L, FixProvider.GNSS)
            writeFix(2_000_000_000L, FixProvider.GNSS)
            writeFix(1_500_000_000L, FixProvider.GNSS)
        }
        val integrity = summarize(bytes).integrity
        assertFalse(integrity.isClean)
        assertEquals(1L, integrity.outOfOrderTimestamps)
        assertEquals(0L, integrity.crossProviderReorders)
    }

    @Test
    fun `a provider repeating a timestamp fails, because ingest would drop it`() {
        val bytes = log {
            writeFix(1_000_000_000L, FixProvider.FUSED)
            writeFix(1_000_000_000L, FixProvider.FUSED)
        }
        assertEquals(1L, summarize(bytes).integrity.outOfOrderTimestamps)
    }

    @Test
    fun `a session with no records summarises without throwing`() {
        val summary = summarize(log { })
        assertEquals(0.0, summary.durationSeconds)
        assertTrue(summary.channels.isEmpty())
        assertTrue(summary.integrity.isClean)
    }

    @Test
    fun `worst interval is reported even when typical jitter is zero`() {
        // Taken from a real Note 10 capture: 500 Hz with an interquartile range of
        // 0.1 us, so jitter reads 0.0%, but with occasional intervals of 2.4x the
        // median. Reporting only the median would hide exactly the tail a filter cares
        // about, and it is below the gap threshold so it is not reported as a gap.
        val bytes = log {
            var t = 0L
            repeat(1000) { i ->
                writeAccel(t, 0f, 0f, 9.81f)
                t += if (i == 500) 4_800_000L else 2_000_000L
            }
        }
        val ch = summarize(bytes).channels.single { it.channel == "accel" }
        assertEquals(500.0, ch.medianRateHz, 1.0)
        assertEquals(0.0, ch.jitterRatio, 0.001)
        assertEquals(0.0048, ch.maxIntervalSeconds, 1e-6)
        assertTrue(ch.gaps.isEmpty(), "2.4x the median is a hiccup, not a gap")
    }

    private fun LogWriter.writeGnssFix1Hz(second: Long) = writeGnssFix(
        tNanos = second * 1_000_000_000L,
        latDeg = 12.9716, lonDeg = 77.5946, altM = 900.0,
        speedMps = 20f, bearingDeg = 90f,
        horizontalAccuracyM = 2.5f, speedAccuracyMps = 0.08f,
        bearingAccuracyDeg = 1.5f, verticalAccuracyM = 4f,
        satellitesUsed = 22,
        provider = FixProvider.GNSS,
    )

    private fun LogWriter.writeFix(tNanos: Long, provider: FixProvider) = writeGnssFix(
        tNanos = tNanos,
        latDeg = 12.9716, lonDeg = 77.5946, altM = 900.0,
        speedMps = 1f, bearingDeg = 90f,
        horizontalAccuracyM = 5f, speedAccuracyMps = 0.2f,
        bearingAccuracyDeg = 10f, verticalAccuracyM = 8f,
        satellitesUsed = 12,
        provider = provider,
    )
}
