package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Test

class RadioTimelineTest {
    @Test
    fun `timeline selects segments at boundaries and wraps`() {
        val segments = listOf(1000L, 2500L, 500L)
        assertEquals(0 to 0L, timelinePosition(segments, 0))
        assertEquals(0 to 999L, timelinePosition(segments, 999))
        assertEquals(1 to 0L, timelinePosition(segments, 1000))
        assertEquals(2 to 499L, timelinePosition(segments, 3999))
        assertEquals(0 to 0L, timelinePosition(segments, 4000))
        assertEquals(2 to 499L, timelinePosition(segments, -1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `timeline rejects nonpositive durations`() {
        timelinePosition(listOf(1000L, 0L), 0)
    }
}
