package com.dashieapp.Dashie.halite.settings.schemas

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * K3a — the three Advanced-page surfaces John asked to hide are Advanced-only (`7eecb6195`).
 *
 * **John, 2026-10-16, verbatim:** *"I think it should only show when advanced controls are enabled.
 * We should hide that and system launcher + echo cancellation settings"*.
 *
 * ## Why these legs and not "the row has a visibleWhen"
 *
 * The change AND-ed `advancedVisible` onto each site's EXISTING condition rather than replacing it,
 * and **both halves of every AND are a separate way to be wrong**: drop the Advanced half and the
 * rows come back for ordinary families; drop the *other* half and an independent rule dies silently
 * — the TV rule on Open System Launcher and the voice rule on Conversation Mode. So each subject is
 * evaluated in an arm where the OTHER guard is SATISFIED, which is the only way the arm measures the
 * guard it names. (Two guards on one subject otherwise report whichever fires first.)
 *
 * **The control that makes the hiding legs mean something** is [theOptInToggleStaysReachable]: with
 * both Advanced sources off, the section holding the *switch that turns Advanced on* must still be
 * visible. A hardwired hide — the failure a visibility test is most likely to pass vacuously — reds
 * that leg, and it is also the one a user would feel: hiding the way in is worse than the rows.
 *
 * ⚠️ **WHAT THIS FILE DOES NOT CLAIM.** It asserts the SCHEMA evaluated against the REAL value
 * provider (`SettingsSchemaWiring.create`), so it proves the condition keys resolve and the stored
 * preference drives them. It does **not** prove the renderer honours the result, and it says nothing
 * about K3b — the row Open Device Settings strands anyone who turns Advanced on, and the comment at
 * its site says so. **Hiding it from most users is a MITIGATION; do not let this file's green read as
 * K3b closed.**
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdvancedOnlyRowsK3aTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    /**
     * The REAL provider, after the preferences this arm describes are stored. Built per arm because
     * `device.isTv` is captured once at wiring time (`DisplaySettingsWiring:40`).
     *
     * `voice` defaults to ON so the Advanced legs are not silently measuring the voice guard.
     */
    private fun evaluator(ha: Boolean, tabletControls: Boolean, voice: Boolean = true): ConditionEvaluator {
        val prefs = HalitePreferences(context)
        prefs.connection.haEnabled = ha
        prefs.connection.advancedTabletControlsEnabled = tabletControls
        prefs.voice.voiceEnabled = voice
        return ConditionEvaluator(SettingsSchemaWiring.create(context).valueProvider)
    }

    private val schema = AdvancedPageSchema.create()

    private fun section(header: String) =
        schema.sections.firstOrNull { it.header == header }
            ?: error("No section titled \"$header\" — a rename moved this test's subject, not a pass")

    private fun item(id: String) =
        schema.sections.flatMap { it.items }.firstOrNull { it.id == id }
            ?: error("No item with id \"$id\" on the Advanced page — the subject moved, so this is not a pass")

    // ── THE PREMISE, so no leg below can pass because its subject vanished ──────────────────────
    @Test
    fun `the three K3a subjects exist and each carries a condition`() {
        assertNotNull("Conversation Mode section must be conditional", section("Conversation Mode").visibleWhen)
        assertNotNull("go_android_home must be conditional", item("go_android_home").visibleWhen)
        assertNotNull("open_android_settings must be conditional", item("open_android_settings").visibleWhen)
    }

    // ── ARM 1: BOTH Advanced sources false ⇒ all three hidden ───────────────────────────────────
    @Test
    fun `with both advanced sources off, all three K3a surfaces are hidden`() {
        val e = evaluator(ha = false, tabletControls = false)
        assertFalse(
            "Conversation Mode must be hidden for a non-HA family that never enabled Advanced " +
                "Controls (John 2026-10-16: \"echo cancellation settings\")",
            e.evaluate(section("Conversation Mode").visibleWhen)
        )
        assertFalse(
            "Open System Launcher must be hidden (John: \"system launcher\")",
            e.evaluate(item("go_android_home").visibleWhen)
        )
        assertFalse(
            "Open Device Settings must be hidden — this is the stranding mitigation, so a " +
                "regression here puts ordinary families one tap from Android Settings with no way back",
            e.evaluate(item("open_android_settings").visibleWhen)
        )
    }

    /**
     * 🔴 THE CONTROL. Without it, every assertion above is satisfied by hiding the whole page, and a
     * visibility test that cannot fail on over-hiding is not a test of visibility.
     *
     * It is also the user-facing half: with HA off, "Advanced Device Controls" is the section that
     * holds `tablet_controls_enabled` — the switch that turns all of this back on.
     */
    @Test
    fun theOptInToggleStaysReachable() {
        val e = evaluator(ha = false, tabletControls = false)
        assertTrue(
            "CONTROL: the section holding the Advanced opt-in switch must stay visible in the very " +
                "arm where everything else is hidden. If this reds, K3a has hidden the way IN.",
            e.evaluate(section("Advanced Device Controls").visibleWhen)
        )
        assertNotNull(
            "CONTROL: and the switch itself must still be on that section",
            section("Advanced Device Controls").items.firstOrNull { it.id == "tablet_controls_enabled" }
        )
    }

    // ── ARM 2 + 3: EITHER source alone is enough ────────────────────────────────────────────────
    @Test
    fun `home assistant enabled alone reveals all three`() {
        val e = evaluator(ha = true, tabletControls = false)
        assertTrue("HA users get Advanced for free", e.evaluate(section("Conversation Mode").visibleWhen))
        assertTrue(e.evaluate(item("go_android_home").visibleWhen))
        assertTrue(e.evaluate(item("open_android_settings").visibleWhen))
    }

    @Test
    fun `the advanced opt-in alone reveals all three`() {
        val e = evaluator(ha = false, tabletControls = true)
        assertTrue(
            "A non-HA user who turned Advanced Controls on must get the same three surfaces — " +
                "advancedVisible is an OR of the two sources, not HA-only",
            e.evaluate(section("Conversation Mode").visibleWhen)
        )
        assertTrue(e.evaluate(item("go_android_home").visibleWhen))
        assertTrue(e.evaluate(item("open_android_settings").visibleWhen))
    }

    // ── THE OTHER HALF OF THE AND: the independent rules must survive K3a ───────────────────────
    @Test
    fun `the voice rule survives - Conversation Mode stays hidden with Advanced on and voice off`() {
        val e = evaluator(ha = true, tabletControls = true, voice = false)
        assertFalse(
            "K3a AND-ed onto Condition.IsTrue(\"voice.enabled\"); replacing it would offer echo " +
                "cancellation on a device with no voice, which is what the pre-K3a comment at the " +
                "site says the section is for",
            e.evaluate(section("Conversation Mode").visibleWhen)
        )
        assertTrue(
            "CONTROL for that arm: the other two subjects do NOT depend on voice, so they must be " +
                "visible here — otherwise this leg would also pass if Advanced had stopped working",
            e.evaluate(item("open_android_settings").visibleWhen)
        )
    }

    /**
     * The AND shape itself, asserted once. The arms above prove the BEHAVIOUR; this leg names the
     * thing a later edit would quietly delete — `advancedVisible` is an Or of the two sources, so a
     * single-source rewrite (`IsTrue("advanced.tabletControlsEnabled")` alone) would keep every arm
     * above green except the HA-alone one.
     */
    @Test
    fun `open_android_settings is gated by the shared advancedVisible Or, not a retyped condition`() {
        val c = item("open_android_settings").visibleWhen
        assertTrue("expected an Or of the two Advanced sources, found $c", c is Condition.Or)
        val keys = (c as Condition.Or).conditions.filterIsInstance<Condition.IsTrue>().map { it.key }.toSet()
        assertTrue(
            "the two sources are a documented convention (ConnectionSettingsWiring:74) — mirrored " +
                "in Display, Sleep and Preferences > Startup, so a drift here is a drift there: $keys",
            keys == setOf("home_assistant.enabled", "advanced.tabletControlsEnabled")
        )
    }
}

