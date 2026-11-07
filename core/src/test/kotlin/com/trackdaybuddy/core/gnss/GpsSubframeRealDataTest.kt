package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The decode, against navigation messages from an actual phone.
 *
 * ## Why this test exists
 *
 * Everything else in this package was green while the decoder could not read a single
 * real subframe. On the first four log-format-v4 captures the parity held on **0 of 436**
 * GPS subframes and **no element set was built at all**. The defect was an assumption —
 * that the platform hands over the air interface unchanged, so the decoder had to undo
 * IS-GPS-200 §20.3.5's data-bit inversion itself. It does not; it complements the whole
 * thirty-bit word, parity included.
 *
 * A synthetic round trip could not catch that, and it is worth being precise about why:
 * [SubframeBuilder] and [GpsSubframe] *shared* the assumption. The builder generated
 * exactly what the decoder expected, so every test passed, and the one thing neither of
 * them had was a byte that came off a real satellite.
 *
 * So the fixture this reads is forty-byte `GnssNavigationMessage.getData()` payloads
 * committed verbatim. Three claims are asserted that only real bytes can support:
 *
 * 1. parity holds — 54 bits of Hamming check per subframe;
 * 2. the subframe ID decoded from the bits equals the platform's own
 *    `getSubmessageId()`, which is an independent channel and the thing that pins the
 *    convention;
 * 3. the elements assemble into an orbit that is physically a GPS satellite.
 */
class GpsSubframeRealDataTest {

    private data class RealMessage(val svid: Int, val submessageId: Int, val data: ByteArray)

    private val messages: List<RealMessage> by lazy { load() }

    @Test
    fun `every committed subframe frames and its parity holds`() {
        val good = usable()
        assertTrue(good.size >= 12, "expected a dozen real subframes, got ${good.size}")
        for (message in good) {
            val framing = GpsSubframe.frame(message.data)
            assertTrue(
                framing is FramingResult.Framed,
                "svid ${message.svid} subframe ${message.submessageId} did not frame: $framing",
            )
        }
    }

    /**
     * The assertion that pins the convention.
     *
     * `getSubmessageId()` is the platform's own count, arrived at by its own decode, and
     * it is in the record beside the bytes. If the decoder were wrong about the
     * inversion, subframe 2 would read as 5 and subframe 3 as 4 — both inside the valid
     * range, so nothing else would notice. That is exactly how the defect hid.
     */
    @Test
    fun `the decoded subframe ID matches the platform's own submessageId`() {
        for (message in usable()) {
            val subframe = requireNotNull(GpsSubframe.parse(message.data)) {
                "svid ${message.svid} did not frame"
            }
            assertEquals(
                message.submessageId,
                subframe.subframeId,
                "svid ${message.svid}: the platform called this subframe " +
                    "${message.submessageId} and the bits decode to ${subframe.subframeId}. " +
                    "A 2/5 or 3/4 swap here means the data-bit inversion is being applied " +
                    "when it should not be",
            )
        }
    }

    @Test
    fun `the Note 10 delivers the pre-de-inverted convention`() {
        val conventions = usable().mapNotNull { GpsSubframe.parse(it.data)?.convention }.toSet()
        assertEquals(
            setOf(NavMessageConvention.PRE_DEINVERTED),
            conventions,
            "every real payload should prove itself pre-de-inverted by its parity",
        )
    }

    @Test
    fun `a word the receiver could not recover is rejected as that, not as bad parity`() {
        val sentinel = messages.firstOrNull { hasTopBitsSet(it.data) }
        assumeTrue(sentinel != null, "the fixture carries no unrecoverable-word payload")
        assertEquals(
            FramingResult.Rejection.UNRECOVERABLE_WORD,
            GpsSubframe.frame(sentinel!!.data),
            "a 0x_BADC0DE word is the receiver losing a word, not the decoder failing",
        )
    }

