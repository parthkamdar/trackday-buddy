package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackPoint
import com.trackdaybuddy.format.track.TrackSource
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.math.atan2

/**
 * Pulls a circuit's outline from OpenStreetMap into a `.tdbtrack`.
 *
 * A venue we have never ridden gets a usable outline before we get there — checked on
 * 2026-10-29, Aruani Grid is in OSM as an 812 m `highway=raceway` loop of 65 nodes. Free,
 * keyless, and ODbL, so the attribution travels inside the file
 * ([ADR 0005](../../../../../../../handbook/decisions/0005-osm-geometry-over-google-maps.html)).
 *
 * This runs on a desktop, once per track, and never from the app. The result is a few
 * hundred coordinates in a file; there is no runtime dependency on OSM and nothing to
 * fail in a paddock.
 *
 * **It does not guess a start/finish line.** A centreline is geometry, which OSM has;
 * where a lap begins is a human decision, and an importer that guesses it wrong produces
 * lap times that look entirely reasonable and are measured from the wrong place.
 */
internal object ImportOsm {

    private const val OVERPASS = "https://overpass-api.de/api/interpreter"

    /** Identifies us to a free, donation-funded service. Being anonymous to it is rude. */
    private const val USER_AGENT = "trackday-buddy/0.1 (track import; github.com/parth/trackday-buddy)"

