package com.trackdaybuddy.core.gnss

/**
 * Two real GPS broadcast element sets, as the integers the subframes carry.
 *
 * Source: the IGS combined broadcast ephemeris for 2026-11-01 (GPS week 2443, day of
 * year 305), `tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz`, which is
 * the day of the Aruani Grid session. The RINEX file holds the *decoded* parameters;
 * these are those parameters divided by their IS-GPS-200 scale factors, which comes out
 * integral to better than 3e-4 of a least significant bit in every field — so no
 * rounding decision was made here, the integers are what was broadcast.
 *
 * They are used two ways, and the second is the one that matters.
 *
 * - [GpsLnavDecoderTest] encodes them into subframes and requires them back bit-exactly.
 *   That proves the decode is the inverse of the encode and nothing more; both sides are
 *   this repository's own code and a wrong bit offset would be wrong in both.
 * - [GpsEphemerisOrbitTest] evaluates **both** sets at the instant halfway between their
 *   two reference epochs. The sets are independent least-squares fits made by the GPS
 *   control segment two hours apart, from different tracking data, with no shared
 *   parameters at all. Two independent fits of the same physical orbit agreeing to
 *   sub-metre through this implementation is evidence about the implementation, because
 *   a model with a wrong constant or a confused angle unit has no reason to make two
 *   different fits agree.
 *
 * What neither establishes is whether the bit offsets in [GpsLnavDecoder] match
 * IS-GPS-200, because the RINEX file carries no raw subframes. See RESULT.md.
 */
internal object RealBroadcastElements {

    /** GPS satellite 5, IODE 68, toe 7200 s of GPS week 2443. */
    val G05_IODE68: BroadcastIntegers = BroadcastIntegers(
        svid = 5,
        weekNumber = 2443,
        iodc = 68,
        iode = 68,
        svHealth = 0,
        uraIndex = 2,
        toc = 450, // x 2^4 = 7200 s
        af0 = -510_423,
        af1 = -2,
        af2 = 0,
        tgd = -22,
        toe = 450,
        sqrtA = 2_701_964_712L,
        e = 44_608_714L,
        m0 = 1_994_920_036L,
        deltaN = 11_415,
        omega = 1_034_266_461L,
        omega0 = -216_291_573L,
        omegaDot = -22_390,
        i0 = 671_655_835L,
        idot = -172,
        cuc = -58,
        cus = 1_783,
        crc = 10_454,
        crs = -109,
        cic = 58,
        cis = -4,
    )

    /** The same satellite, IODE 69, toe 14400 s. A separate upload, two hours later. */
    val G05_IODE69: BroadcastIntegers = BroadcastIntegers(
        svid = 5,
        weekNumber = 2443,
        iodc = 69,
        iode = 69,
        svHealth = 0,
        uraIndex = 2,
        toc = 900,
        af0 = -510_426,
        af1 = -2,
        af2 = 0,
        tgd = -22,
        toe = 900,
        sqrtA = 2_701_965_202L,
        e = 44_603_453L,
        m0 = -1_582_186_260L,
        deltaN = 11_352,
        omega = 1_034_305_485L,
        omega0 = -216_331_140L,
        omegaDot = -22_345,
        i0 = 671_655_749L,
        idot = 21,
        cuc = 64,
        cus = 1_960,
        crc = 10_250,
        crs = 35,
        cic = 33,
        cis = 37,
    )
}

/** One element set as the broadcast's scaled integers, before any unit conversion. */
internal data class BroadcastIntegers(
    val svid: Int,
    val weekNumber: Int,
    val iodc: Int,
    val iode: Int,
    val svHealth: Int,
    val uraIndex: Int,
    val toc: Long,
    val af0: Long,
    val af1: Long,
    val af2: Long,
    val tgd: Long,
    val toe: Long,
    val sqrtA: Long,
    val e: Long,
    val m0: Long,
    val deltaN: Long,
    val omega: Long,
    val omega0: Long,
    val omegaDot: Long,
    val i0: Long,
    val idot: Long,
    val cuc: Long,
    val cus: Long,
    val crc: Long,
    val crs: Long,
    val cic: Long,
    val cis: Long,
)