    @Test
    fun `the committed subframes assemble into real GPS orbits`() {
        val bySatellite = usable()
            .mapNotNull { message ->
                GpsSubframe.parse(message.data)?.let { message.svid to it }
            }
            .groupBy({ it.first }, { it.second })

        var built = 0
        for ((svid, subframes) in bySatellite) {
            val one = subframes.firstOrNull { it.subframeId == 1 } ?: continue
            val two = subframes.firstOrNull { it.subframeId == 2 } ?: continue
            val three = subframes.firstOrNull { it.subframeId == 3 } ?: continue

            // The receiver clock of that session put it in GPS week 2443; the fixture's
            // own header records the day. Passing the week in is what unrolls the
            // broadcast's ten bits, and 2443 mod 1024 is 395.
            val clock = requireNotNull(GpsLnavDecoder.decodeSubframe1(one, referenceWeek = 2443))
            val orbitA = requireNotNull(GpsLnavDecoder.decodeSubframe2(two))
            val orbitB = requireNotNull(GpsLnavDecoder.decodeSubframe3(three))
            assertEquals(2443, clock.weekNumber, "svid $svid")

            val ephemeris = requireNotNull(
                GpsLnavDecoder.assemble(
                    svid, clock, orbitA, orbitB, two.transmissionTowSeconds,
                ),
            ) {
                "svid $svid: subframes 1, 2 and 3 from one satellite should agree on " +
                    "their issue of data (iodc ${clock.iodc}, iode ${orbitA.iode}/${orbitB.iode})"
            }
            built++

            // The numbers a GPS orbit must have. A wrong bit offset inside a word would
            // not produce these.
            assertEquals(
                26_560_000.0,
                ephemeris.semiMajorAxisM,
                20_000.0,
                "svid $svid semi-major axis",
            )
            assertTrue(
                ephemeris.eccentricity < 0.03,
                "svid $svid eccentricity ${ephemeris.eccentricity} is not a GPS orbit",
            )
            assertEquals(
                55.0,
                Math.toDegrees(ephemeris.inclinationRad),
                4.0,
                "svid $svid inclination, degrees — GPS is nominally 55",
            )
            assertTrue(
                ephemeris.toeSeconds in 0.0..604_800.0,
                "svid $svid toe ${ephemeris.toeSeconds} is not a time of week",
            )
            assertEquals(0, ephemeris.healthBits, "svid $svid health")

            // And the orbit must evaluate to a satellite in the sky at that epoch.
            val state = ephemeris.stateAt(GpsTime(2443, ephemeris.toeSeconds))
            assertEquals(
                26_560_000.0,
                state.positionEcefM.norm,
                900_000.0,
                "svid $svid orbital radius at its own reference epoch",
            )
            assertTrue(
                state.velocityEcefMps.norm in 2_000.0..4_000.0,
                "svid $svid earth-fixed speed ${state.velocityEcefMps.norm} m/s",
            )
        }
        assertTrue(built >= 4, "only $built complete element sets built from the fixture")
    }

    private fun usable(): List<RealMessage> = messages.filterNot { hasTopBitsSet(it.data) }

    private fun hasTopBitsSet(data: ByteArray): Boolean {
        for (w in 0 until data.size / 4) {
            if ((data[w * 4].toInt() and 0xC0) != 0) return true
        }
        return false
    }

    private fun load(): List<RealMessage> {
        val file = findUp("tests/fixtures/ephemeris/note10-gps-l1ca-subframes-20261107.txt")
        assumeTrue(file != null, "subframe fixture not found — run from inside the repository")
        return file!!.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                val parts = line.split(Regex("\\s+"))
                check(parts.size == 3) { "malformed fixture line: $line" }
                val hex = parts[2]
                check(hex.length == GpsSubframe.PAYLOAD_BYTES * 2) {
                    "a payload must be ${GpsSubframe.PAYLOAD_BYTES} bytes: $line"
                }
                RealMessage(
                    svid = parts[0].toInt(),
                    submessageId = parts[1].toInt(),
                    data = ByteArray(hex.length / 2) {
                        hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
                    },
                )
            }
    }

    private fun findUp(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }
}
