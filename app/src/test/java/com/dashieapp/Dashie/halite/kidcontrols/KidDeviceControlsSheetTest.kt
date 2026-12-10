package com.dashieapp.Dashie.halite.kidcontrols

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The kid's Brightness & volume screen (John 10-15), contracts row 217 `DashieNative.openKidControls()`: the scale
 * matches the sidebar popouts, the delegate drives the SAME DeviceControlsCoordinator calls as the sidebar's
 * callbacks, and both ends of the seam exist under these names.
 */
class KidDeviceControlsSheetTest {

    @Test fun `brightness step is the popout's own 0-10 conversion`() {
        assertEquals(listOf(0, 0, 4, 10, 10, 0), listOf(0, 9, 45, 100, 140, -5).map(KidDeviceControlsSheet::step))
    }

    private fun src(rel: String) = File("src/main/java/com/dashieapp/Dashie/$rel").also {
        assertTrue("run from the app module: ${it.absolutePath}", it.exists())
    }.readText()

    // Mutation: point the delegate at another setter (or a private copy of the brightness math) => red.
    @Test fun `the screen drives the same device calls as the sidebar sliders`() {
        val sidebar = src("sidebar/callbacks/SidebarDeviceControlCallbacks.kt")
        val kid = src("webview/delegates/JsBridgeKidControlsDelegate.kt")
        listOf("brightnessManager.setBrightnessPercent(", "brightnessManager.canWriteSettings()", "getBrightnessPercent()", ".setVolume(", ".getVolume()")
            .forEach { call ->
                assertTrue("sidebar uses $call", sidebar.contains(call))
                assertTrue("kid screen uses $call", kid.contains(call))
            }
    }

    // Row 217 RETIRED 2026-10-20 (KS U9; John dropped Brightness & volume from Kids, Weather took the tile). The JS end
    // is gone from kid-menu.js; the bridge method STAYS in app/src/main (family bridge surface - removing an
    // @JavascriptInterface is never a Kids-only decision, O 10-20), unreached. This leg no longer reads the web repo, so
    // it holds both before and after the web change lands.
    @Test fun `row 217 retired - the Kotlin end stays under its name`() {
        assertTrue(Regex("""@JavascriptInterface fun openKidControls\(\)""").containsMatchIn(src("webview/bridge/BridgeDeviceSurface.kt")))
    }
}
