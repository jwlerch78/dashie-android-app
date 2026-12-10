package com.dashieapp.Dashie.halite.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** BACKLOG 220: WebView remote debugging is off on a release build unless the user turns it on. */
class WebDebuggingPolicyTest {

    @Test
    fun `release build with the switch off - DevTools stays OFF`() =
        assertFalse(WebDebuggingPolicy.shouldEnable(userEnabled = false, buildIsDebuggable = false))

    @Test
    fun `release build with the switch on - ON`() =
        assertTrue(WebDebuggingPolicy.shouldEnable(userEnabled = true, buildIsDebuggable = false, allowed = true))

    @Test
    fun `debuggable build - ON without the switch, so dev workflows are unchanged`() =
        assertTrue(WebDebuggingPolicy.shouldEnable(userEnabled = false, buildIsDebuggable = true, allowed = true))

    @Test
    fun `Dashie Kids store - never ON, whatever the switch or the build (IR 10-23)`() {
        for (user in listOf(false, true)) for (dbg in listOf(false, true))
            assertFalse("user=$user debuggable=$dbg", WebDebuggingPolicy.shouldEnable(user, dbg, allowed = false))
    }

    @Test
    fun `the default follows KidsStorePolicy - false only in the store variant`() =
        assertTrue(WebDebuggingPolicy.shouldEnable(true, true) == !com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD)

    @Test
    fun `the call site goes through the policy, never a literal true`() {
        // A source pin: the defect was a literal `setWebContentsDebuggingEnabled(true)` at the call site.
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/MainWebViewSetup.kt").readText()
        assertFalse("MainWebViewSetup must not hard-code DevTools on",
            src.contains("setWebContentsDebuggingEnabled(true)"))
        assertTrue("MainWebViewSetup must apply WebDebuggingPolicy", src.contains("WebDebuggingPolicy.apply("))
    }
}
