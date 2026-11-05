package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The rule that the three Aruani sessions broke.
 *
 * All three say "In pants pocket" because a text field was pre-filled from the last
 * answer and nobody retyped it, so what the phone was actually doing on 2026-11-01 is
 * now unknowable (docs/17-first-trackday-rca.html §1, item A5). These tests exist so that
 * pre-fill cannot come back by accident.
 */
class MountChoiceTest {

    @Test
    fun `a session starts with no answer and cannot be recorded`() {
        val fresh = MountChoice.unanswered()

        assertNull(MountChoice.mountNote(fresh), "a fresh session must have no mount note")
        assertFalse(
            MountChoice.canStartCapture(fresh),
            "recording an unanswered session is what produced three unusable fixtures",
        )
        assertNotNull(
            MountChoice.whyBlocked(fresh),
            "a disabled Record button with no stated reason is just a broken button",
        )
    }

    @Test
    fun `nothing is carried over from the last session`() {
        // The rider answers, records, comes in, and taps Record for the next session.
        val answered = MountChoice.Selection(index = 0)
        assertTrue(MountChoice.canStartCapture(answered))

        val next = MountChoice.afterCaptureStarted()

        assertNull(
            MountChoice.mountNote(next),
            "the second session of a paddock day inherited the first one's answer",
        )
        assertFalse(MountChoice.canStartCapture(next))
        assertEquals(MountChoice.NOTHING_PICKED, next.index)
        assertEquals("", next.freeText, "free text must not survive either")
    }

    @Test
    fun `the free-text answer must actually be typed`() {
        // Picking "Something else…" and leaving the box empty is still no answer. It
        // is the most likely way to get a blank mount note past the gate.
        val other = MountChoice.Selection(index = MountChoice.OTHER_INDEX)
        assertFalse(MountChoice.canStartCapture(other))
        assertNull(MountChoice.mountNote(other))

        // Whitespace is not an answer either.
        assertFalse(
            MountChoice.canStartCapture(other.copy(freeText = "   \t ")),
            "whitespace would reach the manifest as an empty mount note",
        )

        val typed = other.copy(freeText = "  jacket inside pocket  ")
        assertEquals("jacket inside pocket", MountChoice.mountNote(typed))
        assertTrue(MountChoice.canStartCapture(typed))
    }

    @Test
    fun `the two reasons it is blocked are different`() {
        // "Pick one" told to someone who already has is how a hint gets ignored.
        val nothing = MountChoice.unanswered()
        val otherEmpty = MountChoice.Selection(index = MountChoice.OTHER_INDEX)
        assertFalse(
            MountChoice.whyBlocked(nothing) == MountChoice.whyBlocked(otherEmpty),
            "both states say the same thing, so one of them says the wrong thing",
        )
        assertNull(MountChoice.whyBlocked(MountChoice.Selection(index = 1)))
    }

    @Test
    fun `every preset answers the question, and none collides with other`() {
        assertTrue(MountChoice.PRESETS.isNotEmpty())
        MountChoice.PRESETS.forEachIndexed { index, preset ->
            val note = MountChoice.mountNote(MountChoice.Selection(index = index))
            assertEquals(preset.note, note, "preset ${preset.label} at $index")
            assertTrue(note!!.isNotBlank(), "a preset that records a blank note is worse than none")
        }

        val notes = MountChoice.PRESETS.map { it.note }
        assertEquals(notes.size, notes.toSet().size, "two presets write the same mount note")

        assertFalse(
            MountChoice.OTHER_INDEX in MountChoice.PRESETS.indices,
            "the free-text index shadows a preset",
        )
        assertFalse(
            MountChoice.NOTHING_PICKED in MountChoice.PRESETS.indices,
            "unanswered is indistinguishable from a real choice",
        )
        assertFalse(MountChoice.NOTHING_PICKED == MountChoice.OTHER_INDEX)
    }

    @Test
    fun `the presets are the placements we have actually recorded`() {
        // Not a guess at what someone might do: these are the mounts named in
        // tests/fixtures/sessions/README.md, docs/13 §1 and docs/03 §12. If a preset
        // appears that no fixture or document uses, it is an invented fact about how
        // the phone gets carried.
        assertEquals(
            listOf("breast pocket", "trouser pocket", "thigh bag", "tank bag"),
            MountChoice.PRESETS.map { it.note },
        )
    }

    /**
     * The one thing [MountChoice] cannot promise by itself.
     *
     * Everything above proves the state machine never carries an answer over. What it
     * cannot prove is that the screen does not reach around it and restore one — which
     * is precisely the bug, and it was four lines of `SharedPreferences`. A pure unit
     * test cannot construct an `Activity`, so this reads the source instead. It is a
     * guard of the same kind as `checkNoAndroidAll`: cheap, and it fails on the commit
     * that reintroduces the thing rather than on the trackday after it.
     */
    @Test
    fun `the Record screen has no way to remember an answer`() {
        val source = mainActivitySource()
        val lines = source.lines()

        for (forbidden in listOf("SharedPreferences", "getSharedPreferences", "mountNote\"")) {
            val hits = lines.withIndex().filter { forbidden in it.value }
            assertTrue(
                hits.isEmpty(),
                "MainActivity mentions `$forbidden` at " +
                    hits.joinToString { "line ${it.index + 1}" } +
                    ". The mount answer must not be persisted or restored: that is how " +
                    "all three Aruani sessions came to claim the wrong placement.",
            )
        }

        // A pre-fill does not need a preference — setText on the free-text field with
        // anything but an empty string would do it too.
        val prefills = lines.withIndex().filter {
            Regex("""mountField\.setText\((?!"")""").containsMatchIn(it.value)
        }
        assertTrue(
            prefills.isEmpty(),
            "the mount field is pre-filled at " +
                prefills.joinToString { "line ${it.index + 1}: ${it.value.trim()}" },
        )
    }

    private fun mainActivitySource(): String {
        val relative = "app/src/main/kotlin/com/trackdaybuddy/app/MainActivity.kt"
        var dir: java.io.File? = java.io.File("").absoluteFile
        while (dir != null) {
            val candidate = java.io.File(dir, relative)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        throw AssertionError(
            "could not find $relative from ${java.io.File("").absolutePath} — this " +
                "guard has stopped guarding anything",
        )
    }

    @Test
    fun `an index from nowhere is treated as unanswered, not guessed`() {
        for (bogus in listOf(-9, MountChoice.OTHER_INDEX + 1, 99)) {
            assertNull(
                MountChoice.mountNote(MountChoice.Selection(index = bogus)),
                "index $bogus produced a mount note",
            )
        }
    }
}
