package com.trackdaybuddy.replay

import com.trackdaybuddy.core.gnss.GpsEphemeris
import com.trackdaybuddy.core.gnss.GpsTime
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Reads GPS broadcast element sets out of a RINEX 3 navigation file.
 *
 * **This is a diagnostic path and it lives in `:replay` on purpose.** The shipped app
 * gets its ephemeris from the navigation messages the phone itself recorded; a RINEX
 * file is a third party's decode of the same broadcast, fetched over the internet after
 * the fact. Running the solve against one proves the *arithmetic* — the orbit model, the
 * velocity solve, the time recovery — over a real day's orbits. It proves nothing about
 * the on-device path, because it skips the whole of it: the subframe framing, the
 * data-bit inversion question, the issue-of-data matching. Keeping this out of `:core`
 * is what keeps those two claims from being confused for each other.
 *
 * Format: RINEX 3.0x navigation, as published by IGS. The epoch line is
 * `G<PRN> yyyy mm dd hh mm ss` followed by three 19-character fields, then seven
 * continuation lines of four fields each. Field order is fixed by the standard, and the
 * parser below reads it positionally rather than by any header, because a navigation
 * record has no labels.
 *
 * One thing worth stating because getting it wrong is silent: RINEX already holds
 * angles in **radians** and distances in **metres**. The power-of-two scale factors and
 * the semicircle multiplication that [com.trackdaybuddy.core.gnss.GpsLnavDecoder]
 * applies to a subframe have already been applied by whoever wrote the file, so nothing
 * here scales anything. Applying them twice would put the satellite on the far side of
 * the planet, which is at least the kind of error you notice.
 */
internal object RinexNav {

    /** What a parse found, including what it did not understand. */
    data class Result(
        val ephemerides: List<GpsEphemeris>,
        /** Records skipped because they were not GPS. */
        val nonGpsRecords: Int,
        /** Records that looked like GPS and could not be read. */
        val malformedRecords: Int,
        val programLine: String,
    )

    /** GPS week zero began on this Julian day: 1980-01-06. */
    private const val GPS_EPOCH_JULIAN_DAY = 2_444_244.5

    fun read(file: File): Result {
        val reader = if (file.name.endsWith(".gz", ignoreCase = true)) {
            BufferedReader(InputStreamReader(GZIPInputStream(file.inputStream())))
        } else {
            BufferedReader(InputStreamReader(file.inputStream()))
        }
        reader.use { return parse(it) }
    }

    fun parse(reader: BufferedReader): Result {
        val lines = reader.readLines()
        var index = 0
        var programLine = ""

        // The header ends at END OF HEADER; everything before it is labelled in
        // columns 60 onwards and none of it is needed for an orbit.
        while (index < lines.size) {
            val line = lines[index]
            index++
            if (line.length >= 60) {
                val label = line.substring(60).trim()
                if (label == "PGM / RUN BY / DATE") programLine = line.substring(0, 60).trim()
                if (label == "END OF HEADER") break
            }
        }

        val ephemerides = mutableListOf<GpsEphemeris>()
        var nonGps = 0
        var malformed = 0

        while (index < lines.size) {
            val line = lines[index]
            if (line.length < 23 || line[0] == ' ') {
                index++
                continue
            }
            if (line[0] != 'G') {
                // Every constellation's record is eight lines, so skipping by eight
                // keeps the cursor on an epoch line. SBAS and GLONASS are four, which
                // is why the loop re-checks rather than trusting the stride.
                nonGps++
                index++
                continue
            }
            if (index + 7 >= lines.size) {
                malformed++
                break
            }
            val record = runCatching { readRecord(lines, index) }.getOrNull()
            if (record == null) malformed++ else ephemerides += record
            index += 8
        }

        return Result(ephemerides, nonGps, malformed, programLine)
    }

