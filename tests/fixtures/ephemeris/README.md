# Broadcast navigation fixtures

External broadcast ephemeris, for the **diagnostic** raw-GNSS path only.

## Why this is here and what it is not

No committed session log carries a navigation message. All five session fixtures are log
format v2; `GNSS_NAV_MESSAGE` arrived in v4, so `tdb inspect` says
*"satellite ephemeris NO (log predates v4)"* for every one of them. Without an
ephemeris there is no satellite velocity, and without that the Doppler observation
cannot be inverted (ADR 0018).

A file here closes that gap for the **arithmetic** and for nothing else. It exercises the
orbit model, the satellite velocity, the GPS time recovery and the velocity solve over a
real day's orbits. It does **not** exercise the on-device path, because it skips all of
it: no subframe here is framed, no data-bit inversion is resolved, no issue of data is
matched. The shipped app will use navigation messages the phone itself recorded, and a
number computed from a file in this directory says nothing about whether that works.

`tdb doppler` prints that distinction in its own output whenever `--ephemeris` is used.
It is not a formality.

## BRDC00IGS_R_20263050000_01D_MN.rnx.gz

| | |
|---|---|
| what | IGS combined broadcast ephemeris, RINEX 3.04 navigation, mixed constellations |
| day | 2026 day of year **305** = **2026-11-01**, which is the first day of GPS week **2443** |
| why that day | it is the day of the Aruani Grid sessions (`track-aruani-s1/s2/s3-20261101.tdblog`) |
| source | `https://igs.bkg.bund.de/root_ftp/IGS/BRDC/2026/305/BRDC00IGS_R_20263050000_01D_MN.rnx.gz` |
| fetched | 2026-11-06, and again 2026-11-07 byte for byte identical |
| credentials | **none.** Anonymous HTTP from BKG's open mirror |
| sha256 | `bb6f03656228421f9727ab545d353435b272c357f6e63462a04145079d8317da` |
| size | 1 330 363 bytes gzipped |

### How the day was verified

Three ways, none of them the filename:

1. Every GPS record's epoch line reads `2026 11 01`, and the `GPS Week` field reads
   **2443**. A handful of sets uploaded just before midnight carry 2442, which is
   correct — 2026-11-01 00:00 GPS *is* the week 2443 boundary. `RinexNavTest` asserts
   both, and that 2443 outnumbers 2442 more than twenty to one.
2. The three Aruani sessions' own `GnssClock` records recover GPS week **2443** and
   times of week 6953 / 9299 / 12178 s, which are 07:25 / 08:04 / 08:52 India time.
   Session 2's manifest records that it started at 08:04:40. `GpsTimeTest` asserts this.
3. `GPS 5` appears fourteen times across the day at roughly two-hour intervals, with
   `sqrt(A)` of 5153.59 m^(1/2) — a 26 559 km semi-major axis, which is a GPS orbit.

### Alternatives considered

NASA **CDDIS** carries the same product and requires an Earthdata login, so it was not
used — no account was created and nothing was signed in to. `igs.ensg.ign.fr` timed out.
ESA's `gssc.esa.int` answers anonymously and was not needed once BKG worked.

### Re-fetching

```bash
curl -sS -o tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz "https://igs.bkg.bund.de/root_ftp/IGS/BRDC/2026/305/BRDC00IGS_R_20263050000_01D_MN.rnx.gz" && sha256sum tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz
```

Archives expire. If that URL has gone, the same product is published as
`BRDC00IGS_R_<yyyy><ddd>0000_01D_MN.rnx.gz` by several IGS mirrors, and the checksum
above identifies the exact file.
