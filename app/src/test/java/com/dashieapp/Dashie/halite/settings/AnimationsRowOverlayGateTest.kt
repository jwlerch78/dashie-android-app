package com.dashieapp.Dashie.halite.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring
import com.dashieapp.Dashie.halite.settings.schema.wiring.ThemeSettingsWiring
import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.dashieapp.Dashie.sidebar.EventThemeHoliday
import com.dashieapp.Dashie.sidebar.EventThemeOccasion
import com.dashieapp.Dashie.sidebar.TodayThemeSnapshot
import com.dashieapp.Dashie.sidebar.TodayThemeStore
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Animations toggle and Animation Level must appear only for a theme family that HAS an
 * animated overlay — not for every family that is not `default`.
 *
 * ── Rule 9, the injection this file was written against ─────────────────────────────────────
 * Restoring `Condition.NotEquals("display.themeFamily", "default")` on either row reds
 * `blueDoesNotOfferAnAnimationsToggle` (and its Animation Level twin), because `blue` is a
 * shipped family with no overlay: the toggle appears and controls nothing, since
 * `interface.themeAnimationsEnabled` gates the theme OVERLAY system alone
 * (js/ui/themes/theme-overlay-applier.js:47). `halloweenStillOffersTheToggle` stays GREEN under
 * that injection — which is the discrimination that matters, because a fix that merely hid the
 * rows everywhere would also make the blue case pass.
 *
 * ⚠️ These assertions walk the REAL schema through the REAL value provider, so they fail if the
 * derived key is unregistered as well as if the condition is wrong. A condition on an
 * unregistered key silently evaluates false (getBoolean returns false for an unknown key) — the
 * row would vanish for EVERY family, including Halloween, and nothing would throw.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnimationsRowOverlayGateTest {

    private lateinit var context: Context
    private lateinit var evaluator: ConditionEvaluator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val schemaCtx = SettingsSchemaWiring.create(context)
        evaluator = ConditionEvaluator(schemaCtx.valueProvider)
        TodayThemeStore.set(TodayThemeSnapshot())
    }

    /** TodayThemeStore is a process-wide object: never leave a painted holiday behind for the next test class. */
    @After
    fun tearDown() = TodayThemeStore.set(TodayThemeSnapshot())

    private fun thanksgiving(painted: Boolean, offToday: Boolean = false) =
        EventThemeHoliday(id = "thanksgiving", family = "thanksgiving", name = "Thanksgiving", color = null,
            offToday = offToday, painted = painted)

    private fun setFamily(family: String) {
        context.getSharedPreferences("dashie_theme_prefs", Context.MODE_PRIVATE)
            .edit().putString("theme_family", family).commit()
    }

    private fun setAnimationsEnabled(enabled: Boolean) {
        context.getSharedPreferences("dashie_theme_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("animations_enabled", enabled).commit()
    }

    /** The live `visibleWhen` off the real schema, by item id. */
    private fun visibleWhenOf(id: String): Condition? {
        val item = DisplayPageSchema.create().sections
            .flatMap { it.items }
            .firstOrNull { it.id == id }
        requireNotNull(item) { "Display schema has no item '$id' — the row was renamed or removed" }
        return when (item) {
            is SchemaItem.Toggle -> item.visibleWhen
            is SchemaItem.Navigation -> item.visibleWhen
            else -> throw AssertionError("item '$id' is a ${item::class.simpleName}, not a row with visibility")
        }
    }

    private fun rowVisible(id: String): Boolean = evaluator.evaluate(visibleWhenOf(id))

    @Test
    fun blueDoesNotOfferAnAnimationsToggle() {
        // The reported defect: a shipped, selectable family with no overlay.
        setFamily("blue")
        setAnimationsEnabled(true)
        assertFalse("blue has no overlay — the Animations toggle controls nothing there",
            rowVisible("animations_enabled"))
        assertFalse("…and Animation Level rides the same fact",
            rowVisible("animation_level"))
    }

    @Test
    fun halloweenStillOffersTheToggle() {
        // The other half of the discrimination: the fix must not hide a row that works.
        setFamily("halloween")
        setAnimationsEnabled(true)
        assertTrue(rowVisible("animations_enabled"))
        assertTrue(rowVisible("animation_level"))
    }

    @Test
    fun defaultStillOffersNothing() {
        setFamily("default")
        setAnimationsEnabled(true)
        assertFalse(rowVisible("animations_enabled"))
        assertFalse(rowVisible("animation_level"))
    }

    /** Every family the native theme picker ships (DisplayPageSchema's theme_family_picker). */
    private fun pickerFamilies(): List<String> {
        // The picker lives on the Theme SUB-SCREEN ("display-theme"), not the page's own sections — search both.
        val page = DisplayPageSchema.create()
        val picker = (page.sections + page.subScreens.values.flatMap { it.sections }).flatMap { it.items }
            .filterIsInstance<SchemaItem.Picker>().firstOrNull { it.id == "theme_family_picker" }
        requireNotNull(picker) { "Display schema has no theme_family_picker — renamed or removed" }
        return picker.options.map { it.value }
    }

    @Test
    fun everyShippedFamilyWithoutAnOverlayHidesTheToggle_andAnUnknownOneDoesToo() {
        // DERIVED from the picker, not listed: marigold/fern/orchid were hard-coded here as "new families" on
        // 2026-09; they are now shipped families, and a hard-coded list would invert the day one gains an overlay
        // (Y, 2026-10-09). The fail direction is a missing toggle for a family with no animations — never a live
        // toggle for a family that has none, which is the bug being fixed.
        val noOverlay = pickerFamilies().filterNot { ThemeSettingsWiring.familyHasOverlay(it) }
        assertTrue("CONTROL: the picker has families without an overlay (blue, default, …)", noOverlay.size >= 2)
        for (family in noOverlay + listOf("", "HALLOWEEN", "no-such-family")) {
            setFamily(family)
            setAnimationsEnabled(true)
            assertFalse("'$family' must not offer the Animations toggle",
                rowVisible("animations_enabled"))
        }
    }

    @Test
    fun everyShippedFamilyWithAnOverlayOffersTheToggle() {
        // The mirror, so the derived split above cannot pass by hiding the row everywhere.
        val withOverlay = pickerFamilies().filter { ThemeSettingsWiring.familyHasOverlay(it) }
        assertTrue("CONTROL: the picker has overlay families", withOverlay.contains("halloween"))
        for (family in withOverlay) {
            setFamily(family)
            setAnimationsEnabled(true)
            assertTrue("'$family' has an overlay — the Animations toggle must show", rowVisible("animations_enabled"))
        }
    }

    @Test
    fun animationLevelStillRequiresTheToggleToBeOn() {
        // The second half of Animation Level's condition is untouched by this change; asserted
        // so a future edit cannot drop it while the overlay half keeps the test green.
        setFamily("halloween")
        setAnimationsEnabled(false)
        assertTrue(rowVisible("animations_enabled"))
        assertFalse(rowVisible("animation_level"))
    }

    @Test
    fun theOverlaySetIsTheOneTheDerivedFlagReads() {
        // Pins the SYMBOL the JS-side gate compares against (referenced here, so a rename fails to compile), so a
        // rename in ThemeSettingsWiring cannot leave lint:theme-overlays checking a symbol nothing uses.
        // ⚠️ NOT the membership: lint:theme-overlays already checks that against the JS registry, and an exhaustive
        // literal here went stale with every family added (it said {halloween, christmas} while the set held 11, and
        // failed someone else's suite run — O, 2026-10-09). What CAN fail here without going stale: every listed
        // family is one the picker actually ships, so a typo'd id is caught and a new family is not.
        val shipped = pickerFamilies().toSet()
        val unknown = ThemeSettingsWiring.FAMILIES_WITH_OVERLAY - shipped
        assertTrue("overlay families the picker does not ship (a typo, or a family dropped from the picker): $unknown",
            unknown.isEmpty())
        assertTrue("CONTROL: the set is not empty", ThemeSettingsWiring.FAMILIES_WITH_OVERLAY.isNotEmpty())
        assertTrue(ThemeSettingsWiring.familyHasOverlay("christmas"))
        assertFalse(ThemeSettingsWiring.familyHasOverlay("blue"))
        assertFalse(ThemeSettingsWiring.familyHasOverlay(null))
    }

    // ── John, 2026-11-20 (Fire TV): the rows vanished under an AUTOMATIC holiday theme ─────────────────────────────
    // A holiday paints render-only (js/ui/themes/holiday-slot.js), so the stored family stays Default/Blue while an
    // animated Thanksgiving overlay runs. Injection: revert the provider to `familyHasOverlay(storedFamily(context))`
    // and `aPaintedHolidayOffersTheRows_overAStoredFamilyWithNone` reds, while the held/off legs stay green.

    @Test
    fun aPaintedHolidayOffersTheRows_overAStoredFamilyWithNone() {
        for (stored in listOf("default", "blue")) {
            setFamily(stored)
            setAnimationsEnabled(true)
            TodayThemeStore.set(TodayThemeSnapshot(holiday = thanksgiving(painted = true)))
            assertTrue("$stored + Thanksgiving painted: the overlay is on screen, so the toggle must show",
                rowVisible("animations_enabled"))
            assertTrue("$stored + Thanksgiving painted: Animation Level too", rowVisible("animation_level"))
        }
    }

    @Test
    fun aPaintedBirthdayOffersTheRows() {
        setFamily("default")
        setAnimationsEnabled(true)
        TodayThemeStore.set(TodayThemeSnapshot(occasion = EventThemeOccasion(family = "birthday-pink", names = listOf("Ada"))))
        assertTrue(rowVisible("animations_enabled"))
    }

    @Test
    fun aHolidayThatIsNotPaintedOffersNothing() {
        // Held under a higher theme, or turned off for today: nothing animated is on screen.
        setFamily("default")
        setAnimationsEnabled(true)
        for (h in listOf(thanksgiving(painted = false), thanksgiving(painted = false, offToday = true))) {
            TodayThemeStore.set(TodayThemeSnapshot(holiday = h))
            assertFalse("not painted (offToday=${h.offToday}): no toggle", rowVisible("animations_enabled"))
        }
    }

    @Test
    fun aPaintedHolidayStillNeedsTheToggleOnForAnimationLevel() {
        setFamily("default")
        setAnimationsEnabled(false)
        TodayThemeStore.set(TodayThemeSnapshot(holiday = thanksgiving(painted = true)))
        assertTrue(rowVisible("animations_enabled"))
        assertFalse(rowVisible("animation_level"))
    }
}