    private fun readRecord(lines: List<String>, at: Int): GpsEphemeris? {
        val epochLine = lines[at]
        val svid = epochLine.substring(1, 3).trim().toIntOrNull() ?: return null

        val values = DoubleArray(31)
        values[0] = field(epochLine, 23)
        values[1] = field(epochLine, 42)
        values[2] = field(epochLine, 61)
        for (row in 1..7) {
            val line = lines[at + row]
            for (column in 0..3) {
                values[3 + (row - 1) * 4 + column] = field(line, 4 + column * 19)
            }
        }

        val af0 = values[0]
        val af1 = values[1]
        val af2 = values[2]
        val iode = values[3]
        val crs = values[4]
        val deltaN = values[5]
        val m0 = values[6]
        val cuc = values[7]
        val eccentricity = values[8]
        val cus = values[9]
        val sqrtA = values[10]
        val toe = values[11]
        val cic = values[12]
        val omega0 = values[13]
        val cis = values[14]
        val i0 = values[15]
        val crc = values[16]
        val omega = values[17]
        val omegaDot = values[18]
        val idot = values[19]
        val week = values[21]
        val svHealth = values[24]
        val tgd = values[25]
        val iodc = values[26]

        if (sqrtA <= 0.0 || eccentricity < 0.0 || eccentricity >= 1.0) return null

        // toc comes from the epoch line's calendar date, which RINEX writes in GPS time
        // for a GPS record — no leap second is involved and none must be applied.
        val toc = tocSecondsOfWeek(epochLine, week.toInt()) ?: return null

        return GpsEphemeris(
            svid = svid,
            weekNumber = week.toInt(),
            iode = iode.toInt(),
            iodc = iodc.toInt(),
            toeSeconds = toe,
            tocSeconds = toc,
            semiMajorAxisM = sqrtA * sqrtA,
            eccentricity = eccentricity,
            meanAnomalyRad = m0,
            meanMotionDifferenceRadPerS = deltaN,
            argumentOfPerigeeRad = omega,
            rightAscensionRad = omega0,
            rightAscensionRateRadPerS = omegaDot,
            inclinationRad = i0,
            inclinationRateRadPerS = idot,
            cosLatitudeCorrectionRad = cuc,
            sinLatitudeCorrectionRad = cus,
            cosRadiusCorrectionM = crc,
            sinRadiusCorrectionM = crs,
            cosInclinationCorrectionRad = cic,
            sinInclinationCorrectionRad = cis,
            clockBiasSeconds = af0,
            clockDriftSecondsPerS = af1,
            clockDriftRateSecondsPerS2 = af2,
            groupDelaySeconds = tgd,
            healthBits = svHealth.toInt(),
            uraIndex = 0,
        )
    }

    private fun field(line: String, start: Int): Double {
        if (line.length <= start) return 0.0
        val end = minOf(start + 19, line.length)
        val text = line.substring(start, end).trim()
        if (text.isEmpty()) return 0.0
        return text.replace('D', 'E').replace('d', 'E').toDouble()
    }

    /** Seconds of GPS week [week] at the calendar instant on a RINEX epoch line. */
    private fun tocSecondsOfWeek(epochLine: String, week: Int): Double? {
        val year = epochLine.substring(4, 8).trim().toIntOrNull() ?: return null
        val month = epochLine.substring(9, 11).trim().toIntOrNull() ?: return null
        val day = epochLine.substring(12, 14).trim().toIntOrNull() ?: return null
        val hour = epochLine.substring(15, 17).trim().toIntOrNull() ?: return null
        val minute = epochLine.substring(18, 20).trim().toIntOrNull() ?: return null
        val second = epochLine.substring(21, 23).trim().toIntOrNull() ?: return null

        val julian = julianDay(year, month, day)
        val daysSinceGpsEpoch = julian - GPS_EPOCH_JULIAN_DAY
        val secondsSinceGpsEpoch = daysSinceGpsEpoch * 86_400.0 +
            hour * 3600.0 + minute * 60.0 + second
        return secondsSinceGpsEpoch - week * GpsTime.SECONDS_PER_WEEK
    }

    /** Julian day number at midnight of a Gregorian date. Fliegel and van Flandern. */
    private fun julianDay(year: Int, month: Int, day: Int): Double {
        val a = (14 - month) / 12
        val y = year + 4800 - a
        val m = month + 12 * a - 3
        val jdn = day + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045
        return jdn - 0.5
    }
}
