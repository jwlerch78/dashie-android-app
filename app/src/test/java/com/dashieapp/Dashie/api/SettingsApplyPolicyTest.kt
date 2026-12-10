package com.dashieapp.Dashie.api

import com.dashieapp.Dashie.api.handlers.SettingsApiHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-100. The point of these is not to check a map literal — it is to make the NEXT unapplied key
 * fail the build instead of waiting for a user to report it.
 *
 * `57c007eb` fixed this defect for two keys at the site of a complaint and left it everywhere else;
 * `keepScreenOn` was the one that got reported next, 14 months later. Nothing in the build noticed
 * either time. These tests are the thing that notices.
 */
class SettingsApplyPolicyTest {

    /** The handler advertises its accepted keys in these two strings; split them the same way. */
    private fun advertisedKeys(): Set<String> =
        (SettingsApiHandler.STRING_KEYS + ", " + SettingsApiHandler.BOOLEAN_KEYS)
            .split(",")
            .flatMap { it.trim().split("/") }   // "hideHeader/hideTabs" advertises two spellings
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    @Test
    fun `every key the API accepts is classified`() {
        val unclassified = advertisedKeys().filterNot { it in SettingsApplyPolicy.classifiedKeys() }
        assertTrue(
            "These keys are accepted by SettingsApiHandler but have no SettingsApplyPolicy entry, " +
                "so the API would answer OK without anyone having decided whether they reach the " +
                "device: $unclassified. Classify them by reading each preference's CONSUMER.",
            unclassified.isEmpty()
        )
    }

    @Test
    fun `nothing is left in NOT_APPLIED`() {
        val stranded = SettingsApplyPolicy.classifiedKeys()
            .filter { SettingsApplyPolicy.classOf(it) == ApplyClass.NOT_APPLIED }
        assertTrue(
            "NOT_APPLIED means live state holds the value and nothing re-applies it — a defect. " +
                "Stranded: $stranded",
            stranded.isEmpty()
        )
    }

    @Test
    fun `the two keys D-100 was filed for apply immediately`() {
        // keepScreenOn is the reported bug (ThatTallGuy21, #11). motionWakeMode was found beside it:
        // it decides the camera foreground-service type, which is a live registration.
        assertEquals(ApplyClass.APPLIES_NOW, SettingsApplyPolicy.classOf("keepScreenOn"))
        assertEquals(ApplyClass.APPLIES_NOW, SettingsApplyPolicy.classOf("motionWakeMode"))
    }

    @Test
    fun `the keys that already worked are not silently reclassified`() {
        // The likeliest regression in filling the seam is breaking one of the five that were
        // already correct — so pin them rather than trusting the change not to touch them.
        listOf("hideSidebar", "hideHeader", "autoBrightness", "textScaling", "rtspEnabled")
            .forEach { assertEquals("$it regressed", ApplyClass.APPLIES_NOW, SettingsApplyPolicy.classOf(it)) }
    }

    @Test
    fun `an unknown key is null, not a default`() {
        // classOf must not invent an answer: null is what makes the handler log a DROP.
        assertEquals(null, SettingsApplyPolicy.classOf("aKeyNobodyHasAddedYet"))
    }
}
