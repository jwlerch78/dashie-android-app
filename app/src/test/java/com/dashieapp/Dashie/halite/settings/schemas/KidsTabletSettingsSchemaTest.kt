package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearance
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearanceLayouts
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dashie Kids' Tablet settings (KS-STRUCTURE-dashie-kids-tablet-settings.md; John 10-16 "List looks good"). Each row is
 * PICKED from its owner page, so the legs here check that the pick found the row and kept everything but the words.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsTabletSettingsSchemaTest {

    private val src = KidsTabletSettingsSchema.sources()
    private fun build(voiceAvailable: Boolean = false, plus: Boolean = false) =
        KidsTabletSettingsSchema.build(src, voiceAvailable, plus)

    private fun SettingsPageSchema.items() = sections.flatMap { it.items }
    private fun SettingsPageSchema.row(id: String) = items().single { it.id == id }

    // A rename on an owner page would otherwise just shrink this page. Mutation: rename "send_diagnostics" ⇒ red.
    @Test fun `every row is found on the page that owns it`() {
        assertEquals(emptyList<String>(), build().missing)
    }

    // John 10-26: "Settings", with Software update and Delete account moved here from the Parents page.
    @Test fun `the five sections and their rows, in order`() {
        val s = build(voiceAvailable = true).schema
        assertEquals("kids_tablet_settings", s.id)
        assertEquals("Settings", s.title)
        assertEquals(listOf("Bedtime", "Screen", "Voice", "This tablet", "Account"), s.sections.map { it.header })
        assertEquals(
            listOf(
                listOf("Screen sleeps at night", "Sleep at", "Wake at"),
                listOf("Screen off when idle"),
                listOf("Voice on this tablet"),
                listOf("Tablet name", "Software update", "Send diagnostics to Dashie"),
                listOf("Sign out", "Delete account"),
            ),
            s.sections.map { sec -> sec.items.map { it.label } },
        )
        assertEquals(KidsTabletSettingsSchema.FOOTER, s.sections.last().footer)
    }

    // First release (John 11-19: "In settings, hide bedtime and screen sections"): KidsFirstRelease. Hidden by visibleWhen,
    // so the rows stay built (their values keep applying) and nothing else moves. Mutation: drop either visibleWhen ⇒ red.
    @Test fun `first release - Bedtime and Screen are hidden, the other sections are not`() {
        val s = build(voiceAvailable = true).schema
        for (h in listOf("Bedtime", "Screen")) assertEquals(h, Condition.Never, s.sections.single { it.header == h }.visibleWhen)
        for (h in listOf("Voice", "This tablet", "Account")) assertNull(h, s.sections.single { it.header == h }.visibleWhen)
    }

    // IR 10-26 accepted the extra tap on four conditions; (b) and (c) are the two this page could break unnoticed.
    // (b) Account is a VISIBLE section heading - never conditional, never collapsed - and the LAST section.
    // (c) the row reads exactly "Delete account" and goes straight to the existing flow: no confirmation in front of it.
    // Mutations: give Account a visibleWhen, move it above This tablet, rename the row, or route its tap through a
    // dialog ⇒ red.
    @Test fun `IR - Delete account is its own row under a visible Account heading, last, label unchanged`() {
        for (available in listOf(false, true)) {
            val account = build(voiceAvailable = available).schema.sections.last()
            assertEquals("Account", account.header)
            assertNull("the Account heading is never conditional", account.visibleWhen)
            val row = account.items.last() as SchemaItem.Navigation
            assertEquals("Delete account", row.label)
            assertEquals(KidsTabletSettingsSchema.EXT_DELETE_ACCOUNT, row.navigateTo)
            assertNull(row.visibleWhen); assertNull(row.enabledWhen)
        }
        val route = java.io.File("src/main/java/com/dashieapp/Dashie/halite/settings/pages/kidtablet/KidsTabletSettings.kt")
            .readText().lines().single { it.contains("KidsTabletSettingsSchema.EXT_DELETE_ACCOUNT ->") }
        assertEquals("-> { onKidParentAction(KidTabletParentSchema.Action.DELETE_ACCOUNT); true }",
            route.substringAfter("EXT_DELETE_ACCOUNT ").trim())
    }

    // Both moved rows are the Parents page's actions: they reach the SAME dispatch the tiles used (one implementation,
    // so one PIN and one way back). Mutation: route EXT_UPDATE to anything else ⇒ red.
    @Test fun `Software update and Delete account route to the Parents dispatch, nowhere else`() {
        val text = java.io.File("src/main/java/com/dashieapp/Dashie/halite/settings/pages/kidtablet/KidsTabletSettings.kt").readText()
        assertTrue(text.contains("KidsTabletSettingsSchema.EXT_UPDATE -> { onKidParentAction(KidTabletParentSchema.Action.UPDATE); true }"))
        assertTrue(text.contains("KidsTabletSettingsSchema.EXT_DELETE_ACCOUNT -> { onKidParentAction(KidTabletParentSchema.Action.DELETE_ACCOUNT); true }"))
    }

    // O 10-26, condition 4: the update row says what the caller knows, and with no controller it never claims "Up to date".
    // Mutation: default updateLine to "Up to date" ⇒ red.
    @Test fun `the update row shows the caller's line, and cannot-check when there is none`() {
        val row = { b: KidsTabletSettingsSchema.Built -> b.schema.row("software_update") as SchemaItem.Navigation }
        assertEquals("Update ready · 1.2.0", row(KidsTabletSettingsSchema.build(src, false, false, "Update ready · 1.2.0")).displayValue)
        assertEquals(KidsTabletSettingsSchema.UPDATE_UNKNOWN, row(build()).displayValue)
        assertFalse(KidsTabletSettingsSchema.UPDATE_UNKNOWN.contains("Up to date", ignoreCase = true))
        assertEquals(KidsTabletSettingsSchema.EXT_UPDATE, row(build()).navigateTo)
    }

    /** What makes a row the SAME row: everything except its words. An `action:` menu row (D-535) IS its owner's Action. */
    private fun identity(i: SchemaItem): List<Any?> = when (i) {
        is SchemaItem.Toggle -> listOf(i.settingKey, i.onChanged, i.defaultValue)
        is SchemaItem.Picker -> listOf(i.settingKey, i.onChanged)
        is SchemaItem.Navigation -> if (i.navigateTo.startsWith(KidsTabletSettingsSchema.ACTION_PREFIX))
            listOf(i.navigateTo.removePrefix(KidsTabletSettingsSchema.ACTION_PREFIX), false)
        else listOf(i.navigateTo, i.displayValueKey)
        is SchemaItem.Action -> listOf(i.action, i.destructive)
        else -> error("unexpected row type ${i::class.simpleName}")
    }

    // D-535 (O 10-26: DERIVE the kinds, never list them). Every kind this page can draw - read off the built schema in
    // every state - has a kid layout, so no row falls back to the family look. Mutations: put send_diagnostics back as
    // an Action row ⇒ red; add a Slider/TextInput row ⇒ red. Control: the family page this row comes from DOES red.
    @Test fun `every row the Kids page builds has a kid layout`() {
        for (voice in listOf(false, true)) for (plus in listOf(false, true)) {
            val s = build(voiceAvailable = voice, plus = plus).schema
            assertEquals("voice=$voice plus=$plus", emptyList<String>(), SettingsAppearanceLayouts.unstyledRows(SettingsAppearance.KIDS_CARD, s))
        }
        assertTrue(SettingsAppearanceLayouts.unstyledRows(SettingsAppearance.KIDS_CARD, src.performance).any { it.startsWith("send_diagnostics:") })
    }

    // The seam test: the Kids row writes the same key, runs the same callback, hits the same handler as its owner.
    // Mutation: change any settingKey / onChanged / action / navigateTo in KidsTabletSettingsSchema ⇒ red.
    @Test fun `each row keeps its owner's key, callback and target`() {
        val owners = mapOf(
            "sleep_schedule_enabled" to src.sleep, "sleep_time_picker" to src.sleep, "wake_time_picker" to src.sleep,
            "screensaver_timeout" to src.screensaver, "voice_enabled" to src.voiceAi, "device_name" to src.advanced,
            "send_diagnostics" to src.performance, "sign_out" to src.account,
        )
        val page = build(voiceAvailable = true).schema
        // The two rows that are the Parents page's ACTIONS have no owner page (the one stated exception in the schema).
        assertEquals(owners.keys + setOf("software_update", "delete_account"), page.items().map { it.id }.toSet())
        owners.forEach { (id, owner) -> assertEquals(id, identity(owner.row(id)), identity(page.row(id))) }
        assertEquals("sleep.scheduleEnabled", (page.row("sleep_schedule_enabled") as SchemaItem.Toggle).settingKey)
        // screensaver.timeout, NOT sleep.inactivityTimeout (a sleep timeout cannot run beside a bedtime).
        assertEquals("screensaver.timeout", (page.row("screensaver_timeout") as SchemaItem.Picker).settingKey)
        assertEquals("voice.enabled", (page.row("voice_enabled") as SchemaItem.Toggle).settingKey)
        assertEquals("ext:sign_out", (page.row("sign_out") as SchemaItem.Navigation).navigateTo)
    }

    @Test fun `the bedtime switch always shows here, and idle offers Off 1 2 5 10 30 min`() {
        val s = build().schema
        assertNull((s.row("sleep_schedule_enabled") as SchemaItem.Toggle).visibleWhen)
        val idle = s.row("screensaver_timeout") as SchemaItem.Picker
        assertEquals(listOf("0", "60", "120", "300", "600", "1800"), idle.options.map { it.value })
        assertEquals(listOf("Off", "1 min", "2 min", "5 min", "10 min", "30 min"), idle.options.map { it.label })
    }

    // O 10-16: build the row John named, show it only with its reader. Mutation: drop the section's visibleWhen ⇒ red.
    @Test fun `the Voice row exists but stays hidden until the build has a voice entry point`() {
        val hidden = build(voiceAvailable = false).schema.sections.single { it.header == "Voice" }
        assertEquals(Condition.Never, hidden.visibleWhen)
        assertEquals(listOf("voice_enabled"), hidden.items.map { it.id })
        assertNull(build(voiceAvailable = true).schema.sections.single { it.header == "Voice" }.visibleWhen)
    }

    @Test fun `without Plus the voice switch is off-limits and says Plus, with Plus it is enabled`() {
        val noPlus = build(voiceAvailable = true, plus = false).schema.row("voice_enabled") as SchemaItem.Toggle
        assertEquals(Condition.Never, noPlus.enabledWhen)
        assertEquals("Included with Dashie Plus", noPlus.sublabel)
        val plus = build(voiceAvailable = true, plus = true).schema.row("voice_enabled") as SchemaItem.Toggle
        assertNull(plus.enabledWhen)
        assertEquals("Kids can ask Dashie questions out loud", plus.sublabel)
        assertNull("no dynamic sublabel can bring the owner page's wording back", plus.sublabelKey)
    }

    // 🔴 John 10-16: "This is for plus and won't use credits." Mutation: set VOICE_NEEDS_PLUS = "No credits" ⇒ red.
    @Test fun `no word on the page mentions credits, in any state`() {
        val credit = Regex("credit", RegexOption.IGNORE_CASE)
        for (available in listOf(false, true)) for (plus in listOf(false, true)) {
            val s = build(available, plus).schema
            val words = listOf(s.title) + s.sections.flatMap { listOfNotNull(it.header, it.footer) } +
                s.items().flatMap { i ->
                    listOfNotNull(i.label, (i as? SchemaItem.Toggle)?.sublabel, (i as? SchemaItem.Navigation)?.sublabel,
                        (i as? SchemaItem.Picker)?.sublabel) + ((i as? SchemaItem.Picker)?.options?.map { it.label } ?: emptyList())
                }
            words.forEach { assertFalse("available=$available plus=$plus: '$it'", credit.containsMatchIn(it)) }
        }
        assertTrue(credit.containsMatchIn("No credits"))   // positive control: the check CAN fail
    }
}
