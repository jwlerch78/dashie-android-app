package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Dashie Kids store build's refusals (KS-STRUCTURE-kids-store-privacy-pass-20261023.md). Mutations: drop the `!` on
 * any gate -> its store leg AND its CONTROL red. FLOOR: the decision only. That the manifest removes the matching
 * services/permissions is read from the ARTIFACT (aapt2, verify-kids-apk G); that nothing crashes is the device proof.
 */
class KidsStorePolicyTest {
    @Test fun `store build refuses keep-alive, the API service and DevTools`() {
        assertFalse(KidsStorePolicy.keepAliveAllowed(storeBuild = true))
        assertFalse(KidsStorePolicy.apiServiceAllowed(storeBuild = true))
        assertFalse(KidsStorePolicy.webDebuggingAllowed(storeBuild = true))
        assertFalse(KidsStorePolicy.kioskPermissionPromptsAllowed(storeBuild = true))
    }

    @Test fun `CONTROL - every other build allows all three`() {
        assertTrue(KidsStorePolicy.keepAliveAllowed(storeBuild = false))
        assertTrue(KidsStorePolicy.apiServiceAllowed(storeBuild = false))
        assertTrue(KidsStorePolicy.webDebuggingAllowed(storeBuild = false))
        assertTrue(KidsStorePolicy.kioskPermissionPromptsAllowed(storeBuild = false))
    }

    @Test fun `Music Assistant poller - refused in every Kids build, allowed in the family app (CONTROL)`() {
        assertFalse(KidsStorePolicy.maPollerAllowed(kidsApp = true))
        assertTrue(KidsStorePolicy.maPollerAllowed(kidsApp = false))
    }

    @Test fun `the SSID handed to JS is blank in the store build, unchanged elsewhere (CONTROL)`() {
        assertEquals("", KidsStorePolicy.ssidForSend("HomeNet", storeBuild = true))
        assertEquals("HomeNet", KidsStorePolicy.ssidForSend("HomeNet", storeBuild = false))
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/devicecontrols/ConnectivityManager.kt").readText()
        assertTrue("getWifiStatus goes through it", src.contains("KidsStorePolicy.ssidForSend(ssid)"))
    }

    @Test fun `defaults read the variant's own flags`() {
        assertEquals(!BuildConfig.KIDS_STORE_BUILD, KidsStorePolicy.keepAliveAllowed())
        assertEquals(!BuildConfig.KIDS_APP, KidsStorePolicy.maPollerAllowed())
    }

    @Test fun `the Performance page carries the DevTools row exactly when the policy allows it`() {
        val ids = com.dashieapp.Dashie.halite.settings.schemas.PerformancePageSchema.create()
            .sections.flatMap { it.items }.map { it.id }
        assertEquals(KidsStorePolicy.webDebuggingAllowed(), "web_debugging" in ids)
        assertTrue("CONTROL: the Diagnostics section still renders", "send_diagnostics" in ids)
    }

    @Test fun `the keep-alive start and both API start sites consult the policy (source pin)`() {
        fun src(p: String) = java.io.File("src/main/java/com/dashieapp/Dashie/$p").readText()
        assertTrue(src("halite/DashieKeepAliveService.kt").contains("KidsStorePolicy.keepAliveAllowed()"))
        assertTrue(src("api/DashieServiceManager.kt").contains("KidsStorePolicy.apiServiceAllowed()"))
        assertTrue(src("api/DashieApiServiceManager.kt").contains("KidsStorePolicy.apiServiceAllowed()"))
        assertTrue(src("halite/music/MaPollerService.kt").contains("KidsStorePolicy.maPollerAllowed()"))
        assertTrue(src("halite/sidebar/SidebarWelcomeDialogs.kt").contains("KidsStorePolicy.kioskPermissionPromptsAllowed()"))
    }
}
