package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.ui.ProfileQuality.Verdict
import com.trackdaybuddy.format.DeviceProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

/** The quality rules, over every device profile committed to the repository. */
class ProfileQualityTest {

    private fun fixture(name: String): DeviceProfile {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, "tests/fixtures/sessions/$name")
            if (f.isFile) return DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), f.readText())
            dir = dir.parentFile
        }
        throw AssertionError("fixture $name not found above the working directory")
    }

    @Test
    fun `the two Pixel profiles are good`() {
        assertEquals(Verdict.GOOD, ProfileQuality.assess(fixture("pixel-main-device-profile-20261108.json")))
        assertEquals(Verdict.GOOD, ProfileQuality.assess(fixture("pixel-probe-device-profile-20261108.json")))
    }

    @Test
    fun `the Note 10 profile of 2026-10-28 is good`() {
        assertEquals(Verdict.GOOD, ProfileQuality.assess(fixture("note10-device-profile-20261028.json")))
    }

    @Test
    fun `the Note 10 profiles of 2026-11-08 had a fix and no measurements`() {
        // These are the ones that used to read "present" and produced sessions with zero
        // raw GNSS measurements.
        assertEquals(Verdict.NO_MEASUREMENTS, ProfileQuality.assess(fixture("note10-main-device-profile-20261108.json")))
        assertEquals(Verdict.NO_MEASUREMENTS, ProfileQuality.assess(fixture("note10-probe-device-profile-20261108.json")))
    }

    @Test
    fun `a probe that never got a fix is no fix, whatever else it saw`() {
        val good = fixture("pixel-main-device-profile-20261108.json")
        val noFix = good.copy(gnss = good.gnss.copy(timeToFirstFixSeconds = null))
        assertEquals(Verdict.NO_FIX, ProfileQuality.assess(noFix))
    }
}
