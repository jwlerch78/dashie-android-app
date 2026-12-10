package com.dashieapp.Dashie.halite.widgets

import android.webkit.WebView
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.auth.KioskJwtRefresher
import com.dashieapp.Dashie.webview.delegates.JsBridgeSystemDelegate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The two de-auth paths that cannot reach the registry (account delete, server revoke) must forget
 * the kid-tablet bit and the kid role too — the 2026-10-06 stuck-kid-sidebar defect, which
 * SignOutUiResetTest covers for ACTION_DASHIE_SIGN_OUT. Real holders, driven through each path's
 * own entry point. Mutation: drop the resetKidState call from either path ⇒ that leg is red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeAuthKidResetTest {

    private val kid = KidTabletDeviceGate(kidsApp = false /* the FAMILY app; Dashie Kids is a kid tablet by build */).apply { set(true) }
    private val role = ShellRoleGate().apply { setRole(ShellRoleGate.Role.KID) }
    private val reset = { SignOutUiReset.resetKidState(kid, role) }

    @After fun unwire() { KioskJwtRefresher.resetKidStateProvider = null }

    @Test fun accountDeleteForgetsTheKidState() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = HalitePreferences(ctx)
        JsBridgeSystemDelegate(ctx, WebView(ctx), halitePrefs = { prefs }, resetKidState = reset)
            .clearAccountDataLocal()
        assertEquals(false, kid.isKidTablet)
        assertEquals(false, role.isKid())
    }

    /**
     * endSession is private and reached only through a live 401, so it is called by reflection.
     * ⚠️ That binds to the METHOD, not to the 401 path that reaches it: this leg stays green if the
     * production call to endSession is deleted. Only the mutation check (removing the
     * resetKidStateProvider call inside endSession ⇒ red, 2026-10-06) shows it covers anything; it
     * does not cover the path into endSession.
     */
    @Test fun serverRevokeForgetsTheKidState() {
        val prefs = HalitePreferences(RuntimeEnvironment.getApplication())
        KioskJwtRefresher.resetKidStateProvider = reset
        KioskJwtRefresher::class.java
            .getDeclaredMethod("endSession", HalitePreferences::class.java, android.content.Context::class.java)
            .apply { isAccessible = true }
            .invoke(KioskJwtRefresher, prefs, RuntimeEnvironment.getApplication())
        assertEquals(false, kid.isKidTablet)
        assertEquals(false, role.isKid())
    }
}
