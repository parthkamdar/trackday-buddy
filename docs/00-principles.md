# 00 — Binding principles

These six constraints are **binding**. Every other document in this repo is subordinate
to this one. If an earlier document contradicts this, this wins.

---

## P1 — Android only

No iOS, no web, no desktop app. The desktop exists only as a **development tool**
(replay harness, tests) and never as something a rider touches.

*Consequence:* we can depend on Android-specific APIs (`GnssMeasurementsEvent`,
`SensorDirectChannel`, `SystemClock.elapsedRealtimeNanos`) without abstraction layers.
We will not pay the cross-platform tax for a platform we are not shipping.

## P2 — Phone hardware only

Everything must come from a stock Android phone: GNSS, accelerometer, gyroscope,
magnetometer, barometer, microphone, camera. **No external GNSS, no OBD-II, no BLE
sensors, no heart-rate straps, no CAN.**

*Consequence:* the following are deleted from scope, not deferred — external receivers,
OBD channels, tyre temperature, heart rate. The accuracy work in
[03-accuracy-playbook.md](03-accuracy-playbook.md) that depends on a phone's *own* raw
GNSS and IMU stays; everything that needed hardware is gone.

*Note:* a reference receiver may be used **by us, during development**, to validate the
pipeline. It is a test instrument, never a product dependency.

## P3 — Motorcycle track riding only

Circuit riding on tarmac. No cars, no motocross, no rally, no karting-as-karting, no
street mode, no navigation.

*Consequence:* we can bake in motorcycle physics as hard assumptions — single track,
lean-to-turn, non-holonomic lateral constraint, roll angle is a first-class state. A
car-capable app cannot do this. This is an accuracy advantage, not a limitation.

## P4 — Accuracy over quantity

A small number of metrics, each one defensible. Every number we display must have a
known uncertainty and must be **suppressed when we cannot stand behind it**.

*The rule:* if the pipeline cannot assign a confidence to a value, the value does not
ship. A greyed-out "not enough signal quality in Turn 3 this lap" is a better product
than a confident wrong number.

*Consequence:* no metric enters the product without (a) a stated accuracy target, (b) a
test that measures it, and (c) a defined failure/suppression mode. See
[11-engineering.md](11-engineering.md).

## P5 — Beginners and intermediates

The user is someone on their 1st to ~30th trackday. They are still building reference
points, consistency and confidence. They will graduate to real hardware eventually, and
that is a success, not churn.

*Consequence:* the product's job is **teaching, not telemetry**. Forty charts is a
failure. Three things to work on next session is a success. We never prescribe a racing
line, never encourage riding beyond the rider's reference points, and never put
something on screen that invites a glance at speed.

## P6 — Indian tracks, and trivial track creation

Ship with the handful of real Indian circuits. Assume we will never have complete
coverage — go-kart tracks, airstrip days and makeshift venues matter here and change
constantly.

*Consequence:* **adding a track must be easier than looking one up.** The primary path
is "ride a lap, we figure it out". The secondary path is "a mate sends you a file on
WhatsApp". A map editor is the third path, not the first.

---

## Derived rules

These fall straight out of the six above and settle most arguments before they start.

1. **Raw is sacred.** The logger writes raw sensor data and nothing else. All derived
   values are reproducible from raw, forever. (P4)
2. **One implementation of the maths.** The processing core is written once, runs
   on-device and in the desktop replay harness from the same source. No port, no
   reimplementation, no drift between "the research code" and "the app". (P4)
3. **Nothing on track.** There is no live UI. The phone rides in the inside breast
   pocket of the rider's suit — mounts are not allowed at most Indian trackdays — so
   there is nothing to look at and nothing to hear. The app records; the rider looks
   afterwards. This also means the IMU measures the *rider*, never the motorcycle.
   (P5, and [ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md))
4. **No cloud, no account, no social.** All data stays on the device. Sharing is a file
   the rider chooses to send. (P5, and it removes an entire class of work)
5. **Thermal budget is a feature.** An Indian trackday is 35–45 °C in direct sun. A
   phone that throttles or shuts down mid-session has failed completely, regardless of
   how good the maths was. (P1, P6)
6. **Every number carries an uncertainty.** Internally always; in the UI wherever it
   changes what the rider should conclude. (P4)
7. **We do not ship a metric we cannot test.** (P4)

---

## Explicitly out of scope

Deleted, not deferred — do not re-litigate without changing a principle above:

| Not building | Killed by |
|---|---|
| iOS, web, desktop rider app | P1 |
| External GNSS, OBD-II, CAN, BLE sensors, heart rate, tyre temps | P2 |
| Car / kart / motocross / street / navigation modes | P3 |
| Video recording and overlay | P4 (thermal, battery, effort), P5 |
| Engine RPM from audio, gear detection | P4 (unreliable at speed), P5 (not actionable) |
| Slip angle, wheelie detection, suspension inference | P4 (we cannot defend the numbers) |
| Cloud sync, accounts, leaderboards, social feed | P5, derived rule 4 |
| Prescribed "ideal" racing lines | P5 (safety) |
| Live on-screen delta graph, map or traces while riding | P5 (safety), derived rule 3 |
| Any live UI that requires touching the phone mid-session | P5 (safety) |
| **Any live UI at all**, lap board and TTS included | derived rule 3, [ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md) |
| **Mounting the phone on the motorcycle** | not allowed at most Indian trackdays |
| **Lean angle, bike roll rate, trail braking, wheelie detection** | needs motorcycle attitude; the phone is on the rider ([13](13-metrics-feasibility.md)) |

---

## Scope changes

Changing a principle is allowed, but it is an explicit decision with a written record.
Add an ADR under `docs/decisions/` and update this file in the same commit.
