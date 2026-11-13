package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShareNameTest {

    @Test
    fun `a Pixel session is named for its time, phone, install and build`() {
        assertEquals(
            "tdb_20261108-112319_Google-Pixel-10_k7q2_5a9c1c6-share.tdblog",
            ShareName.forSession(
                onPhoneName = "20261108-112319.tdblog",
                manufacturer = "Google",
                model = "Pixel 10",
                appVersion = "0.1.0-phase0+5a9c1c6-share",
                phoneId = "k7q2",
            ),
        )
    }

    @Test
    fun `a Note 10 session keeps its model number`() {
        assertEquals(
            "tdb_20261107-101500_samsung-SM-N970F_ab23_5a9c1c6.tdblog",
            ShareName.forSession("20261107-101500.tdblog", "samsung", "SM-N970F", "0.1.0-phase0+5a9c1c6", "ab23"),
        )
    }

    @Test
    fun `a dirty build keeps its content hash, because that is what identifies it`() {
        assertEquals(
            "5a9c1c6-dirty.ab12cd34-probe",
            ShareName.build("0.1.0-phase0+5a9c1c6-dirty.ab12cd34-probe"),
        )
    }

    @Test
    fun `two riders with the same phone and the same APK differ by install id`() {
        val a = ShareName.forSession("20261114-080000.tdblog", "Google", "Pixel 10", "0.1.0+abc", "aaaa")
        val b = ShareName.forSession("20261114-080000.tdblog", "Google", "Pixel 10", "0.1.0+abc", "bbbb")
        assertFalse(a == b)
    }

    @Test
    fun `an unreadable manifest says so rather than dropping a field`() {
        val name = ShareName.forSession("20261108-112319.tdblog", null, null, null, "k7q2")
        assertEquals("tdb_20261108-112319_unknown-device_k7q2_unknown-build.tdblog", name)
        assertEquals(5, name.removeSuffix(".tdblog").split('_').size, "every field present")
    }

    @Test
    fun `odd characters never reach the name, and underscore stays a separator`() {
        val name = ShareName.forSession("20261108-112319.tdblog", "Some_Maker!", "Phone (5G) / Pro", "1+x y", "k7q2")
        assertEquals("tdb_20261108-112319_Some-Maker-Phone-5G-Pro_k7q2_x-y.tdblog", name)
        assertEquals(5, name.removeSuffix(".tdblog").split('_').size)
        assertTrue(ShareName.isShareable(name))
    }

    @Test
    fun `a model that starts with its maker does not stutter`() {
        assertEquals("OnePlus-12", ShareName.device("OnePlus", "OnePlus 12"))
    }

    @Test
    fun `a bundle is named for its newest session and says how many it holds`() {
        assertEquals(
            "tdb_20261108-112319_Google-Pixel-10_k7q2_3-sessions.zip",
            ShareName.forBundle("20261108-112319.tdblog", "Google", "Pixel 10", "k7q2", 3),
        )
    }

    @Test
    fun `only names made here are servable`() {
        assertTrue(ShareName.isShareable("tdb_20261108-112319_Google-Pixel-10_k7q2_5a9c1c6.tdblog"))
        assertTrue(ShareName.isShareable("tdb_20261108-112319_Google-Pixel-10_k7q2_3-sessions.zip"))
        assertFalse(ShareName.isShareable("device-profile.json"))
        assertFalse(ShareName.isShareable("20261108-112319.tdblog"), "the on-phone name is not served")
        assertFalse(ShareName.isShareable("tdb_../../x.tdblog"))
        assertFalse(ShareName.isShareable("tdb_a/b.tdblog"))
        assertFalse(ShareName.isShareable("tdb_x.zip.part"))
    }
}
