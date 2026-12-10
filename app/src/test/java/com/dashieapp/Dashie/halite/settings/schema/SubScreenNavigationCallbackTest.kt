package com.dashieapp.Dashie.halite.settings.schema

import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A sub-screen reached by TAPPING A ROW must carry its page's `ext:` handler.
 *
 * ── THE DEFECT (John, 2026-09-30: *"the 'preview a sports team' section isn't working"*) ──────────
 * `handleNavigationClick` built the child sub-screen fragment without passing `navigationCallback`,
 * so the parameter took its `null` default. Every `ext:` row ON a sub-screen then fell through to
 * that method's final `else` and logged "Navigation target not found in schema". Settings → Display
 * → Theme → **Preview a sports team theme** drew, highlighted, took the tap, and did nothing.
 *
 * 🔴 IT HAD ALREADY BEEN FIXED ONCE, ON A DIFFERENT ROUTE. Y found the same shape on 2026-09-17 and
 * wired `createDisplaySubScreenFragment` (the DEEP LINK — the header chooser's "Change default
 * theme"), recording that the two paths "now share one handler so a row added to the schema works
 * from both, or from neither loudly". There were three paths. The third stayed dead for thirteen
 * days *while the row visibly worked on the other route*, which is why nobody caught it by using it.
 *
 * ── WHY THIS TESTS CONSTRUCTION AND NOT A TAP ─────────────────────────────────────────────────────
 * Driving a real tap needs a live `SettingsActivity` (`BaseSettingsFragment.navigateTo` casts the
 * host), i.e. the settings stack, WebView and bridges. The property that broke is narrower than
 * that and is exactly a constructor argument, so it is asserted where it lives. The cost is stated
 * rather than hidden: **this does not prove a tap reaches the handler** — it proves the handler is
 * present to be reached. The tap itself is device-verified, not unit-tested.
 *
 * ⚠️ IDENTITY, NOT NULLABILITY. `assertSame` is deliberate: "the child has SOME handler" would pass
 * on a handler built locally that answers nothing, which is the defect wearing a different hat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubScreenNavigationCallbackTest {

    private fun schema() = SettingsPageSchema(
        id = "page", title = "Page",
        sections = listOf(SettingsSection(items = listOf(
            SchemaItem.Navigation(id = "to_sub", label = "Sub", navigateTo = "page-sub")
        ))),
        subScreens = mapOf("page-sub" to SubScreenSchema(
            title = "Sub", parent = "page",
            sections = listOf(SettingsSection(items = listOf(
                SchemaItem.Navigation(id = "ext_row", label = "Ext", navigateTo = "ext:thing")
            )))
        ))
    )

    private class NoValues : SettingsValueProvider {
        override fun getBoolean(key: String) = false
        override fun getString(key: String): String? = null
        override fun getInt(key: String) = 0
        override fun setBoolean(key: String, value: Boolean) {}
        override fun setString(key: String, value: String) {}
        override fun setInt(key: String, value: Int) {}
    }

    private fun parentWith(callback: ((String) -> Boolean)?) =
        SchemaSettingsFragment.create(
            schemaProvider = { schema() },
            valueProvider = NoValues(),
            callbackRegistry = SettingsCallbackRegistry(),
            navigationCallback = callback
        )

    // ── 🔴 THE DEFECT ────────────────────────────────────────────────────────────────────────────
    @Test
    fun `a sub-screen built by an in-page tap carries the page's ext handler`() {
        val handled = mutableListOf<String>()
        val callback: (String) -> Boolean = { handled.add(it); true }

        val child = parentWith(callback).buildSubScreenFragment("page-sub")

        assertNotNull(
            "THE DEFECT (John, 2026-09-30). The child sub-screen was built with navigationCallback " +
                "= null, so every ext: row on it drew, took the tap, and logged 'Navigation target " +
                "not found in schema'. The theme preview row was dead by this exact route.",
            child.navigationCallbackOrNull()
        )
        assertSame(
            "The child must hold the PAGE'S handler, not one of its own — a locally-built handler " +
                "that answers nothing is the same defect in a different shape.",
            callback, child.navigationCallbackOrNull()
        )

        assertTrue(child.navigationCallbackOrNull()!!.invoke("ext:thing"))
        assertEquals(listOf("ext:thing"), handled)
    }

    // ── 🔴 THE CONTROL: this assertion CAN fail ──────────────────────────────────────────────────
    // Without it, `assertSame` on a handler that is simply always present would look identical to a
    // real pass. A page that genuinely has no handler must still produce a child with none — which
    // also pins that this test reads the propagated value rather than a constant.
    @Test
    fun `a page with no ext handler produces a sub-screen with none`() {
        assertNull(parentWith(null).buildSubScreenFragment("page-sub").navigationCallbackOrNull())
    }

    // ── 🔴 THE COVERAGE IS NOT VACUOUS: the real screen still has rows that need this ────────────
    // If the theme preview rows were moved or deleted, the test above would keep passing while
    // protecting nothing anyone can reach. This fails loudly instead, naming what to re-point.
    @Test
    fun `the Display theme sub-screen really does carry ext rows - so the property above matters`() {
        val theme = DisplayPageSchema.create(
            isHaEnabled = false, isDevFlavor = false, isTv = false,
            showEventTheme = true, previewing = true
        ).subScreens["display-theme"]
        assertNotNull("display-theme sub-screen is gone; re-point this test", theme)

        val extTargets = theme!!.sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>()
            .map { it.navigateTo }
            .filter { it.startsWith("ext:") }

        assertEquals(
            "The theme sub-screen's ext: rows changed. They are the rows the in-page handoff above " +
                "exists for (John's 2026-09-30 report); if they moved, move this coverage with them.",
            listOf("ext:theme_preview_leagues", "ext:theme_preview_stop"), extTargets
        )
    }
}
