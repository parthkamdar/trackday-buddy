# 0011 — The phone draws the satellite backdrop ADR 0006 chose

Date: 2026-10-30 · Status: accepted

## Context

[ADR 0006](0006-satellite-backdrop-with-an-offline-data-layer.md) chose a satellite backdrop
over an OSM data layer, with one hard rule: *no value a rider is shown may be computed
from, or blocked by, a tile.* It flagged one surviving cost — a one-time API key with
billing attached.

The desktop got both halves on 2026-10-29: `tdb map --satellite` fetches a Mapbox static image and
projects the geometry through Web Mercator to land on it. The phone got only the
degraded fallback. `MapView`'s own KDoc said "No tiles, no backdrop, no network", and
the ADR-mandated graceful degradation was treated as the finished feature.

The result is a map that works and teaches nothing. On a commute 15 km from the only
bundled circuit there is no centreline at all, so the whole picture is a coloured
squiggle on a dark rectangle. The rider cannot tell which road that is, whether the
trajectory follows it, or where on it a start/finish should go — and placing a
start/finish by touching the map is the primary track-creation path (P6).

## Decision

**The phone fetches and caches a Mapbox satellite image behind the map**, and
everything about it degrades to the previous behaviour.

- **Projection goes through Web Mercator when a backdrop is present, ENU when it is
  not.** `MercatorView` in `:core` holds the centre, zoom and size, and gives both the
  forward projection and its inverse. At 13° north the Mercator scale factor is 1.027,
  so drawing ENU metres straight onto imagery would stretch a 1 km track by about 27 m,
  growing with distance from the centre — the exact signature of a map that is subtly
  and invisibly wrong. The inverse exists because the rider *touches* the picture to
  place a line, and a forward projection without one is a map you can look at but not
  use.
- **Centre and zoom, never a bounding box.** A bbox request is refitted to the image's
  aspect ratio by the server, so the overlay would be drawn for the box we asked for
  instead of the one we got, with nothing to indicate it.
- **Cached to disk on first fetch**, keyed on style, centre to five decimal places,
  zoom and size. A paddock has one bar of signal if it has any, and the map is opened
  between sessions, not before them.
- **The token is compiled in from the gitignored `.mapbox-token`** — the same file
  `tdb map --satellite` reads, so there is one token to manage. It is never passed on a
  command line, never logged, and never written into a cache filename.
- **`INTERNET` is now in the manifest, for this and nothing else.** Capture never
  touches the network and never will: a session is written to local storage and stays
  there (derived rule 4 — no cloud, no accounts). Recording works in flight mode, and
  so does every number in the debrief.
- **Every failure is total and silent.** No token, no signal, HTTP 429, a bitmap that
  decodes to null: all of them leave the map exactly as it was, with a footnote saying
  the backdrop is missing. The geometry, the timing lines and tap-to-place need none
  of it.

## Consequences

- A build with no token is fully supported and is what CI builds. The width ribbon is
  still the map.
- Mapbox's free tier covers 50,000 static image requests a month. Caching means a
  circuit costs one request per framing, so the practical rate is a handful a month.
- `attribution=false` is only lawful because the credit is drawn in the map's footer on
  every frame that uses imagery. If the footer ever stops being drawn, the parameter
  must go with it.
- The registration has a round-trip test and a scale-factor test, but **it has not been
  seen on a phone over a track**. A projection error does not throw; it draws the
  rider's line a confident few metres from where they rode. It is the first row of
  [reviews/phase8-screens.md](../reviews/phase8-screens.md).
