package com.dashieapp.Dashie.halite.smarthome

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** HC 11-11: the two page events the Smart Home refresh loop listens for. The wire names are gated from the JS side too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartHomePageEventsTest {
    private val sent = mutableListOf<String>()

    @After fun reset() { SmartHomePageEvents.sink = null; SmartHomePageEvents.screensaver(false) }

    @Test fun a_stored_login_tells_the_page_at_once() {
        SmartHomePageEvents.sink = { sent += it }
        SmartHomePageEvents.loginsChanged("tplink_push")
        assertEquals(listOf("window.dispatchEvent(new CustomEvent('smart-home-native-event', { detail: {kind:'logins'} }));"), sent)
    }

    @Test fun the_screensaver_is_reported_once_per_change_and_readable_by_a_late_page() {
        SmartHomePageEvents.sink = { sent += it }
        SmartHomePageEvents.screensaver(true); SmartHomePageEvents.screensaver(true)
        assertTrue(SmartHomePageEvents.screensaverActive)
        SmartHomePageEvents.screensaver(false)
        assertFalse(SmartHomePageEvents.screensaverActive)
        assertEquals(2, sent.size)
        assertTrue(sent[0].contains("{kind:'screensaver',active:true}"))
        assertTrue(sent[1].contains("{kind:'screensaver',active:false}"))
    }

    @Test fun no_page_is_a_drop_not_a_throw() {
        SmartHomePageEvents.sink = null
        SmartHomePageEvents.loginsChanged("sibling_pull")   // logs DROP; must not throw
        SmartHomePageEvents.sink = { error("WebView gone") }
        SmartHomePageEvents.loginsChanged("sibling_pull")   // caught, logs DROP
    }
}
