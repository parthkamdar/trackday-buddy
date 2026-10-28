package com.trackdaybuddy.format.track

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Thrown when a file is not a RaceChrono track share. */
public class RaceChronoImportException(message: String) : IOException(message)

/**
 * Reads a track out of a RaceChrono `.rcz` share.
 *
 * A `.rcz` is a zip holding a single `trackId.json`. Sharing a custom track works on
 * RaceChrono's free tier (session export does not), which makes this the one route out
 * of the app for a track the rider drew themselves.
 *
 * **Scope:** this is for recovering *your own* custom tracks. RaceChrono's bundled
 * library of 2000+ real circuits is their data asset, and docs/05-rea-playbook.md says
 * to leave it alone — OpenStreetMap covers real circuits under an open licence, and for
 * the venues this project actually cares about there is no library entry anyway.
 */
public object RaceChronoImport {

    /**
     * Coordinates are **decimal minutes scaled by 100,000**.
     *
     * Worked example from a real file: `77264325` is 772.64325 minutes, which is
     * 12° 52.643' = 12.877387°. That is the same convention Racelogic's VBOX serial
     * protocol uses, which fits — RaceChrono interoperates with VBO throughout.
     *
     * Worth stating what this is *not*, because two other readings also produce valid
     * latitudes and longitudes and one of them lands 50 km away: it is neither
     * degrees × 1e7 (the usual int32 convention) nor a binary angle over 2^31.
     */
    private const val HUNDRED_THOUSANDTHS_OF_A_MINUTE = 100_000.0
    private const val MINUTES_PER_DEGREE = 60.0

    /** Bearings are millidegrees and widths are millimetres. */
    private const val MILLI = 1000.0

    /** A bearing of exactly zero means "not set", not "due north". */
    private const val BEARING_UNSET = 0

    private const val ENTRY_NAME = "trackId.json"
    private const val MAX_ENTRY_BYTES = 4L * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    public fun read(file: File): ImportedTrack {
        val text = try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry(ENTRY_NAME)
                    ?: throw RaceChronoImportException(
                        "no $ENTRY_NAME inside ${file.name} — not a RaceChrono track share",
                    )
                if (entry.size > MAX_ENTRY_BYTES) {
                    throw RaceChronoImportException("$ENTRY_NAME is implausibly large")
                }
                zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
            }
        } catch (e: java.util.zip.ZipException) {
            throw RaceChronoImportException("${file.name} is not a zip: ${e.message}")
        }

        return parse(text, sourceDetail = file.name)
    }

    public fun parse(trackJson: String, sourceDetail: String = ""): ImportedTrack {
        val root = try {
            json.decodeFromString(RcRoot.serializer(), trackJson)
        } catch (e: Exception) {
            throw RaceChronoImportException("could not parse trackId.json: ${e.message}")
        }
        val rc = root.track
            ?: throw RaceChronoImportException("trackId.json has no 'track' object")

        val lines = rc.traps.orEmpty().map { trap ->
            TrackLine(
                name = trap.name.orEmpty().ifBlank { "unnamed" },
                centerLatDeg = toDegrees(trap.centerLatitude),
                centerLonDeg = toDegrees(trap.centerLongitude),
                bearingDeg = trap.bearing
                    ?.takeIf { it != BEARING_UNSET }
                    ?.let { it / MILLI },
                widthM = (trap.width ?: 0) / MILLI,
                uniDirectional = trap.uniDirectional ?: false,
                importedType = trap.type,
            )
        }

        // Every line arrives unclassified. RaceChrono's trap type enum is not documented
        // anywhere we can rely on, and a wrong guess about which line is the
        // start/finish yields plausible-looking lap times measured from the wrong place.
        // The rider resolves it; see TrackDefinition.startFinish.
        val track = TrackDefinition(
            id = slug(rc.name),
            name = rc.name?.ifBlank { null } ?: "Imported track",
            source = TrackSource.RACECHRONO_RCZ,
            sourceDetail = sourceDetail,
            startFinish = null,
            unclassifiedLines = lines,
            notes = "Imported from RaceChrono. Start/finish not yet assigned.",
        )
        return ImportedTrack(track, rawTrapTypes = lines.mapNotNull { it.importedType })
    }

    /** Assigns one of [TrackDefinition.unclassifiedLines] as the start/finish. */
    public fun withStartFinish(track: TrackDefinition, lineName: String): TrackDefinition {
        val chosen = track.unclassifiedLines.firstOrNull { it.name == lineName }
            ?: throw IllegalArgumentException(
                "no unclassified line named '$lineName'; have " +
                    track.unclassifiedLines.joinToString { it.name },
            )
        return track.copy(
            startFinish = chosen,
            unclassifiedLines = track.unclassifiedLines.filterNot { it.name == lineName },
            notes = "Imported from RaceChrono; start/finish assigned by hand.",
        )
    }

    private fun toDegrees(raw: Int?): Double {
        requireNotNull(raw) { "trap is missing a coordinate" }
        return raw / HUNDRED_THOUSANDTHS_OF_A_MINUTE / MINUTES_PER_DEGREE
    }

    private fun slug(name: String?): String =
        (name ?: "track").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "track" }

    @Serializable
    private data class RcRoot(val track: RcTrack? = null)

    @Serializable
    private data class RcTrack(
        val name: String? = null,
        val traps: List<RcTrap>? = null,
    )

    @Serializable
    private data class RcTrap(
        val name: String? = null,
        @SerialName("centerLatitude") val centerLatitude: Int? = null,
        @SerialName("centerLongitude") val centerLongitude: Int? = null,
        val bearing: Int? = null,
        val width: Int? = null,
        val type: Int? = null,
        val uniDirectional: Boolean? = null,
    )
}

/** The imported track plus what the source said, for traceability. */
public data class ImportedTrack(
    val track: TrackDefinition,
    val rawTrapTypes: List<Int>,
)
