# 0012 — A backdrop is framed on the track, not on the screen

- **Status:** accepted
- **Date:** 2026-10-30
- **Supersedes:** part of [0011](0011-the-phone-draws-a-satellite-backdrop.md)

## Context

ADR 0011 put a satellite backdrop behind the phone's map and cached it to disk, with
the stated reason that *a paddock has one bar of signal if it has any*.

The cache did not deliver that. The image was requested at the **view's** size, so that
one image pixel would be one view pixel and the overlay could not be resampled into a
slight misregistration. That is exact, and it made the cache key a function of the
phone's screen, the orientation, and the height of the caption above the map — and,
through the session's own bounds, of which session was being looked at.

The consequence is that **no two looks ever ask for the same file.** The imagery for a
circuit cannot be downloaded in advance, because the thing it would be keyed on does
not exist until the session has been ridden. A cache that is always cold at the only
place it was built for is not a cache.

Measured, not reasoned: on 2026-10-30 the phone's `backdrops/` directory existed and was
empty, and the map reported `Unable to resolve host "api.mapbox.com"`. The feature had
never once produced an image on the device.

## Decision

**The backdrop's framing is a pure function of the ground.**

- `BackdropFrame.of(ride, track)` returns the track's own bounds, padded by a quarter of
  its extent, whenever the ride is a ride of that track — at least 90 % of its points
  inside. Otherwise it returns the ride's own bounds.
- `MercatorView.cover(bounds, maxSidePx)` derives the image's zoom **and its width and
  height** from those bounds. Nothing about a screen enters the request.
- The renderer fits the resulting image into whatever rectangle it has, **isotropically**
  — one scale, letterboxed — so an image shaped by the ground lands correctly in a view
  of a different shape.
- `tdb map --satellite` uses the same two functions. It used to fetch 1000x700 by its own
  reckoning, which meant the desktop and the phone framed the same ride differently and
  only one of them could be checked against the ground.

A track's imagery is therefore **one file**, and a new action — *Download track maps* —
fetches it for every track on the phone, at home, over wi-fi.

## Consequences

- The paddock case works, which was the whole point of ADR 0011's cache.
- A rider must download before they leave. The map says so by name when it is offline and
  nothing is cached, rather than reporting a DNS error.
- One image pixel is no longer one view pixel. The isotropic fit means the image is
  scaled, so it can be slightly soft — which costs a little sharpness and costs no
  accuracy, because the geometry goes through the same transform as the picture.
- Two black bands appear when the image's shape and the view's disagree. Accepted: the
  alternative is a scale bar that is right in one direction and wrong in the other, which
  is the kind of error that survives for months.
- A ride that leaves the circuit — the commute home — is framed on itself and fetched
  per session, as before. That case has signal.

## What would change this

A rider who regularly rides two circuits in one session file, or a track whose bounds
genuinely differ between sessions (a rallycross stage). Neither exists yet.
