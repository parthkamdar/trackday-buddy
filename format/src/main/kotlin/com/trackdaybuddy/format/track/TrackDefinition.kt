package com.trackdaybuddy.format.track

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A track, as a `.tdbtrack` file.
 *
 * Small, human-readable JSON on purpose: handbook/10-product-spec.html §2.5 makes sharing a
 * track over WhatsApp the second track-creation path, and that only works if a track is
 * one small file with no backend behind it.
 *
 * [centerline] is empty for a freshly imported track. It gets filled by averaging the
 * rider's own laps (handbook/03-accuracy-playbook.html §5), which is both more accurate than
 * anything we could import and the only way to get the `(s, n)` frame.
 */
@Serializable
public data class TrackDefinition(
    val schemaVersion: Int = SCHEMA_VERSION,
    val id: String,
    val name: String,
    val source: TrackSource,
    val sourceDetail: String = "",
    /**
     * Null until a human has said which line is the start/finish.
     *
     * Deliberately not inferred. An importer that guesses wrong produces lap times that
     * look entirely reasonable and are measured from the wrong place, and nothing
     * downstream could detect it.
     */
    val startFinish: TrackLine? = null,
    val sectors: List<TrackLine> = emptyList(),
    /** Lines we imported but whose role we have not established. Never silently dropped. */
    val unclassifiedLines: List<TrackLine> = emptyList(),
    val centerline: List<TrackPoint> = emptyList(),
    /**
     * Credit that must be shown wherever this track is drawn, or empty when none is owed.
     *
     * A licence obligation travels with the data, not with the app, so it has to live in
     * the file — a `.tdbtrack` sent over WhatsApp arrives without any of our code or
     * documentation attached. Empty for a track learned from the rider's own laps, which
     * is their own data and owes nobody anything.
     */
    val attribution: String = "",
    val notes: String = "",
) {
    init {
        require(source != TrackSource.OPENSTREETMAP || attribution.isNotBlank()) {
            "an OpenStreetMap-derived track must carry its ODbL attribution"
        }
    }

    public val isUsableForLapTiming: Boolean get() = startFinish != null

    public fun toJson(): String = json.encodeToString(serializer(), this)

    public companion object {
        public const val SCHEMA_VERSION: Int = 1

        /** What OSM's attribution guidelines ask for, and what an OSM import must store. */
        public const val OSM_ATTRIBUTION: String = "© OpenStreetMap contributors (ODbL)"
        public const val FILE_EXTENSION: String = "tdbtrack"

        public val json: Json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        public fun fromJson(text: String): TrackDefinition =
            json.decodeFromString(serializer(), text)
    }
}

public enum class TrackSource {
    /** Imported from a RaceChrono `.rcz` share. */
    RACECHRONO_RCZ,

    /**
     * Pulled from OpenStreetMap, typically a `highway=raceway` way.
     *
     * **Carries a licence obligation.** OSM data is ODbL: a track file holding
     * OSM-derived coordinates is a derivative database, so if it is shared it must stay
     * ODbL and carry attribution. [TrackDefinition.attribution] holds the text, and it
     * is required for this source — see
     * handbook/decisions/0005-osm-geometry-over-google-maps.html.
     */
    OPENSTREETMAP,

    /** Built by averaging the rider's own laps — the primary path (P6). */
    LEARNED_FROM_RIDING,

    /** Drawn by hand on a map. */
    MANUAL,
}

/**
 * A timing line, stored the way RaceChrono stores one: a centre point, the direction of
 * travel through it, and a width. Two endpoints are derived from those when needed.
 *
 * [widthM] has to come from the track, never a constant. RaceChrono's own default trap
 * is 50-75 m, which is nonsense on a 7 m-wide kart track (handbook/10-product-spec.html
 * §2.5.1).
 */
@Serializable
public data class TrackLine(
    val name: String,
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    /** Degrees from north, direction of travel. Null when the source did not set one. */
    val bearingDeg: Double?,
    val widthM: Double,
    /** True if a crossing only counts in [bearingDeg]'s direction. */
    val uniDirectional: Boolean,
    /** The source's own type tag, kept so an import stays traceable to its origin. */
    val importedType: Int? = null,
)

/** One point of a learned centreline. */
@Serializable
public data class TrackPoint(
    /** Distance along the lap from the start/finish, metres. */
    val sM: Double,
    val latDeg: Double,
    val lonDeg: Double,
    val headingDeg: Double,
    /** Signed 1/radius, positive left. Corner segmentation is driven by this, not speed. */
    val curvaturePerM: Double,
)
