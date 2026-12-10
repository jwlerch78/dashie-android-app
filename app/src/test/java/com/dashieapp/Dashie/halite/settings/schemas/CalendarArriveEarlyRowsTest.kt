package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** Games and practices set separately (John, 2026-11-18); the practice row only where the JS can store it. */
class CalendarArriveEarlyRowsTest {
    private fun cal(game: Int?, practice: Int?, kinds: Boolean) = CalendarInfo(
        prefixedId = "primary-x", rawId = "x", summary = "TBU", backgroundColor = "#000000", isActive = true,
        arriveEarly = game, arriveEarlyPractice = practice, arriveEarlyKinds = kinds, isYouthSports = true
    )

    private fun rows(c: CalendarInfo) = CalendarArriveEarlyRows.section(c).items.map {
        val n = it as SchemaItem.Navigation
        Triple(n.label, n.navigateTo, n.displayValue)
    }

    @Test fun `two rows with their own targets and defaults when the JS stores kinds`() {
        assertEquals(
            listOf(
                Triple("Games", "ext:edit_arrive_early:primary-x", "1 hour"),
                Triple("Practices", "ext:edit_arrive_early_practice:primary-x", "15 min (default)")
            ),
            rows(cal(game = 60, practice = null, kinds = true))
        )
    }

    @Test fun `older JS - ONE row, today's label, no practice row it could not save`() {
        assertEquals(
            listOf(Triple("Arrive early", "ext:edit_arrive_early:primary-x", "30 min (default)")),
            rows(cal(game = null, practice = 15, kinds = false))
        )
    }

    @Test fun `words match the web's minutes-label - 0 is at start time`() {
        assertEquals("At start time", CalendarArriveEarlyRows.label(0, 30))
        assertEquals(listOf("15 min", "1 hour", "1 hr 45 min", "2 hours"), listOf(15, 60, 105, 120).map(CalendarArriveEarlyRows::words))
    }
}
