# Session fixtures

Real recorded rides. Never synthetic — synthetic data lives in `tdb synth` and may not
back an accuracy claim ([00-principles.md](../../../docs/00-principles.html) P4).

**These are plumbing fixtures, not a use case.** Two of them were recorded on public
roads because that was the only real multi-channel data available before the first track
session, and they prove the capture chain end to end: 500 Hz inertial, 1 Hz GNSS, no
dropped records, a write path that had never run. **Road riding is out of scope and
always has been** — [P3](../../../docs/00-principles.html) is "circuit riding on tarmac,
no street mode, no navigation". The app has one Start button and one Stop button, records
only between them, and has no concept of a route, a journey or an arrival. Nothing here
should be read as the beginning of one.

Stored via Git LFS. You need `git-lfs` installed, or these files check out as text
pointers and every test over them fails in a confusing way. See
[dev-setup.md](../../../docs/dev-setup.html).

| File | What it is | Why it is kept |
|---|---|---|
| `road-bangalore-thighbag-20261028.tdblog` | 21.7 min, Note 10, phone in a thigh bag, urban Bangalore at night, 1.5 M records | The primary fixture. First recording with every channel live at once, and the one the ingest, ENU and TDCP work is built against. Close to worst-case multipath, which makes it a hard case rather than a flattering one. |
| `road-bangalore-pocket-20261028.tdblog` | 5.2 min, same phone, same evening, phone in a trouser pocket | Kept for the contrast. The orientation-stability figures in [STATUS](../../../docs/STATUS.html) — 14.5°/s in a pocket against 1.09°/s in a bag — are derived from these two, and a number in a document that cannot be re-derived is just a claim. |
| `note10-device-profile-20261028.json` | capability probe output from the same evening | Both sessions carry this profile in their manifest. Without it the logs are data we cannot interpret. |

| `track-aruani-s1-20261101.tdblog` | 17.4 min at Aruani Grid, Note 10, **trouser** pocket, 1012 fixes, median accuracy 8 m | The first real track session this project has. Its GNSS is the *best* of the three and it is still unusable for gate-based lap timing. |
| `track-aruani-s2-20261101.tdblog` | 17.9 min, same day, 930 fixes, median accuracy 24 m, 13 % fix loss | The failure case. Anything that claims to time laps must either work on this or say plainly that it cannot. |
| `track-aruani-s3-20261101.tdblog` | 15.5 min, same day, 706 fixes, median accuracy 24 m, **24 % fix loss** | The worst of the three, and the one the app should have refused to report at all. |

The three Aruani sessions are the subject of
[17-first-trackday-rca.md](../../../docs/17-first-trackday-rca.html). They are kept
because every change to lap detection and to the trust verdict has to be judged against
them rather than against synthetic laps, which never surprise anyone.

`../reference/` holds RaceChrono's own CSV export of the same three sessions, recorded
on the same phone at the same time. **Each one stops at 121 seconds** — an export
setting nobody noticed — so they are not a lap-time or distance reference. They are
kept for the one thing they do prove: over the window they cover, the two apps' reported
positions differ by a median of 2.5–8.2 m, so both were seeing the same receiver.

The two road sessions contain no laps. **No session here has been ridden with the phone
where it is supposed to live**, which is the inside breast pocket of a racing suit — the
three Aruani ones were all recorded from a trouser pocket, and
[17 §F1](../../../docs/17-first-trackday-rca.html) is what that cost.