/**
 * K3a's TV arm — the rule that was already there and must not have been replaced.
 *
 * Separate class because `device.isTv` is read from the UI mode at wiring time, so the only honest
 * way to flip it is a television-qualified Robolectric configuration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "television")
class AdvancedOnlyRowsK3aTvArmTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun evaluatorWithAdvancedOn(): ConditionEvaluator {
        val prefs = HalitePreferences(context)
        prefs.connection.haEnabled = true
        prefs.connection.advancedTabletControlsEnabled = true
        prefs.voice.voiceEnabled = true
        return ConditionEvaluator(SettingsSchemaWiring.create(context).valueProvider)
    }

    private fun item(id: String) =
        AdvancedPageSchema.create().sections.flatMap { it.items }.firstOrNull { it.id == id }
            ?: error("No item with id \"$id\" on the Advanced page")

    @Test
    fun `the TV rule is intact - Open System Launcher stays hidden on a TV with Advanced fully on`() {
        val e = evaluatorWithAdvancedOn()
        assertFalse(
            "K3a AND-ed onto Condition.IsFalse(\"device.isTv\"); a TV has no home screen to drop " +
                "to, and that rule predates K3a and is independent of it",
            e.evaluate(item("go_android_home").visibleWhen)
        )
        assertTrue(
            "CONTROL: Open Device Settings has no TV rule, so on the same TV with Advanced on it " +
                "must be VISIBLE. Without this, the leg above would also pass if the television " +
                "qualifier had simply hidden the page.",
            e.evaluate(item("open_android_settings").visibleWhen)
        )
    }

    @Test
    fun `CONTROL the television qualifier really took effect`() {
        val e = evaluatorWithAdvancedOn()
        assertTrue(
            "If device.isTv reads false here the qualifier did not apply and the leg above is a " +
                "non-answer: it would be measuring the non-TV arm twice.",
            e.evaluate(Condition.IsTrue("device.isTv"))
        )
    }
}
