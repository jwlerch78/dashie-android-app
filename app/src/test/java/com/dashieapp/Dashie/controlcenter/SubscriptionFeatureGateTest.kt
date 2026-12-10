package com.dashieapp.Dashie.controlcenter

import android.app.Activity
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tier flexibility item 4 (CL, 2026-10-04; JS_KOTLIN_CONTRACTS row 180). The Control Center's "Requires
 * subscription" and trial countdown follow the webapp's decision over the live `feature_access` rows — sent as
 * `plan_blocked` / `plan_paid` in the `syncFeatureVisibility` payload — instead of a hard-coded list. The point
 * John asked for: moving a feature between plans is a ROW change. These tests move it by payload alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionFeatureGateTest {

    private lateinit var activity: Activity
    private lateinit var vis: FeatureVisibilityPreferences
    private lateinit var subs: SubscriptionPreferences
    private lateinit var provider: SubscriptionStateProvider

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        vis = FeatureVisibilityPreferences(activity)
        vis.clear()
        subs = SubscriptionPreferences(activity)
        provider = SubscriptionStateProvider(activity)
    }

    private fun sync(blocked: List<String>, paid: List<String>) = vis.importFromJson(
        """{"hidden_features":[],"access_level":"standard","tier":"basic",
            "plan_blocked":${blocked.joinToString(",", "[", "]") { "\"$it\"" }},
            "plan_paid":${paid.joinToString(",", "[", "]") { "\"$it\"" }},"synced_at":1}""",
    )

    @Test fun `a plan-blocked feature reads blocked, with the subscription subtext`() {
        sync(blocked = listOf("chores"), paid = listOf("chores"))
        assertFalse(provider.hasFeatureAccess("chores"))
        assertEquals("Requires subscription", provider.getFeatureSubtext("chores"))
    }

    @Test fun `the locations CARD follows the gps ROW`() {
        sync(blocked = listOf("gps"), paid = listOf("gps"))
        assertFalse("card 'locations' must read the 'gps' row", provider.hasFeatureAccess("locations"))
    }

    @Test fun `moving a feature between plans moves the card - no APK`() {
        sync(blocked = listOf("calendar"), paid = listOf("calendar"))
        assertFalse(provider.hasFeatureAccess("calendar"))
        sync(blocked = emptyList(), paid = emptyList())   // the row moved to the free plan
        assertTrue(provider.hasFeatureAccess("calendar"))
        assertNull(provider.getFeatureSubtext("calendar"))
    }

    @Test fun `🔴 the old hand list is gone - calendar, locations and chores are NOT paid by default`() {
        // Never synced: GATED_FEATURES used to make these three "Requires subscription" for any account
        // without an active subscription, whatever the rows said.
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_TRIAL_EXPIRED
        for (card in listOf("calendar", "locations", "chores")) {
            assertTrue("$card must follow the rows, not a list", provider.hasFeatureAccess(card))
            assertNull(provider.getFeatureSubtext(card))
        }
    }

    @Test fun `the trial countdown shows on PAID features only`() {
        sync(blocked = emptyList(), paid = listOf("chores"))
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_TRIALING
        subs.tierExpiresAt = System.currentTimeMillis() + 2L * 24 * 60 * 60 * 1000 + 60_000
        assertTrue(provider.isTrialWarning("chores"))
        assertFalse("a free feature carries no trial countdown", provider.isTrialWarning("calendar"))
    }

    @Test fun `voice is held out until John rules - always available, never plan-blocked`() {
        sync(blocked = listOf("ai_voice"), paid = listOf("ai_voice"))
        assertTrue(provider.hasFeatureAccess("ai_voice"))
        assertNull(provider.getFeatureSubtext("ai_voice"))
    }

    @Test fun `an older webapp without the keys blocks nothing (fail open)`() {
        vis.importFromJson("""{"hidden_features":["gps"],"access_level":"beta","tier":"core","synced_at":1}""")
        assertTrue(provider.hasFeatureAccess("locations"))
        assertTrue(vis.planBlocked.isEmpty())
    }
}
