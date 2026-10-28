# Session fixtures

Real recorded rides. Never synthetic — synthetic data lives in `tdb synth` and may not
back an accuracy claim ([00-principles.md](../../../docs/00-principles.md) P4).

**These are plumbing fixtures, not a use case.** Two of them were recorded on public
roads because that was the only real multi-channel data available before the first track
session, and they prove the capture chain end to end: 500 Hz inertial, 1 Hz GNSS, no
dropped records, a write path that had never run. **Road riding is out of scope and
always has been** — [P3](../../../docs/00-principles.md) is "circuit riding on tarmac,
no street mode, no navigation". The app has one Start button and one Stop button, records
only between them, and has no concept of a route, a journey or an arrival. Nothing here
should be read as the beginning of one.

Stored via Git LFS. You need `git-lfs` installed, or these files check out as text
pointers and every test over them fails in a confusing way. See
[dev-setup.md](../../../docs/dev-setup.md).

| File | What it is | Why it is kept |
|---|---|---|
| `road-bangalore-thighbag-20261028.tdblog` | 21.7 min, Note 10, phone in a thigh bag, urban Bangalore at night, 1.5 M records | The primary fixture. First recording with every channel live at once, and the one the ingest, ENU and TDCP work is built against. Close to worst-case multipath, which makes it a hard case rather than a flattering one. |
| `road-bangalore-pocket-20261028.tdblog` | 5.2 min, same phone, same evening, phone in a trouser pocket | Kept for the contrast. The orientation-stability figures in [STATUS](../../../docs/STATUS.md) — 14.5°/s in a pocket against 1.09°/s in a bag — are derived from these two, and a number in a document that cannot be re-derived is just a claim. |
| `note10-device-profile-20261028.json` | capability probe output from the same evening | Both sessions carry this profile in their manifest. Without it the logs are data we cannot interpret. |

Neither session contains laps — they are road rides. Lap detection cannot be validated
against them; that needs Aruani Grid with RaceChrono recording alongside.

**No session here has been ridden with the phone where it will actually live**, which is
the inside breast pocket of a racing suit.
