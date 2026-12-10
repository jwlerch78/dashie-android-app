package com.dashieapp.Dashie.halite.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring
import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Board row 225 — Widget Zoom and Font Size must not be offered on a device that is not showing
 * the widget dashboard.
 *
 * **John, 2026-09-09, verbatim:** *"the font size and widget zoom settings should not be visible
 * on the display settings page in kiosk mode. There are no widgets or font sizes to change with
 * those."*
 *
 * ── Why the gate is `account.showsDashboard` and not "has an account" ───────────────────────
 * He reported it after signing out, which points at `account.isLinked` — and that predicate
 * passes [signedInKioskDeviceHidesBothRows], the case that covers most of the HA fleet. The
 * condition is what is ON SCREEN, not who is signed in. `showsDashboard` is the same predicate
 * `MainUrlHandler.determineInitialUrl:101` uses to choose the URL, so it cannot disagree with
 * what the user is looking at.
 *
 * ── Rule 9, the injection this file was written against ────────────────────────────────────
 * Restore the old gate on either row —
 * `And(NotEquals("display.layoutMode","kiosk"), IsFalse("account.haOnlyDisplay"))` — and
 * [signedOutDeviceHidesBothRows] and [signedInKioskDeviceHidesBothRows] go RED while
 * [signedInWidgetsDeviceShowsBothRows] and [haOnlyDisplayDeviceHidesBothRows] stay GREEN.
 * That discrimination is the point: a "fix" that merely hid the rows everywhere would satisfy
 * the two hiding legs too, and only the visible leg separates it.
 *
 * ⚠️ [signedInWidgetsDeviceShowsBothRows] is not a formality. These assertions walk the REAL
 * schema through the REAL value provider, and **a condition on an unregistered key silently
 * evaluates false** (`getBoolean` returns false for an unknown key) — so forgetting the
 * `registerBoolean("account.showsDashboard")` in `ConnectionSettingsWiring` would hide both rows
 * for EVERY user, and every other leg here would still pass. This is the only one that catches it.
 *
 * ⚠️ [storedValuesSurviveAKioskRoundTrip] guards SCOPE, per John: *"retaining those values is
 * fine."* An absence-only suite passes for the right fix and for a wrong one that clears the
 * prefs on kiosk entry — which is row 212's over-correction shape, the bug that erased
 * theme/layout/screensaver.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetRowsShowsDashboardGateTest {

    private lateinit var context: Context
    private lateinit var evaluator: ConditionEvaluator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val schemaCtx = SettingsSchemaWiring.create(context)
        evaluator = ConditionEvaluator(schemaCtx.valueProvider)
    }

    /** `AccountPreferences` / `DisplayPreferences` both live in `dashie_lite_prefs`. */
    private fun prefs() = context.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)

    private fun setDeviceState(
        linked: Boolean,
        forceKiosk: Boolean = false,
        haOnlyDisplay: Boolean = false,
        layoutMode: String = "widgets"
    ) {
        prefs().edit()
            .putBoolean("dashie_account_linked", linked)
            .putBoolean("force_kiosk_mode", forceKiosk)
            .putBoolean("ha_only_display", haOnlyDisplay)
            .putString("layout_mode", layoutMode)
            .commit()
    }

    /** Resolve a row from the real Display schema by id and report whether it would render. */
    private fun rowIsVisible(id: String): Boolean {
        val item = DisplayPageSchema.create(isHaEnabled = true)
            .sections
            .flatMap { it.items }
            .firstOrNull { itemId(it) == id }
            ?: throw AssertionError(
                "Row '$id' is not in the Display schema at all. If it was renamed, update this " +
                "test — do not delete it; the row-225 gate is what this file exists to hold."
            )
        val condition = item.visibleWhen ?: return true
        return evaluator.evaluate(condition)
    }

    private fun itemId(item: SchemaItem): String = when (item) {
        is SchemaItem.Navigation -> item.id
        is SchemaItem.Toggle -> item.id
        is SchemaItem.Picker -> item.id
        else -> ""
    }

    private fun assertBothRows(visible: Boolean, why: String) {
        assertEquals("$why — widget_zoom", visible, rowIsVisible("widget_zoom"))
        assertEquals("$why — font_size", visible, rowIsVisible("font_size"))
    }

    /**
     * 🔴 The leg that catches an unregistered `account.showsDashboard`. If this fails while the
     * others pass, the condition key is not wired in `ConnectionSettingsWiring`.
     */
    @Test
    fun signedInWidgetsDeviceShowsBothRows() {
        setDeviceState(linked = true)
        assertBothRows(true, "A signed-in device on the widgets dashboard HAS widgets to size")
    }

    /** John's report: he found it after signing out. */
    @Test
    fun signedOutDeviceHidesBothRows() {
        setDeviceState(linked = false)
        assertBothRows(false, "A signed-out device shows the kiosk shell — no widgets to size")
    }

    /**
     * 🎯 John's actual condition, and the case a `hasDashieAccount` gate would have MISSED —
     * most of the HA fleet runs kiosk WITH an account. Note `layoutMode` is left at "widgets":
     * that is the Account→Mode toggle's state (board defect A), and the old gate read it as
     * "not kiosk" and kept both rows on screen.
     */
    @Test
    fun signedInKioskDeviceHidesBothRows() {
        setDeviceState(linked = true, forceKiosk = true, layoutMode = "widgets")
        assertBothRows(false, "A signed-in KIOSK device shows only HA — no widgets to size")
    }

    /** The 2026-08-21 shared-voice-kiosk case must not regress. */
    @Test
    fun haOnlyDisplayDeviceHidesBothRows() {
        setDeviceState(linked = true, haOnlyDisplay = true)
        assertBothRows(false, "A shared-voice / HA-only device has no widgets to size")
    }

    /**
     * ⚠️ SCOPE control, per John: *"retaining those values is fine."* The fix is visibility only.
     * Without this leg the suite passes for a fix that clears `display.*` on kiosk entry — which
     * is exactly row 212's over-correction, the one that erased theme/layout/screensaver.
     */
    @Test
    fun storedValuesSurviveAKioskRoundTrip() {
        setDeviceState(linked = true)
        prefs().edit()
            .putInt("widget_zoom", 130)
            .putInt("widget_font_size", 120)
            .commit()

        setDeviceState(linked = true, forceKiosk = true)
        assertBothRows(false, "kiosk: rows hidden")

        setDeviceState(linked = true, forceKiosk = false)
        assertBothRows(true, "back on the dashboard: rows return")

        assertEquals(
            "Widget Zoom was not retained across a kiosk round-trip. The row-225 fix is " +
            "VISIBILITY ONLY — clearing display.* is row 212's over-correction repeated.",
            130, prefs().getInt("widget_zoom", -1)
        )
        assertEquals(
            "Font Size was not retained across a kiosk round-trip. See above.",
            120, prefs().getInt("widget_font_size", -1)
        )
    }

    /**
     * The gate must not depend on the CLOUD-SYNCED `display.layoutMode`: on a household it
     * carries whatever device wrote last (`device-settings-writer.js:282`), so a gate that reads
     * it is partly asking about some other tablet. Flipping it alone must change nothing.
     */
    @Test
    fun syncedLayoutModeAloneDoesNotDecideTheRows() {
        setDeviceState(linked = true, layoutMode = "kiosk")
        assertBothRows(
            true,
            "layoutMode is synced from another device; THIS device still shows the dashboard, " +
            "so the rows must stay — the gate must read device-local state only"
        )
    }
}
