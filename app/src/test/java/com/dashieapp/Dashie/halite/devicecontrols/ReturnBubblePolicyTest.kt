package com.dashieapp.Dashie.halite.devicecontrols

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/**
 * K3b: the return chip must refuse LOUDLY without the overlay permission, and must actually
 * appear with it.
 *
 * 🔴 THE REFUSAL IS THE POINT, not an edge case. HW measured `SYSTEM_ALERT_WINDOW` allowed on
 * exactly ONE unit's ROM, which is not the fleet. On a device without it the chip cannot appear —
 * and a return button that silently does not exist is WORSE than none, because the exit row stops
 * looking dangerous. So the no-permission path must be a no-op AND loud, and the exit rows are
 * hidden by the same condition (`AdvancedPageSchema`, wired separately).
 *
 * ⚠️ WHAT THIS CANNOT PROVE, and it is the whole risk of the feature: that the window actually
 * draws ABOVE Android Settings on a real ROM. Some ROMs suppress overlays over their own Settings
 * app. Robolectric has no window compositor, so a green here says the POLICY is right, not that
 * the chip is visible. That is a device check on the Kingtop with both system bars disabled, and
 * it is why the chip was built before the eight exits were wired.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReturnBubblePolicyTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun setUp() = ReturnToDashieBubble.resetForTest()
    @After fun tearDown() = ReturnToDashieBubble.resetForTest()

    @Test
    fun `without the overlay permission the chip is NOT shown`() {
        ShadowSettings.setCanDrawOverlays(false)
        ReturnToDashieBubble.show(context, "openSystemSettings")
        assertFalse("no permission must mean no chip — and the DROP: marker is how we learn how " +
            "much of the fleet lands here", ReturnToDashieBubble.isShown())
    }

    /**
     * 🔴 THE POSITIVE CONTROL. Without it, hardwiring [ReturnToDashieBubble.show] to return early
     * would pass every other leg in this file — and would ship a button that never appears, which
     * is precisely the failure the refusal path exists to avoid being silent about.
     */
    @Test
    fun `CONTROL with the permission the chip IS shown`() {
        ShadowSettings.setCanDrawOverlays(true)
        ReturnToDashieBubble.show(context, "openSystemSettings")
        assertTrue("with the permission the chip must actually be added — if this fails, show() " +
            "is refusing for a reason other than the permission", ReturnToDashieBubble.isShown())
    }

    @Test
    fun `show is idempotent — a second exit does not stack a second chip`() {
        ShadowSettings.setCanDrawOverlays(true)
        ReturnToDashieBubble.show(context, "openSystemSettings")
        ReturnToDashieBubble.show(context, "openWifiSettings")
        assertTrue("still exactly one chip", ReturnToDashieBubble.isShown())
        // One hide must clear it; if show() had stacked two views, the second would be orphaned
        // on the window manager forever and the user would see a chip with nothing behind it.
        ReturnToDashieBubble.hide(context)
        assertFalse("one hide clears it, so nothing is orphaned", ReturnToDashieBubble.isShown())
    }

    @Test
    fun `hide on an already-hidden chip is harmless`() {
        // Dashie's onResume calls hide() on EVERY resume, including the overwhelming majority
        // where no exit ever happened. That must not throw or log a failure.
        ReturnToDashieBubble.hide(context)
        assertFalse(ReturnToDashieBubble.isShown())
    }
}