    fun run(args: List<String>): Int {
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && (i == 0 || !args[i - 1].startsWith("--"))
        }
        val latLon = positional.getOrNull(0)
        if (latLon == null) {
            System.err.println(
                "import-osm needs a position: tdb import-osm <lat>,<lon> [out.tdbtrack] " +
                    "[--radius <m>] [--name <name>]",
            )
            return 2
        }
        val parts = latLon.split(",")
        val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
        val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
        if (lat == null || lon == null) {
            System.err.println("could not read '$latLon' as <lat>,<lon>")
            return 2
        }
        val radius = args.indexOf("--radius").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1)?.toIntOrNull() } ?: 1_000
        val nameOverride = args.indexOf("--name").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val mergeInto = args.indexOf("--merge-into").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val out = positional.getOrNull(1)

        println("Asking OpenStreetMap for a raceway within $radius m of $lat, $lon...")
        val json = try {
            fetch(lat, lon, radius)
        } catch (e: Exception) {
            System.err.println("could not reach OpenStreetMap: ${e.message}")
            return 1
        }

        val ways = parseWays(json)
        if (ways.isEmpty()) {
            System.err.println("No highway=raceway found there.")
            System.err.println("  That is not a failure of this tool: plenty of venues are not mapped.")
            System.err.println("  Ride a few laps instead — learn-from-a-ride is the primary path (P6).")
            return 1
        }

        // The longest closed way is the circuit; the shorter ones are pit lanes, access
        // roads and alternate configurations. Picking by length rather than by asking,
        // because the geometry is unambiguous even when the tagging is not.
        val best = ways.maxByOrNull { it.lengthM } ?: return 1
        println("Found ${ways.size} raceway way(s); using the longest:")
        for (w in ways.sortedByDescending { it.lengthM }) {
            val mark = if (w === best) "->" else "  "
            println("  $mark %-28s %5.0f m, %3d nodes%s".format(
                w.name ?: "(unnamed)", w.lengthM, w.points.size, if (w.closed) ", closed loop" else "",
            ))
        }
        if (!best.closed) {
            println("  NOTE: that way is not a closed loop, so it may be a pit lane or a fragment.")
        }

        var track = toTrack(best, nameOverride, lat, lon, radius)

        // The usual shape: RaceChrono gave the timing lines, OSM gives the outline.
        // Merging keeps the human decision — which line is the start/finish — and adds
        // the geometry, rather than making the rider choose between them.
        var mergedFrom: TrackDefinition? = null
        if (mergeInto != null) {
            val existing = File(mergeInto)
            if (!existing.isFile) {
                System.err.println("not a file: $mergeInto")
                return 2
            }
            val prior = TrackDefinition.fromJson(existing.readText())
            mergedFrom = prior
            track = prior.copy(
                centerline = track.centerline,
                // Provenance is now mixed, so say so rather than claiming either source
                // alone. The attribution has to survive, because ODbL follows the data.
                sourceDetail = listOf(prior.sourceDetail, "centreline from " + track.sourceDetail)
                    .filter { it.isNotBlank() }.joinToString("; "),
                attribution = listOf(prior.attribution, track.attribution)
                    .filter { it.isNotBlank() }.distinct().joinToString(" · "),
            )
        }

        val target = File(out ?: mergeInto ?: "${slug(track.name)}.tdbtrack")
        target.writeText(track.toJson())

        println()
        println("wrote ${target.path}")
        println("  ${track.centerline.size} centreline points, %.0f m round".format(best.lengthM))
        println("  ${track.attribution}")
        if (mergedFrom != null) {
            println("  merged into ${mergedFrom.name}, keeping its ${1 + mergedFrom.sectors.size + mergedFrom.unclassifiedLines.size} line(s)")
            mergedFrom.startFinish?.let { println("  start/finish kept: ${it.name}") }
        }
        println()
        if (track.startFinish != null) {
            println("  Start/finish already assigned, so this track can time laps.")
            return 0
        }
        println("  NO START/FINISH — that is deliberate. Where a lap begins is your call,")
        println("  and a guess here produces lap times measured from the wrong place.")
        println("  Ride it, then: tdb map <session> --track ${target.path} --satellite")
        println("  and place the line where you can see it.")
        return 0
    }

    private fun fetch(lat: Double, lon: Double, radius: Int): String {
        val query = """
            [out:json][timeout:60];
            way(around:$radius,$lat,$lon)["highway"="raceway"];
            out geom;
        """.trimIndent()
        val body = "data=" + URLEncoder.encode(query, Charsets.UTF_8)
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val request = HttpRequest.newBuilder(URI.create(OVERPASS))
            .timeout(Duration.ofSeconds(90))
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) {
            // Overpass is a shared free service and is often simply busy. Say which it
            // is, so nobody goes looking for a bug in the query.
            error(
                when (response.statusCode()) {
                    429, 502, 503, 504 ->
                        "Overpass is busy (HTTP ${response.statusCode()}). It is a free, " +
                            "donation-funded service and this happens; wait a minute and retry."
                    else -> "Overpass returned HTTP ${response.statusCode()}"
                },
            )
        }
        return response.body()
    }

    private data class Way(
        val id: Long,
        val name: String?,
        val points: List<GeoPoint>,
        val lengthM: Double,
        val closed: Boolean,
    )

    /**
     * Minimal JSON reading, deliberately.
     *
     * `:format` owns kotlinx.serialization for our own files; pulling a dependency into
     * `:replay` to read one well-known shape from one endpoint would be the larger cost.
     */
    private fun parseWays(json: String): List<Way> {
        val ways = mutableListOf<Way>()
        var i = 0
        while (true) {
            val elementAt = json.indexOf("\"type\": \"way\"", i).takeIf { it >= 0 }
                ?: json.indexOf("\"type\":\"way\"", i).takeIf { it >= 0 }
                ?: break
            val geometryAt = json.indexOf("\"geometry\"", elementAt)
            if (geometryAt < 0) break
            val open = json.indexOf('[', geometryAt)
            val close = json.indexOf(']', open)
            if (open < 0 || close < 0) break

            val points = Regex("\"lat\"\\s*:\\s*(-?[0-9.]+)\\s*,\\s*\"lon\"\\s*:\\s*(-?[0-9.]+)")
                .findAll(json.substring(open, close))
                .map { GeoPoint(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
                .toList()

            if (points.size >= 2) {
                val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(json, elementAt)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val tail = json.substring(close, minOf(json.length, close + 600))
                val name = Regex("\"name\"\\s*:\\s*\"([^\"]*)\"").find(tail)?.groupValues?.get(1)
                ways += Way(
                    id = id,
                    name = name,
                    points = points,
                    lengthM = pathLength(points),
                    closed = points.first().approximately(points.last()),
                )
            }
            i = close
        }
        return ways
    }

    private fun GeoPoint.approximately(other: GeoPoint): Boolean =
        kotlin.math.abs(latDeg - other.latDeg) < 1e-7 &&
            kotlin.math.abs(lonDeg - other.lonDeg) < 1e-7

    private fun pathLength(points: List<GeoPoint>): Double {
        val frame = EnuFrame(points.first())
        var total = 0.0
        for (i in 0 until points.size - 1) {
            total += (frame.toEnu(points[i + 1]) - frame.toEnu(points[i])).horizontalNorm
        }
        return total
    }

    /**
     * Turns a way into a centreline with distance, heading and curvature at each point.
     *
     * Curvature is what corner segmentation runs on, never speed
     * (handbook/10-product-spec.html §2.5.1), so it is computed here rather than left for
     * later — and it is signed, positive left, because a left-hander and a right-hander
     * of the same radius are not the same corner to a motorcyclist.
     */
    private fun toTrack(
        way: Way,
        nameOverride: String?,
        queryLat: Double,
        queryLon: Double,
        radius: Int,
    ): TrackDefinition {
        val frame = EnuFrame(way.points.first())
        val enu = way.points.map { frame.toEnu(it) }
        var s = 0.0
        val points = way.points.indices.map { i ->
            if (i > 0) s += (enu[i] - enu[i - 1]).horizontalNorm
            val previous = enu[(i - 1 + enu.size) % enu.size]
            val next = enu[(i + 1) % enu.size]
            val heading = Math.toDegrees(atan2(next.x - previous.x, next.y - previous.y))
            TrackPoint(
                sM = s,
                latDeg = way.points[i].latDeg,
                lonDeg = way.points[i].lonDeg,
                headingDeg = (heading + 360.0) % 360.0,
                curvaturePerM = curvature(enu[i], previous, next),
            )
        }
        val name = nameOverride ?: way.name ?: "OSM way ${way.id}"
        return TrackDefinition(
            id = slug(name),
            name = name,
            source = TrackSource.OPENSTREETMAP,
            sourceDetail = "OSM way ${way.id}, found within $radius m of $queryLat,$queryLon",
            startFinish = null,
            centerline = points,
            attribution = TrackDefinition.OSM_ATTRIBUTION,
            notes = "Imported outline. The centreline improves once averaged from real laps (P6).",
        )
    }

    /** Signed 1/radius through three consecutive points, positive left. */
    private fun curvature(
        at: com.trackdaybuddy.core.geo.Vec3,
        previous: com.trackdaybuddy.core.geo.Vec3,
        next: com.trackdaybuddy.core.geo.Vec3,
    ): Double {
        val ax = at.x - previous.x
        val ay = at.y - previous.y
        val bx = next.x - at.x
        val by = next.y - at.y
        val cross = ax * by - ay * bx
        val la = kotlin.math.hypot(ax, ay)
        val lb = kotlin.math.hypot(bx, by)
        val lc = kotlin.math.hypot(next.x - previous.x, next.y - previous.y)
        val denominator = la * lb * lc
        // Three points in a line, or coincident: straight, not infinitely curved.
        if (denominator < 1e-9) return 0.0
        return 2.0 * cross / denominator
    }

    private fun slug(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "track" }
}
