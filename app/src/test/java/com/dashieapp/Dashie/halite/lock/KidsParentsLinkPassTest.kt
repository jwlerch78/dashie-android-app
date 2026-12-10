package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import com.dashieapp.Dashie.halite.LockGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * C (John 11-20, "we don't need a second PIN"): one PIN at the Parents door. The pass is native's, minted only for a
 * session entered with a VERIFIED PIN, spent once, and closed with the area when the app leaves the screen.
 *
 * FLOOR: these legs prove the pass and the close-on-leave state machine. They do NOT prove that ProcessLifecycleOwner
 * fires ON_STOP when John presses Home on the Fire, that the browser opens, or that the page passes the id back - those
 * are the Fire legs (O: the store cut needs them green AND John's word).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsParentsLinkPassTest {

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        KidsParentsCloseOnLeave.kidsApp = { true }
        KidsParentsEntry.kidsApp = { true }
        KidsParentsCloseOnLeave.resetForTest()
        KidsParentsLinkPass.clear()
        LockGate.clearGrace()
    }

    @After
    fun tearDown() {
        KidsParentsCloseOnLeave.kidsApp = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
        KidsParentsEntry.kidsApp = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
        KidsParentsCloseOnLeave.resetForTest()
        KidsParentsLinkPass.clear()
        LockGate.clearGrace()
    }

    // Mutation: drop the sessionVerified check in issue() => red. (O condition 1: native is the authority.)
    @Test
    fun `no verified session - no pass, the link asks as before`() {
        assertNull(KidsParentsLinkPass.issue(sessionVerified = false))
        assertFalse(KidsParentsLinkPass.consume("anything"))
    }

    @Test
    fun `a verified session's pass opens ONE link - the second use asks`() {
        val pass = KidsParentsLinkPass.issue(sessionVerified = true, now = 1_000L)
        assertNotNull(pass)
        assertTrue(KidsParentsLinkPass.consume(pass, now = 1_500L))
        // Mutation: do not clear the id on use => red.
        assertFalse(KidsParentsLinkPass.consume(pass, now = 1_600L))
    }

    // Mutation: consume() accepts any requestId while a pass is held => red. A page's own request id is never the pass.
    @Test
    fun `a request id that is not the pass is refused and leaves the pass alone`() {
        val pass = KidsParentsLinkPass.issue(sessionVerified = true, now = 1_000L)
        assertFalse(KidsParentsLinkPass.consume("ox1a2b", now = 1_100L))
        assertFalse(KidsParentsLinkPass.consume(null, now = 1_100L))
        assertTrue("the real pass still works", KidsParentsLinkPass.consume(pass, now = 1_200L))
    }

    // Mutation: drop the expiry check => red.
    @Test
    fun `a stale pass is refused`() {
        val pass = KidsParentsLinkPass.issue(sessionVerified = true, now = 0L)
        assertFalse(KidsParentsLinkPass.consume(pass, now = KidsParentsLinkPass.TTL_MS + 1))
    }

    // 🔴 O condition 2. KidsParentsEntry.decide spends LockGate's one-entry pass UNCONDITIONALLY; it must not touch this
    // one. Mutation: make KidsParentsLinkPass share LockGate's field, or clear() it from decide() => red.
    @Test
    fun `an unrelated Settings entry does NOT consume the link pass`() {
        val pass = KidsParentsLinkPass.issue(sessionVerified = true, now = System.currentTimeMillis())
        LockGate.grantOneSettingsEntry("test")
        KidsParentsEntry.decide(activity, restored = false)    // spends LockGate's pass
        KidsParentsEntry.decide(activity, restored = true)     // and a restore
        assertEquals("the link pass is untouched", pass, KidsParentsLinkPass.peekForTest())
        assertTrue(KidsParentsLinkPass.consume(pass))
    }

    // Mutation: drop KidsParentsLinkPass.clear() or the finish() from onAppBackground => red.
    @Test
    fun `leaving the app closes the area, ends the session and drops an unspent pass`() {
        KidsParentsCloseOnLeave.entered(activity)
        KidsParentsCloseOnLeave.markVerified()
        assertTrue(KidsParentsCloseOnLeave.verified)
        val pass = KidsParentsLinkPass.issue(KidsParentsCloseOnLeave.verified)
        KidsParentsCloseOnLeave.onAppBackground()
        assertTrue("the Parents page was finished", activity.isFinishing)
        assertFalse("the session is no longer verified", KidsParentsCloseOnLeave.verified)
        assertFalse("the unspent pass is gone", KidsParentsLinkPass.consume(pass))
        assertNull("and a new one is refused", KidsParentsLinkPass.issue(KidsParentsCloseOnLeave.verified))
    }

    // The decision marks the session ONLY for a paid (= verified) entry. Mutation: markVerified() on every decide => red.
    @Test
    fun `an unpaid entry does not mark the session verified - only a verified PIN does`() {
        KidsParentsCloseOnLeave.entered(activity)
        KidsParentsEntry.decide(activity, restored = false)
        assertFalse(KidsParentsCloseOnLeave.verified)
        LockGate.grantOneSettingsEntry("tile verified")
        KidsParentsEntry.decide(activity, restored = false)
        assertTrue(KidsParentsCloseOnLeave.verified)
    }

    // Family app: nothing registers, nothing is marked. Mutation: drop the kidsApp() guard in entered()/markVerified() => red.
    @Test
    fun `the family app never registers or marks a session`() {
        KidsParentsCloseOnLeave.kidsApp = { false }
        KidsParentsCloseOnLeave.entered(activity)
        KidsParentsCloseOnLeave.markVerified()
        KidsParentsCloseOnLeave.onAppBackground()
        assertFalse(activity.isFinishing)
        assertFalse(KidsParentsCloseOnLeave.verified)
    }
}
