package com.dashieapp.Dashie.webview.delegates

import com.dashieapp.Dashie.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Row 227: `DashieNative.isKidsApp()` answers the BUILD's truth. The expected value is derived from the flavor NAME,
 * not from `KIDS_APP`, so this is not a tautology: the suite runs under both Staging (expects false) and
 * DashieKidsStaging (expects true), and a hardwired `true` reds the Staging run. One variant alone is half the proof.
 */
class KidsAppBridgeTest {

    private val kidsFlavor = BuildConfig.FLAVOR.startsWith("dashieKids")

    @Test
    fun `isKidsApp answers true only in a dashieKids flavor`() {
        val got = JsBridgeDeviceDelegate.kidsAppAnswer()
        println("KIDSAPP-BRIDGE: flavor=${BuildConfig.FLAVOR} expected=$kidsFlavor got=$got " +
            "(full coverage needs BOTH: staging expects false, dashieKidsStaging expects true)")
        assertEquals("isKidsApp() must equal 'this is a dashieKids flavor' (flavor=${BuildConfig.FLAVOR})", kidsFlavor, got)
    }

    @Test
    fun `GATE the JS-visible method is the one that returns the build answer`() {
        val surface = File("src/main/java/com/dashieapp/Dashie/webview/bridge/BridgeDeviceSurface.kt").readText()
        val delegate = File("src/main/java/com/dashieapp/Dashie/webview/delegates/JsBridgeDeviceDelegate.kt").readText()
        assertTrue("BridgeDeviceSurface must expose isKidsApp() via the delegate",
            Regex("""@JavascriptInterface\s+fun isKidsApp\(\): Boolean = deviceDelegate\.isKidsApp\(\)""").containsMatchIn(surface))
        assertTrue("the delegate's isKidsApp() must return kidsAppAnswer(), the function the leg above measures",
            delegate.contains("fun isKidsApp(): Boolean = kidsAppAnswer()"))
    }
}
