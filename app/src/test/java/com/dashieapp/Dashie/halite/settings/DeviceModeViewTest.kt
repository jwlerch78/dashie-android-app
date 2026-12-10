package com.dashieapp.Dashie.halite.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The native Account row's reading of `window.dashieDeviceMode.read()` (contract row 99).
 *
 * Robolectric only because `org.json` is an Android stub on the JVM classpath; there is no
 * device behaviour here.
 *
 * Rule 9 — each leg shown RED by mutation before being trusted (recorded in A-status s183):
 *  · `eligible` defaulting to TRUE ⇒ `aPayloadWithoutEligibilityIsNotEligible` fails — the
 *    direction that shows a kid-tablet control on a device JS never approved.
 *  · the catch returning a half-built view instead of UNAVAILABLE ⇒ `malformedIsUnavailable`.
 *  · an unknown mode mapping to KID_TABLET ⇒ `anUnknownModeReadsAsFamilyDashboard` — the
 *    direction that would restrict a device on the strength of a parse failure.
 *  · `summary()` returning "Family dashboard" for a pinned-but-missing kid ⇒
 *    `aPinnedKidWhoLeftTheFamilyStillReadsAsAKidTablet`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceModeViewTest {

    private val full = """
        {"eligible":true,"deviceType":"tablet","mode":"kid_tablet","selection":"kid-2",
         "kids":[{"id":"kid-1","name":"Jake"},{"id":"kid-2","name":"Mia"}]}
    """.trimIndent()

    @Test
    fun parsesAFullPayload() {
        val v = DeviceModeView.parse(full)
        assertTrue(v.eligible)
        assertEquals("tablet", v.deviceType)
        assertTrue(v.isKidTablet)
        assertEquals("kid-2", v.selection)
        assertEquals(listOf("kid-1", "kid-2"), v.kids.map { it.id })
        assertEquals("Kid tablet · Mia", v.summary())
    }

    @Test
    fun familyDashboardSummary() {
        val v = DeviceModeView.parse("""{"eligible":true,"mode":"family_dashboard","selection":"all"}""")
        assertFalse(v.isKidTablet)
        assertEquals("Family dashboard", v.summary())
    }

    @Test
    fun allKidsSummary() {
        val v = DeviceModeView.parse("""{"eligible":true,"mode":"kid_tablet","selection":"all"}""")
        assertEquals("Kid tablet · all kids", v.summary())
    }

    /** The device IS a kid tablet; saying "family dashboard" would misdescribe what boots. */
    @Test
    fun aPinnedKidWhoLeftTheFamilyStillReadsAsAKidTablet() {
        val v = DeviceModeView.parse(
            """{"eligible":true,"mode":"kid_tablet","selection":"kid-gone","kids":[]}"""
        )
        assertTrue(v.isKidTablet)
        assertEquals("Kid tablet", v.summary())
    }

    // ── the directions that must fail safe ──

    @Test
    fun aPayloadWithoutEligibilityIsNotEligible() {
        assertFalse(DeviceModeView.parse("""{"mode":"kid_tablet"}""").eligible)
    }

    @Test
    fun malformedIsUnavailable() {
        // Every one of these means "we could not establish the device's state". Rendering a
        // live-looking control from any of them would be a claim nobody made.
        listOf(null, "", "   ", "not json at all", "[1,2,3]").forEach {
            val v = DeviceModeView.parse(it)
            assertFalse("payload <$it> must not be eligible", v.eligible)
        }
    }

    @Test
    fun anUnknownModeReadsAsFamilyDashboard() {
        // Family dashboard is the UNRESTRICTED state. Guessing "kid tablet" from a value we do
        // not understand would restrict a device because a parse went wrong.
        listOf("kiosk", "KID_TABLET", "kid-tablet", "").forEach {
            val v = DeviceModeView.parse("""{"eligible":true,"mode":"$it"}""")
            assertFalse("mode <$it> must not read as a kid tablet", v.isKidTablet)
        }
    }

    @Test
    fun kidsWithoutAnIdAreDropped() {
        val v = DeviceModeView.parse(
            """{"eligible":true,"mode":"kid_tablet","selection":"all",
                "kids":[{"name":"No Id"},{"id":"","name":"Blank"},{"id":"ok","name":"Fine"}]}"""
        )
        // An id-less entry cannot be selected, so offering it would be a dead row.
        assertEquals(listOf("ok"), v.kids.map { it.id })
    }

    @Test
    fun unavailableIsNotEligibleAndNotAKidTablet() {
        assertFalse(DeviceModeView.UNAVAILABLE.eligible)
        assertFalse(DeviceModeView.UNAVAILABLE.isKidTablet)
    }
}
