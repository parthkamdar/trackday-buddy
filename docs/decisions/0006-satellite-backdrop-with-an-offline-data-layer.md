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
A drawn ribbon gives edges; it does not give recognition. **Google Maps SDK for
Android** is the provider: $0, unlimited, which no other satellite source matches.
Satellite imagery with no provider account essentially does not exist — Esri, Bing and
Mapbox all restrict it, and the genuinely open imagery is ~10 m per pixel, one pixel
wider than a kart track. If you want asphalt, you take an account, and Google's costs
nothing.

**The data layer.** Track geometry, start/finish, sectors, lap timing, every metric and
every export stay on OSM geometry and the rider's own laps. **No value a rider is shown
may be computed from, or blocked by, a tile.** The map view must render and remain
useful with the backdrop switched off, failed, or unreachable — rural Indian circuits
have poor signal with a SIM in the phone, and a map that degrades to the drawn ribbon is
a map that still works.

This split is why the answer changed without the architecture changing. Everything built
so far — `core/map/TrackMap.kt`, `tdb map`, the `.tdbtrack` model — is the data layer and
stands. The backdrop is a presentation choice layered on top, made once, at Phase 8.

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
