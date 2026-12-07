package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackChecklistTest {

    @Test
    fun `every id is unique, because the ticks are saved against them`() {
        val ids = TrackChecklist.allItems.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate ids: two boxes would tick together")
    }

    @Test
    fun `every line is short enough to read standing up`() {
        for (item in TrackChecklist.allItems) {
            assertTrue(
                item.text.length <= TrackChecklist.MAX_LINE,
                "'${item.text}' is ${item.text.length} chars and will wrap on a phone",
            )
        }
    }

    @Test
    fun `every line is an instruction, not an explanation`() {
        // The reasoning lives in handbook/. A checklist that argues with the rider is a
        // checklist nobody finishes.
        for (item in TrackChecklist.allItems) {
            assertTrue(
                " because " !in item.text && " so that " !in item.text,
                "'${item.text}' explains itself; move the reason to the docs",
            )
        }
    }

    @Test
    fun `the thing that cannot be done at the track is first`() {
        assertEquals("maps", TrackChecklist.sections.first().items.first().id)
    }
}
