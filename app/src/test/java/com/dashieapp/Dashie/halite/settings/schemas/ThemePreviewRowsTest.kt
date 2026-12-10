package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings → Display → Theme, the "Sports" preview rows (John, 2026-09-16: a team theme "even when the schedule is
 * not loaded"). Written after the 2026-09-20 device pass, which is what found the defect these legs pin:
 * **"Stop preview" was rendered unconditionally**, offering to stop a preview nobody had started — not what O approved.
 *
 * ⚠️ The device pass ALSO produced a false finding worth recording next to the real one: I reported "the tick never
 * shows" from `checked="false"` in a `uiautomator` dump, and the screenshot of the same moment shows the tick plainly.
 * The attribute belongs to the row's TEXT node and is false whatever the row draws. A property read off the wrong node
 * is not evidence about the node you meant.
 */
class ThemePreviewRowsTest {

    private fun themeItemIds(schema: SettingsPageSchema): List<String> =
        schema.subScreens.getValue("display-theme").sections.flatMap { it.items }.map { it.id }

    @Test fun `alpha, nothing previewed - the preview row is offered and Stop is NOT`() {
        val ids = themeItemIds(DisplayPageSchema.create(showEventTheme = true, previewing = false))
        assertTrue("the way in is missing", ids.contains("theme_preview_team"))
        assertFalse("Stop preview offered with nothing previewed", ids.contains("theme_preview_stop"))
    }

    @Test fun `🔴 alpha, previewing - Stop preview appears`() {
        val ids = themeItemIds(DisplayPageSchema.create(showEventTheme = true, previewing = true))
        assertTrue("Stop preview is missing while a preview is painted", ids.contains("theme_preview_stop"))
        assertTrue(ids.contains("theme_preview_team"))
    }

    @Test fun `🔴 non-alpha - NEITHER row, previewing or not (the preview is not a way around the sports gate)`() {
        for (previewing in listOf(false, true)) {
            val ids = themeItemIds(DisplayPageSchema.create(showEventTheme = false, previewing = previewing))
            assertFalse("a preview row reached a non-alpha account", ids.any { it.startsWith("theme_preview") })
        }
    }

    @Test fun `default - a caller that passes nothing gets no preview rows (unknown ⇒ hidden)`() {
        assertFalse(themeItemIds(DisplayPageSchema.create()).any { it.startsWith("theme_preview") })
    }

    @Test fun `CONTROL - the theme family picker is unaffected by either flag`() {
        for (previewing in listOf(false, true)) {
            assertTrue(themeItemIds(DisplayPageSchema.create(showEventTheme = true, previewing = previewing))
                .contains("theme_family_picker"))
        }
    }

    /**
     * 🔴 THE READ-BACK HAS A CALLER. `loadThemePreviewState` asks the dashboard what is previewed; it shipped on
     * 2026-09-17 with **no caller at all** and nothing noticed — not the compiler (it is `internal` and used by
     * nobody), not the gates, not any suite. A tap on the device found it three days later.
     *
     * ⚠️ THIS IS A SOURCE ASSERTION, NOT A RUNTIME ONE, and it is weaker on purpose: the call goes through
     * `SettingsActivity.webViewProvider` into `evaluateJavascript`, which a JVM unit test cannot drive. So this pins
     * the one property that actually failed — *is it called from the two ways into a Display screen* — and claims
     * nothing about what comes back. The runtime half is the device pass.
     */
    @Test fun `🔴 both Display entry points ask JS what is previewed`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/settings/SettingsFragmentFactory.kt").readText()
        assertTrue("SettingsFragmentFactory.kt not found - fix the path, do not delete the leg", src.isNotEmpty())
        val calls = Regex("refreshThemePreviewStateFromJs\\(\\)").findAll(src).count()
        // One definition + one call from createDisplayFragment + one from createDisplaySubScreenFragment (the deep link).
        assertEquals("a Display entry point stopped asking JS what is previewed", 3, calls)
        assertTrue("the read-back itself is no longer called", src.contains("loadThemePreviewState {"))
    }

    /**
     * The rows are Navigation items carrying `ext:` targets, and those targets are what
     * `SettingsFragmentFactory.displayNavigationCallback()` matches on. A rename on one side and not the other is the
     * "authored but unreached" shape — dead taps, nothing red anywhere else.
     */
    @Test fun `🔴 the preview rows carry the ext targets the Display navigation handles`() {
        val items = DisplayPageSchema.create(showEventTheme = true, previewing = true)
            .subScreens.getValue("display-theme").sections.flatMap { it.items }
            .filter { it.id.startsWith("theme_preview") }
        assertEquals(2, items.size)
        val targets = items.map { (it as com.dashieapp.Dashie.halite.settings.schema.SchemaItem.Navigation).navigateTo }
        assertTrue(targets.contains("ext:theme_preview_leagues"))
        assertTrue(targets.contains("ext:theme_preview_stop"))
    }
}
