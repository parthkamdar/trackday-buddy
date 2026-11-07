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

**The 2026-11-06 logs each report out-of-order timestamps** — 5, 1 and 63 backward
steps across the fix channel. All three hold two interleaved providers, and the count
scales with session length, so the interleave is the likely cause rather than a write
fault; per-provider monotonicity has not been checked, because `tdb fixes` does not
emit a provider column. Ingest drops such fixes and reports the count
(`Session.outOfOrderDropped`), so nothing silently believes them.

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

The three road sessions of 2026-11-06 are the first logs a **v3** build wrote, which
means each one holds two location providers recorded at the same instant from the same
receiver. That is what answered [ADR 0014](../../../docs/decisions/0014-record-two-location-providers-at-once.html):
`FUSED_PROVIDER` measures 105 % of what `gps` does and neither is known to be right, so
the fused provider recovers nothing. They are also the counter-case to Aruani — same
phone, 8 m median accuracy, 25 satellites — so whatever collapsed the position engine at
the track did not collapse it on the road.

| File | What it is | Why it is kept |
|---|---|---|
| `road-bangalore-pocket-r1-20261106.tdblog` | 11.6 min, Note 10, trouser pocket, Bangalore roads by day, 1482 fixes over 787 epochs, median accuracy 8 m | First of the three. Clean GNSS at 0.96 Hz per provider. |
| `road-bangalore-pocket-r2-20261106.tdblog` | 9.6 min, same phone, same ride, 983 fixes, median accuracy 8 m, one 22.8 s fix gap | Kept for the gap: the longest single fix dropout in any fixture here, on a session that is otherwise healthy. |
| `road-bangalore-pocket-r3-20261106.tdblog` | 25.3 min, 2907 fixes, median accuracy 8 m, 73.0 km/h top speed | The longest session in the set, and the one the provider comparison is quoted from. Its chord sum is 8.8 % over its Doppler distance, which is what a healthy fix stream looks like; `PathLength`'s KDoc models +31 % for i.i.d. 8 m noise, and that figure is modelled, not measured here. |

The four sessions of **2026-11-07** are the second trackday, and the most informative
data this project holds. They are the first logs of format **v4**, so the first to carry
satellite ephemeris — 474, 641, 160 and 167 navigation messages, and all four report
`Doppler velocity path yes`. They are also the first recorded with the phone in the
**breast pocket**, where it is meant to live. Our app and RaceChrono both recorded on the
Note 10 throughout, and for s3 and s4 a Pixel ran RaceChrono alongside as an independent
reference.

| File | What it is | Why it is kept |
|---|---|---|
| `track-aruani-s1-20261107.tdblog` | 11.9 min, Note 10, breast pocket, 15 median satellites, 12 m median accuracy, 474 nav messages | One gate crossing and no lap. Its 32 % Doppler coverage is the highest of the four, so it is the session the raw-Doppler ratio of 1.039 is measured on. |
| `track-aruani-s2-20261107.tdblog` | 9.6 min, 20 median satellites, 8 m, 641 nav messages, 9.6 valid ADR per epoch | **The corroboration fixture.** Our one clean lap reads 1:04.032 over 858 m; RaceChrono on the same phone read 1:03.92 over 859 m. 0.11 s and one metre apart, and the only external confirmation our lap timing has ever had. It is also the only session here that reports `READY — this session can support TDCP`. |
| `track-aruani-s3-20261107.tdblog` | 8.7 min, 11 median satellites, 16 m, 160 nav messages, 16 fix gaps | A failure with a witness. The Pixel recorded 5 clean laps and 5.500 km over the same minutes; this log yields no lap at all. |
| `track-aruani-s4-20261107.tdblog` | 13.6 min, 11 median satellites, 17.6 m, 167 nav messages, 34 fix gaps, worst 11.76 s | The worst of the four, and the best-witnessed. The Pixel recorded 9 laps of 0.860–0.905 km and 8.836 km total; this log gives two laps, neither clean, and 4.744 km. Any distance or lap work has to face this pair. |

**What these four settle.** The raw measurement channel ran at 1.00 Hz with **zero gaps**
in all four, while the position-fix channel lost up to 34 fixes and opened holes of
11.76 s. The same split appears in the 2026-11-01 sessions, which ran with no second app
at all and whose worst fix outage — 16.02 s — is longer than anything here. The receiver
kept tracking 38–43 satellite measurements every second throughout; what failed was the
vendor's position engine. The Pixel's references for s3 and s4 show the sky was fine.

The Pixel's own numbers live only as screenshots given by Parth, not as files here. Its 9
laps cluster within 45 m of each other at about +9 % over the 809 m centreline, which is
the closest thing to a truth reference this project has.

The three Aruani sessions are the subject of
[17-first-trackday-rca.md](../../../docs/17-first-trackday-rca.html). They are kept
because every change to lap detection and to the trust verdict has to be judged against
them rather than against synthetic laps, which never surprise anyone.

`../reference/` holds RaceChrono's own CSV export of the same three sessions, recorded
on the same phone at the same time. **Each one stops at 121 seconds** — an export
setting nobody noticed — so they are not a lap-time or distance reference. They are
kept for the one thing they do prove: over the window they cover, the two apps' reported
positions differ by a median of 2.5–8.2 m, so both were seeing the same receiver.

None of the five road sessions contains a lap. **No session here has been ridden with the phone
where it is supposed to live**, which is the inside breast pocket of a racing suit — the
three Aruani ones were all recorded from a trouser pocket, and
[17 §F1](../../../docs/17-first-trackday-rca.html) is what that cost.
