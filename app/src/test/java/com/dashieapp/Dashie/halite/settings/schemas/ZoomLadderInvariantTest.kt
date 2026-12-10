package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 163 — John, 2026-09-06: *"Add 60"* to the HA Dashboard Zoom ladder (60 only, not 65).
 *
 * ## Why this is an INVARIANT test and not `assertTrue(options.contains("60"))`
 *
 * "60 is in the list" restates the change. It passes the moment the line is typed, cannot fail for
 * any reason worth knowing, and would be a rule-9 tautology dressed as protection. What can
 * actually go wrong when someone edits a hand-written ladder is a rung that is **unparseable**
 * (`6O`), **out of the range the Custom field advertises** (`600` — the picker's own
 * `customInputPlaceholder` says `10–300`), **duplicated**, or **out of order** — none of which
 * throws, and all of which reach a user as a broken or silently-clamped zoom control.
 *
 * ⚠️ **And the trap this class exists to catch on the NEXT edit, not this one:**
 * `display.dashboardZoom` and `display.widgetZoom` have near-identical ladders a few lines apart.
 * An edit aimed at one that lands on the other changes the wrong product surface, compiles, and
 * fails nothing. So both ladders are asserted here, by their own setting keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZoomLadderInvariantTest {

    /** The range the pickers' own Custom input advertises, and therefore honestly accepts. */
    private val MIN = 10
    private val MAX = 300

    private fun ladderFor(settingKey: String): List<String> {
        val found = mutableListOf<String>()
        fun walk(items: List<SchemaItem>) {
            for (item in items) {
                if (item is SchemaItem.Picker && item.settingKey == settingKey) {
                    found += item.options.filterNot { it.isCustomInput }.map { it.value }
                }
            }
        }
        DisplayPageSchema.create().subScreens.values.forEach { sub ->
            sub.sections.forEach { walk(it.items) }
        }
        return found
    }

    private fun assertLadderIsSane(settingKey: String) {
        val rungs = ladderFor(settingKey)

        // 🔴 The refusal that stops a vacuous green: if the walker stops finding the picker —
        // renamed key, restructured schema, moved sub-screen — every assertion below would pass
        // over an empty list and report protection that is not there.
        assertTrue(
            "found NO rungs for '$settingKey' — the schema walk has stopped matching, so this " +
                "green would mean NOT LOOKED rather than 'the ladder is fine'",
            rungs.size >= 5,
        )

        val parsed = rungs.map { rung ->
            val n = rung.toIntOrNull()
            assertTrue("'$settingKey' rung '$rung' is not an integer — it would reach the picker " +
                "as a dead entry", n != null)
            n!!
        }

        for (n in parsed) {
            assertTrue(
                "'$settingKey' rung $n is outside the $MIN–$MAX range this picker's own Custom " +
                    "field advertises, so selecting it is either clamped or nonsense",
                n in MIN..MAX,
            )
        }

        assertEquals("'$settingKey' has a DUPLICATE rung — two identical entries in one picker",
            parsed.size, parsed.toSet().size)

        assertEquals("'$settingKey' rungs must ascend, or the picker reads as scrambled",
            parsed.sorted(), parsed)
    }

    @Test fun `the HA dashboard zoom ladder is sane`() = assertLadderIsSane("display.dashboardZoom")

    @Test fun `the widget zoom ladder is sane — the neighbour an edit can land on by mistake`() =
        assertLadderIsSane("display.widgetZoom")

    @Test fun `60 sits between 50 and 75 on the DASHBOARD ladder, not the widget one`() {
        // The one leg that is about John's actual request. Asserted positionally rather than by
        // mere presence, and asserted on the OTHER ladder's absence too — because "I added 60"
        // and "I added 60 to the right picker" are different claims and only the second is true
        // of a correct change.
        val dashboard = ladderFor("display.dashboardZoom").mapNotNull { it.toIntOrNull() }
        assertTrue("60 must be on the HA dashboard ladder (row 163)", 60 in dashboard)
        assertEquals("and it must sit between 50 and 75",
            listOf(50, 60, 75),
            dashboard.filter { it in 50..75 })

        assertTrue("60 must NOT have been added to display.widgetZoom — that is a different " +
            "setting and John's word named the HA Dashboard Zoom ladder",
            60 !in ladderFor("display.widgetZoom").mapNotNull { it.toIntOrNull() })
    }
}
