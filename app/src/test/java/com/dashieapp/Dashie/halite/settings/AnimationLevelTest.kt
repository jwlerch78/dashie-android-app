package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.wiring.AnimationLevel
import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * John, 2026-11-20: "still pictures on TVs". A TV that never chose a level shows Still — the same default the
 * dashboard draws (js/ui/themes/overlay-stills.js#animationLevel) — and a choice always wins.
 * Injection: `if (isTv) "still" else "high"` → `"high"` reds `aTvThatNeverChoseIsStill`.
 */
class AnimationLevelTest {

    @Test
    fun aTvThatNeverChoseIsStill() {
        assertEquals("still", AnimationLevel.resolve(null, isTv = true))
        assertEquals("high", AnimationLevel.resolve(null, isTv = false))
    }

    @Test
    fun aChoiceAlwaysWins_andAnUnknownValueFallsBack() {
        for (v in listOf("still", "low", "high")) {
            assertEquals(v, AnimationLevel.resolve(v, isTv = true))
            assertEquals(v, AnimationLevel.resolve(v, isTv = false))
        }
        assertEquals("high", AnimationLevel.resolve("medium", isTv = false))
        assertEquals("still", AnimationLevel.resolve("", isTv = true))
    }

    @Test
    fun thePickerOffersEveryLevelTheDefaultCanName() {
        val picker = DisplayPageSchema.create().subScreens.getValue("display-animation-level").sections
            .flatMap { it.items }.filterIsInstance<SchemaItem.Picker>().single { it.id == "animation_level_picker" }
        assertEquals(AnimationLevel.VALUES, picker.options.map { it.value })
        assertEquals(listOf("Still", "Low", "High"), picker.options.map { AnimationLevel.label(it.value) })
    }
}
