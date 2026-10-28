# 0005 — OpenStreetMap geometry over the Google Maps SDK

Date: 2026-10-29 · Status: **partly superseded** by
[0006](0006-satellite-backdrop-with-an-offline-data-layer.md).

The **data** decision below stands and is still binding: geometry, timing and sectors
come from OSM and the rider's own laps, and never from a tile provider. The **backdrop**
decision does not — 0006 reverses it, because this ADR's first argument rested on a
premise that was never checked. Kept in full rather than rewritten, since how the
reasoning failed is the useful part.

## Context

[10 §2.6](../10-product-spec.md) makes a map view a v1 requirement: see the track, see
your own trajectory on it, place the start/finish and sector markers by hand. The
question was which map to build it on.

**The Google Maps SDK for Android really is free, and unlimited.** This was checked
rather than assumed, because it sounds too good and because Google restructured its
pricing in March 2025. The `Maps SDK` SKU sits in the Essentials tier with an
**unlimited** free cap and no price in any band. The 10,000-calls-per-month free tier
that replaced the old $200 credit applies to *Dynamic Maps* — the web JavaScript API —
not to the mobile SDK. Drawing our own polylines over it costs nothing either, because
our trajectory is our own data. We need no Geocoding, Places or Directions API, which is
where the money actually is.

So cost is not the reason to decline, and any argument that leans on cost is wrong.

## Decision

**Track outlines come from OpenStreetMap geometry and the rider's own laps. No Google
Maps SDK, and no tile library at all in v1.**

Three reasons, in the order they matter.

**1. The phone has no SIM, and the track is 40 km away.** Google's terms prohibit
prefetching, caching or storing map content except for narrow temporary
performance-caching, and the Map Tiles policy lists offline use as a non-permitted use.
So a Google-backed map is blank exactly where it is needed: in the paddock at Aruani,
deciding whether a start/finish line sits where it should. OSM geometry is a few hundred
coordinates in a `.tdbtrack` file — it works with no network, forever, and it does not
expire.

**2. A billing account is required even at zero cost.** Google's own FAQ and the Maps
SDK billing page both say billing must be enabled on the project and every request must
carry an API key. That means a card on file against usage-based billing for a service
that is free *today*, plus a key to manage, restrict and ship inside an APK, plus the
same setup repeated by anyone else who ever builds this. It also sits badly against
[derived rule 4](../00-principles.md) — no cloud, no account.

**3. What Google would actually add is satellite imagery, and we need it less than
expected.** Vector geometry is the part we need, and OSM has it: checked on 2026-10-29,
Aruani Grid is `highway=raceway, sport=karting`, an 812 m closed loop of 65 nodes at 9 m
median spacing. The hardest case we could have picked — an Indian kart track nobody
would expect to be mapped — already is. For venues OSM lacks, the primary path is
learn-from-a-ride anyway (P6), and a rider's own averaged laps describe the racing
surface better than an overhead photograph does.

## What we give up, honestly

**Satellite imagery is genuinely better for a first visit.** An outline is an abstract
line; a photograph shows kerbs, the pit entry, the painted start/finish, and a rider can
point at it and say "there". Placing a line on a venue you have never ridden is the one
task where Google would plainly win, and pretending otherwise would be dishonest.

Two things reduce that to a small loss. The task happens once per venue. And after a
single session the rider's own trajectory is drawn on the map, which shows exactly where
they rode — better context than a photograph, because it is the actual racing line and
not a satellite pass from three years ago.

Where a rider wants a photographic backdrop anyway, §2.6 already allows a **local,
user-supplied georeferenced image**. We render it; we never bundle or share it. That
covers the gap without a billing account, an API key or a network dependency.

## What "offline" actually costs us

Worth stating plainly, because "offline map data" sounds like a tile pack and is not
one. **We bundle track geometry, not maps.** Aruani's OSM raceway is 86 coordinate
pairs — about 8 KB as `TrackPoint` JSON, against a 3.7 MB debug APK. Five bundled tracks
is roughly 40 KB. There is no tile cache, no download step, no storage management and
nothing that expires.

The OSM query happens **once per track, at import time, on a desktop** — not from the
app at runtime. So the app has no OSM dependency at all, no network path to OSM, and
nothing to fail in a paddock. A track is a file; the app ships with a few and gains more
by riding or by WhatsApp.

## The licence obligation, and where it lives

OSM data is ODbL, and the obligation attaches to the **data**, not to our code.

