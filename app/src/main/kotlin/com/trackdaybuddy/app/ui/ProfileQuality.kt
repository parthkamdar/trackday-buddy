package com.trackdaybuddy.app.ui

import com.trackdaybuddy.format.DeviceProfile

/**
 * Whether a device profile is worth trusting, from facts in it that cannot be argued with.
 *
 * Until 2026-11-13 the only test anywhere was "the file exists and is not empty". The
 * committed `note10-main-device-profile-20261108.json` passes that and is useless: a
 * position fix in 0.65 s, then `satellitesSeen = 0`, an observation window of 0.0 s and
 * no measurement rate — the probe's own notes say "Raw GNSS registered but produced
 * nothing in 0s". Both Note 10 sessions recorded under it hold zero raw GNSS
 * measurements. A friend who runs the check indoors would see the same green tick and
 * hand back a day of data nobody could tell apart from a receiver fault.
 *
 * **Only two rules, both unambiguous**, because a threshold nobody can justify is a
 * number nobody checked:
 *
 *  - [Verdict.NO_FIX]: `timeToFirstFixSeconds == null`. The probe never got a position,
 *    so every rate in the profile is unmeasured (the probe's KDoc says exactly this).
 *  - [Verdict.NO_MEASUREMENTS]: a fix, but `satellitesSeen == 0` or no measurement rate.
 *    The probe counts satellites from the raw measurement callback, so zero means that
 *    channel delivered nothing at all. Indoors is one cause; a phone whose raw channel is
 *    off is another — the same Note 10 gave 47 satellites at 1.0 Hz on 2026-10-28 and
 *    none on 2026-11-08. Which one it is cannot be told from the profile, so the advice is
 *    "again, outside", and if it says the same outdoors that is itself the answer.
 *
 * Nothing subtler — not a satellite count floor, not a minimum rate, not a window
 * length. The three good profiles (two Pixel, one Note 10) sit at 43–47 satellites and
 * 29–30 s windows, and the two bad ones at exactly zero; anything between would be invented.
 * Pinned in `ProfileQualityTest` over every committed profile.
 */
internal object ProfileQuality {

    enum class Verdict { GOOD, NO_FIX, NO_MEASUREMENTS }

    fun assess(profile: DeviceProfile): Verdict {
        val g = profile.gnss
        return when {
            g.timeToFirstFixSeconds == null -> Verdict.NO_FIX
            g.satellitesSeen == 0 || g.measuredMeasurementRateHz == null -> Verdict.NO_MEASUREMENTS
            else -> Verdict.GOOD
        }
    }
}
