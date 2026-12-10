package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.settings.schemas.DisplayPageSchema
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `navigate_to` used to accept PAGE tags only (SettingsActivity.navigateToPage), so "display-theme" fell to
 * the DROP branch and opened a blank Settings. The header chooser's "Change default theme" needs the Display
 * → Theme SUB-screen; this pins that the deep link names a sub-screen the Display schema really has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsSubScreenLinksTest {

    @Test fun `🔴 display-theme is a Display sub-screen link, and the Display schema has that sub-screen`() {
        assertTrue("display-theme must be routed as a Display sub-screen",
            SettingsSubScreenLinks.DISPLAY_THEME in SettingsSubScreenLinks.DISPLAY)
        assertTrue("the linked id must exist in DisplayPageSchema, or the link opens a titled empty screen",
            DisplayPageSchema.create().subScreens.containsKey(SettingsSubScreenLinks.DISPLAY_THEME))
    }

    @Test fun `CONTROL - a top-level page tag is not a sub-screen link`() {
        assertFalse("display" in SettingsSubScreenLinks.DISPLAY)
    }

    // ── sports-youth-new:<prefixedCalendarId> (the game card's "Add as kids' team", contract row 181) ──

    @Test fun `🔴 the youth-new link carries its calendar, split on the FIRST colon only`() {
        assertEquals("google-club@import.calendar.google.com",
            SettingsSubScreenLinks.youthNewCalendarId("sports-youth-new:google-club@import.calendar.google.com"))
        assertEquals("a calendar id is not ours to constrain - a colon inside it survives",
            "ics:feed:1", SettingsSubScreenLinks.youthNewCalendarId("sports-youth-new:ics:feed:1"))
        assertEquals("", SettingsSubScreenLinks.youthNewCalendarId("sports-youth-new"))
    }

    @Test fun `CONTROL - other ids are not youth-new links, including a near-miss prefix`() {
        assertNull(SettingsSubScreenLinks.youthNewCalendarId("sports"))
        assertNull(SettingsSubScreenLinks.youthNewCalendarId("sports-youth-newer:x"))
        assertNull(SettingsSubScreenLinks.youthNewCalendarId("display-theme"))
    }

    @Test fun `🔴 a youth-new link is gated AS THE SPORTS PAGE - alpha only`() {
        val link = "sports-youth-new:google-club@import.calendar.google.com"
        assertEquals(SettingsPageGate.PAGE_SPORTS, SettingsSubScreenLinks.pageOf(link))
        assertNotNull("non-alpha ⇒ refused, like the page", SettingsPageGate.refusal(link, ""))
        assertNull(SettingsPageGate.refusal(link, FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA))
    }

    @Test fun `canOpen answers the ids JS may pass, and nothing else`() {
        assertTrue(SettingsSubScreenLinks.canOpen(SettingsSubScreenLinks.SPORTS_YOUTH_NEW))
        assertTrue(SettingsSubScreenLinks.canOpen(SettingsSubScreenLinks.DISPLAY_THEME))
        assertFalse(SettingsSubScreenLinks.canOpen("sports-youth-edit"))
    }
}