- The **map view** renders geometry, which makes it a *Produced Work*: it needs
  attribution, and it does not force any licence on the app.
- A **`.tdbtrack` holding OSM-derived coordinates** is best treated as a *Derivative
  Database*: shared publicly, it stays ODbL and carries attribution.

A licence obligation travels with the file, and a `.tdbtrack` sent over WhatsApp arrives
with none of our code or documentation attached — so the credit has to be *inside it*.
`TrackDefinition` therefore gains an `attribution` field, required whenever `source` is
`OPENSTREETMAP`, and enforced in the constructor rather than left to a convention
someone forgets.

**The obligation fades per track.** OSM geometry is a bootstrap. Once a centreline is
re-averaged from the rider's own laps — the primary path (P6), and better data, because
it describes the racing surface rather than an overhead trace of it — the track is no
longer OSM-derived, `source` becomes `LEARNED_FROM_RIDING`, and the attribution empties.
The rider's own laps owe nobody anything.

## Revisit when

- A venue we actually ride turns out to be missing from OSM **and** placing a
  start/finish line from the rider's own trace proves hard in practice. Both conditions,
  not either.
- A slippy background for context is genuinely wanted. The free options are then
  **osmdroid** (Apache 2.0, raster) or **MapLibre Native** (BSD-2, vector) with
  **OpenFreeMap** tiles — no key, no view limit, self-hostable — which keeps the no-account
  property that the Google SDK cannot.

## Consequences

- `:core` draws geometry. There is no map SDK dependency, on either side of the
  `:core`/`:app` line, and `:app` keeps `:core` as its only dependency for longer.
- A `.tdbtrack` stays self-contained and shareable over WhatsApp with no key, no
  attribution burden beyond OSM's ODbL, and no expiry.
- The map works in airplane mode, which is how the phone will often be at a trackday.
- An `import-osm` path is worth building: pull a venue's `highway=raceway` way and write
  a `.tdbtrack` with its centreline filled in, so a track has an outline before it has
  ever been ridden.

---

## Amendment: the backdrop is reopened

Added the same day, after seeing a real RaceChrono session at Aruani Grid.

Two of the three reasons above were weaker than I wrote them.

**Reason 1, offline, barely applies to the map view.** The map is a *post-session* tool
([ADR 0004](0004-no-live-ui-body-carried-phone.md) — nothing happens on track), and the
rider expects to look at it at home, on wifi. I used "the phone has no SIM and Aruani is
40 km away" as the decisive argument, but nothing has to be rendered at the track. The
argument holds only for the one task that *is* done trackside — nudging a start/finish
line in the paddock — and that is a narrow case, not a decisive one.

**Reason 3, "satellite matters less", is simply wrong.** Shown what RaceChrono produces,
the thing the rider values is exactly the satellite backdrop: the trajectory sitting on
*visible asphalt*, so you can see the track edges and where you were within them. Our
own objection to the flag clutter is about RaceChrono's markers, not its map. An
outline is an abstract line; a photograph shows the surface you actually rode.

**Reason 2, the billing account, stands unchanged.** It is still a card on file for a
service that is free today, still an API key in an APK, and still against derived rule 4.

### What the amendment changes

**The data layer does not move.** Track geometry, start/finish, sectors, lap timing and
every metric stay on OSM geometry and the rider's own laps: offline, keyless, free,
shareable. **Timing must never depend on a tile provider** — that is the part of this
ADR worth keeping, and it is not a close call.

**The backdrop becomes a separate, optional layer**, and the map view must render
correctly without it. Three ways to fill it, in increasing cost:

1. **Track-width ribbon from the geometry we already have.** The OSM centreline stroked
   at the track's width gives a surface, not a hairline, with the trajectory inside it.
   Free, offline, no key, works everywhere. Width comes from an OSM `width` tag where
   present (Aruani has none), else a per-track value, else the envelope of the rider's
   own laps — which is measured rather than assumed, and arguably more useful, since it
   shows how much of the track they actually use.
2. **A user-supplied georeferenced image**, as already allowed in [10 §2.6](../10-product-spec.md).
3. **A satellite tile layer**, if 1 and 2 prove insufficient in practice. If so, the
   provider is chosen then, on what it costs in setup and dependency — and the app still
   has to work with the layer switched off.

### Still open

Whether the ribbon is enough. It is cheap, so it gets built first and judged against a
real Aruani session rather than argued about. If a rider cannot tell where the track
edge is, that is the evidence for layer 3.
