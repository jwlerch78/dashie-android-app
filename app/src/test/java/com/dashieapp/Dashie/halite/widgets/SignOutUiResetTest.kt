package com.dashieapp.Dashie.halite.widgets

import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Sign-out must hide the previous account's native surfaces.
 *
 * Driven against a REAL [NativeWidgetVisibilityGate] with a REAL registered view rather
 * than a mock, because the claim worth testing is "the weather card is not on screen any
 * more", not "a method was called". A mock would have passed for a gate that did nothing.
 *
 * Rule 9 — shown RED by mutation before being trusted (recorded in A-status s183):
 *  · `SignOutUiReset.apply` made a no-op ⇒ `signOutHidesAFullOnlySurface` fails with the
 *    view still VISIBLE. That is the shipped behaviour reproduced: nothing in the sign-out
 *    handler told the gate anything.
 *  · `apply` asserting KIOSK instead of OFF ⇒ BOTH surface legs fail, for two different
 *    reasons, which is worth knowing: the KIOSK_OR_FULL card stays VISIBLE under KIOSK
 *    (a real difference), while the FULL_ONLY card hides either way and is caught only
 *    because that leg asserts the resulting MODE as well as the visibility. Recorded as
 *    measured — my first draft of this note claimed only the FULL_ONLY leg fails.
 *  · the null-gate branch made to throw ⇒ `aMissingGateDoesNotCrashSignOut` fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignOutUiResetTest {

    private fun newView(): View = View(ApplicationProvider.getApplicationContext())

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun signOutHidesAFullOnlySurface() {
        val gate = NativeWidgetVisibilityGate()
        val weatherCard = newView()

        // The state at sign-out: a signed-in dashboard with the card on screen.
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.FULL)
        idle()
        gate.register(weatherCard, NativeWidgetVisibilityGate.WidgetKind.FULL_ONLY)
        idle()
        assertEquals("precondition: the card is on screen before sign-out", View.VISIBLE, weatherCard.visibility)

        SignOutUiReset.apply(gate, null, null)
        idle()

        assertEquals(
            "the previous account's card must not be painted after sign-out",
            View.INVISIBLE,
            weatherCard.visibility
        )
        assertEquals(NativeWidgetVisibilityGate.UiMode.OFF, gate.getMode())
    }

    @Test
    fun signOutHidesAKioskOrFullSurfaceToo() {
        val gate = NativeWidgetVisibilityGate()
        val sidebarish = newView()
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.FULL)
        idle()
        gate.register(sidebarish, NativeWidgetVisibilityGate.WidgetKind.KIOSK_OR_FULL)
        idle()
        assertEquals(View.VISIBLE, sidebarish.visibility)

        SignOutUiReset.apply(gate, null, null)
        idle()

        assertEquals(View.INVISIBLE, sidebarish.visibility)
    }

    /**
     * The registry can be absent when the broadcast arrives. Sign-out must still complete —
     * it clears credentials, and throwing here would abort that.
     */
    @Test
    fun aMissingGateDoesNotCrashSignOut() {
        SignOutUiReset.apply(null, null, null)
    }
    /**
     * John, 2026-10-06: the kid sidebar stuck after sign-out. The native sign-out never sends JS
     * `uiMode=off`, so ShellRoleGate's belt never ran; the reset must come from here.
     * Mutation: drop `kidTabletDeviceGate?.set(false)` or the setRole line from resetKidState ⇒ red.
     */
    @Test
    fun signOutForgetsTheKidTabletBitAndTheKidRole() {
        val kid = KidTabletDeviceGate(kidsApp = false /* the FAMILY app; Dashie Kids is a kid tablet by build */).apply { set(true) }
        val role = ShellRoleGate().apply { setRole(ShellRoleGate.Role.KID) }
        var chromeRecomputed: Boolean? = null
        kid.onChanged = { chromeRecomputed = it }

        SignOutUiReset.apply(NativeWidgetVisibilityGate(), kid, role)

        assertEquals(false, kid.isKidTablet)
        assertEquals("the sidebar must be told, or it keeps the kid chrome it drew", false, chromeRecomputed)
        assertEquals(false, role.isKid())
    }

    /** A missing widget gate must not also strand the kid state: the reset runs before that early return. */
    @Test
    fun kidStateResetsEvenWithoutTheWidgetGate() {
        val kid = KidTabletDeviceGate(kidsApp = false /* the FAMILY app; Dashie Kids is a kid tablet by build */).apply { set(true) }
        val role = ShellRoleGate().apply { setRole(ShellRoleGate.Role.KID) }
        SignOutUiReset.apply(null, kid, role)
        assertEquals(false, kid.isKidTablet)
        assertEquals(false, role.isKid())
    }
}
