# 0006 — A satellite backdrop, over a data layer that never needs it

Date: 2026-10-29 · Status: accepted · Closes the backdrop question reopened in
[0005](0005-osm-geometry-over-google-maps.md)

## Context

[0005](0005-osm-geometry-over-google-maps.md) declined the Google Maps SDK. Its first
argument was that the capture phone has no SIM and Aruani is 40 km away, so a
tile-backed map would be blank where it was needed.

**That was never a product constraint.** It was one device's property — a spare Galaxy
Note 10 kept for this — generalised into a rule about every rider's phone without
anyone checking. Most riders carry a daily phone with a SIM. Parth may well use his
Pixel 10. Nothing about a trackday requires airplane mode.

And the pocket decision makes using a daily phone *more* reasonable, not less: the phone
is in the rider's suit, not clamped to a vibrating motorcycle, so there is no good reason
to keep a sacrificial handset for it ([ADR 0004](0004-no-live-ui-body-carried-phone.md)).

The constraint removed, what remains of 0005's case against a satellite backdrop is one
argument: a developer billing account and an API key. That is real, and it is not enough
on its own.

## Decision

**The map gets a satellite backdrop. The data layer never depends on it.**

That is one decision in two halves, and the second half is the load-bearing one.

**The backdrop.** A satellite tile layer, because the thing a rider values is their line
on *visible asphalt* — track edges, kerbs, the pit entry, somewhere to recognise.
A drawn ribbon gives edges; it does not give recognition. The provider is chosen in
*Which provider* below: **Esri ArcGIS Location Platform** if its free tier really needs
no payment method, else **Google Maps SDK for Android**, which is $0 and unlimited.
Truly open imagery is ~10 m per pixel, one pixel wider than a kart track, so asphalt
means somebody's account either way — the only question is whose, and whether it wants a
card.

**The data layer.** Track geometry, start/finish, sectors, lap timing, every metric and
every export stay on OSM geometry and the rider's own laps. **No value a rider is shown
may be computed from, or blocked by, a tile.** The map view must render and remain
useful with the backdrop switched off, failed, or unreachable — rural Indian circuits
have poor signal with a SIM in the phone, and a map that degrades to the drawn ribbon is
a map that still works.

This split is why the answer changed without the architecture changing. Everything built
so far — `core/map/TrackMap.kt`, `tdb map`, the `.tdbtrack` model — is the data layer and
stands. The backdrop is a presentation choice layered on top, made once, at Phase 8.

## Which provider

Checked 2026-10-29. **Resolution is the binding constraint, not price.** A kart track is
about 7 m wide, so the imagery has to be sub-metre to show an edge at all. Several free
tiers advertise "satellite" and serve Sentinel-2-derived imagery at ~10 m per pixel,
where one pixel is wider than the track — free, and useless for this.

| Provider | Card to start | Satellite on free | Usable at 7 m? | Commercial use | Android |
|---|---|---|---|---|---|
| **Google Maps SDK** | **yes** | yes | **sub-metre** | allowed | native, best-in-class |
| **Esri ArcGIS Location Platform** | **no** — a payment method is only needed to go *beyond* the free tier | yes, World Imagery basemap | **sub-metre** | check terms | ArcGIS Maps SDK for Kotlin |
| Mapbox | card-free sign-up exists but with trial caps; the full 25k-MAU free tier wants a card | yes | sub-metre | allowed | native |
| MapTiler | no | only "Satellite mediumres 2017" | **no**, ~10 m and nine years stale | **non-commercial only**, logo required | via MapLibre |
| Stadia Maps | no | **none** — satellite starts at the Standard plan | — | **non-commercial only** | via MapLibre |
| OpenFreeMap | no | **none** — vector map data only | — | allowed | via MapLibre |

So the no-card options divide cleanly: the ones with genuinely free satellite do not have
usable resolution, and the ones with usable resolution want a card. With one exception.

**Chosen: Mapbox, with Google Maps SDK as the fallback.** Parth created a Mapbox
account on 2026-10-29 without a payment method, which settles the question the comparison
could not: the card-free path works. Mapbox's own docs note that a card-free account runs
with trial-level caps rather than the full 25k-MAU free tier, so if those caps bite, the
fallback is Google — $0 and unlimited, with the risk analysis below.

Esri ArcGIS Location Platform remains the strongest untried no-card option and is worth
revisiting if Mapbox's caps prove restrictive.

**The Google fallback's card risk is smaller than it looks.** The Maps SDK SKU is $0 with
an unlimited cap — there is no paid band to overrun. Runaway Google Maps bills come from
Places, Geocoding and Directions, none of which this app ever calls. Restrict the key to
*Maps SDK for Android* plus the package name and signing certificate, and there is
nothing billable it can reach.

### What is built against Mapbox so far

`tdb map --satellite` in the replay harness, which is where the approach gets proven
before any Android work. Three decisions in it are worth keeping when the phone's map
view is written:

- **Centre-and-zoom, never a bounding box.** A bbox request is fitted to the image's
  aspect ratio by the server, which may widen the area returned — and the overlay would
  then be drawn for the box we asked for rather than the one we got. The trajectory would
  sit beside the track with nothing indicating anything was wrong.
- **The token never appears in an argument or in the output.** Arguments are visible to
  every process on the machine and land in shell history, so it comes from `MAPBOX_TOKEN`
  or a gitignored `.mapbox-token`. The SVG embeds the image *bytes*, never the request
  URL, because the URL carries the token inside a file whose whole purpose is being
  looked at and sent to people.
- **No token, or a failed request, is not an error.** The map draws from geometry
  instead and says why. That is ADR 0006's rule being enforced rather than stated.

## Consequences

- `:core` and `:format` are untouched and keep their zero-Android rule. The SDK
  dependency, when it lands, is `:app` only.
- `tdb map` keeps drawing SVG from geometry. The desktop harness cannot use an Android
  SDK, so the two renderers share the maths in `:core` and differ only in backdrop — the
  harness has none and does not need one.
- **The track-width ribbon is still worth building**, now as the fallback layer rather
  than the only layer: it is what the map shows with no network, and what the harness
  shows always.
- Billing must be enabled on a Google Cloud project and an API key restricted to the
  app's package and signing certificate. One-time setup, and a thing to document rather
  than discover.
- A tile request tells Google which part of the world is being looked at. That is a real
  if minor dent in [derived rule 4](../00-principles.md), and it is worth naming rather
  than pretending the rule is untouched. No *rider* data — no sessions, laps, traces or
  identity — goes anywhere, and that part of the rule is unchanged and non-negotiable.

## The lesson worth keeping

Both 0005 and this amendment turned on a premise I asserted rather than checked. The
first time it was Google's pricing, which happened to be checkable in five minutes and
turned out to favour the option I was arguing against. The second time it was "the phone
has no SIM", which I never questioned because it was true of the device in front of me.

A constraint that comes from the user's current setup is not automatically a constraint
on the product. **Ask which it is before building an argument on it.**
