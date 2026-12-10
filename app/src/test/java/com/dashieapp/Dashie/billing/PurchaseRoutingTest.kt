package com.dashieapp.Dashie.billing

import com.dashieapp.Dashie.billing.PurchaseRouting.PurchaseRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseRoutingTest {

    /** Every flavor declared in app/build.gradle.kts that carries Dashie accounts. */
    private val dashieFlavors = listOf("local", "staging", "prod", "firetv", "amazon", "sideload")
    private val chickadeeFlavors =
        listOf("chickadeeDev", "chickadeeProd", "chickadeeAmazon", "chickadeeSideload")

    @Test
    fun `amazon buys through IAP`() {
        assertEquals(PurchaseRoute.IAP, PurchaseRouting.routeFor("amazon"))
    }

    @Test
    fun `every other Dashie flavor buys through the web`() {
        for (f in dashieFlavors - "amazon") {
            assertEquals("flavor $f", PurchaseRoute.WEB, PurchaseRouting.routeFor(f))
        }
    }

    @Test
    fun `NO account-bearing flavor is left unable to purchase`() {
        // 🔴 THE INVARIANT THAT WOULD HAVE CAUGHT ALL FOUR INSTANCES. Each scrub closed one
        // surface on amazon and each read as locally correct; nothing asserted that the
        // flavor still had *a* way to buy. This does.
        for (f in dashieFlavors) {
            assertTrue("flavor $f cannot purchase at all", PurchaseRouting.canPurchase(f))
            assertNotEquals("flavor $f", PurchaseRoute.NOT_APPLICABLE, PurchaseRouting.routeFor(f))
        }
    }

    @Test
    fun `chickadeeAmazon is NOT_APPLICABLE - the account-free edition sells nothing`() {
        // Ordering test: it contains "amazon", and matching that first would hand a purchase
        // dialog to an edition with no account to attach it to.
        assertEquals(PurchaseRoute.NOT_APPLICABLE, PurchaseRouting.routeFor("chickadeeAmazon"))
    }

    @Test
    fun `every chickadee flavor is NOT_APPLICABLE`() {
        for (f in chickadeeFlavors) {
            assertEquals("flavor $f", PurchaseRoute.NOT_APPLICABLE, PurchaseRouting.routeFor(f))
            assertTrue("flavor $f must not be purchasable", !PurchaseRouting.canPurchase(f))
        }
    }

    @Test
    fun `current() agrees with routeFor on the variant actually being compiled`() {
        // Liveness against a stubbed BuildConfig: ties the object to the real build.
        assertEquals(
            PurchaseRouting.routeFor(com.dashieapp.Dashie.BuildConfig.FLAVOR),
            PurchaseRouting.current()
        )
    }
}
