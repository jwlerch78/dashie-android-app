package com.dashieapp.Dashie.sidebar.callbacks

import android.app.Activity
import com.dashieapp.Dashie.halite.settings.SettingsSubScreenLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The header chooser's "Change default theme" reaches Settings through the web bridge's own launcher
 * (MainActivity passes `jsBridge.openSettingsPage`), with the Display → Theme sub-screen id — not a page tag,
 * which would stop one tap short on the Display root.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SidebarDeviceControlCallbacksThemeTest {

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun callbacks(openSettingsPage: (String) -> Boolean) = SidebarDeviceControlCallbacks(
        activity = activity,
        deviceControlsProvider = { error("not used") },
        halitePrefsProvider = { null },
        screenControllerProvider = { null },
        dialogHostProvider = { null },
        voiceControllerProvider = { null },
        controlCenterShow = {},
        sidebarRefreshTheme = {},
        webViewProvider = { error("not used") },
        urlHandlerProvider = { null },
        openSettingsPage = openSettingsPage,
        runOnUiThread = { it.run() },
    )

    @Test fun `🔴 opens the Display - Theme sub-screen through the launcher and reports it opened`() {
        val pages = mutableListOf<String>()
        val opened = callbacks { pages += it; true }.openThemeSettings()
        assertEquals(listOf(SettingsSubScreenLinks.DISPLAY_THEME), pages)
        assertTrue(opened)
    }

    @Test fun `🔴 a launcher that throws reports NOT opened, so the chooser can DROP`() {
        assertFalse(callbacks { error("no bridge") }.openThemeSettings())
    }
}
