package com.dashieapp.Dashie.halite.settings.pages.display

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier
import com.dashieapp.Dashie.halite.settings.DeviceModeView
import com.dashieapp.Dashie.halite.settings.pages.DeviceModeState
import com.dashieapp.Dashie.webview.delegates.JsBridgeSystemDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.time.Duration

/**
 * Kid-tablet plan §3 (2.1 + 1.4b): the Display layout dialog's write order and the reconcile path
 * for a timed-out upload. Each leg names the mutation that must turn it red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LayoutModeReconcileTest {

    private val kidJson = """{"eligible":true,"deviceType":"tablet","mode":"kid_tablet","selection":"all","kids":[]}"""

    // ── step ① → ②: the dialog continues only on a READ-BACK, exactly once ─────────────────────
    // Mutation: drop releaseContinuation() from accept() ⇒ red (step ② would never run).
    @Test
    fun theReadBackReleasesTheDialogsContinuationExactlyOnce() {
        DeviceModeState.reset()
        val seen = mutableListOf<String>()
        DeviceModeState.expectNextLoad { seen.add(it.mode) }
        DeviceModeState.accept(kidJson)
        DeviceModeState.accept(kidJson)
        assertEquals(listOf(DeviceModeView.MODE_KID_TABLET), seen)
    }

    // A failed JS read (empty payload) still releases the continuation, as UNAVAILABLE, so the dialog
    // sees a mismatch and logs a DROP instead of hanging with nothing written and nothing said.
    @Test
    fun anEmptyReadBackReleasesAsUnavailable() {
        DeviceModeState.reset()
        var got: DeviceModeView? = null
        DeviceModeState.expectNextLoad { got = it }
        DeviceModeState.accept("")
        assertEquals(DeviceModeView.MODE_FAMILY_DASHBOARD, got?.mode)
        assertFalse(got!!.eligible)
    }

    // ── 1.4b part 1: the pending-upload refusal ──────────────────────────────────────────────
    // Mutation: drop `applyInFlight &&` ⇒ red (a local write would be refused too).
    @Test
    fun onlyACloudReplayIsRefusedWhilePending() {
        assertTrue(JsBridgeSystemDelegate.shouldRefusePendingUploadReplay(true, true))
        assertFalse(JsBridgeSystemDelegate.shouldRefusePendingUploadReplay(false, true))
        assertFalse(JsBridgeSystemDelegate.shouldRefusePendingUploadReplay(true, false))
    }

    // ── 1.4b part 2: requestDispatch really dispatches (through the same debounced flush) ────────
    // Mutation: make requestDispatch not post the flush ⇒ red. This is the only thing that re-uploads a
    // choice whose ack timed out in a document that no longer exists.
    @Test
    fun requestDispatchReachesTheDispatcherAfterTheDebounce() {
        val dispatched = mutableListOf<String>()
        val notifier = SettingsSyncNotifier(ApplicationProvider.getApplicationContext()) { dispatched.add(it) }
        notifier.requestDispatch("display")
        assertEquals(emptyList<String>(), dispatched)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(listOf("display"), dispatched)
    }

    // John, Fire, 2026-09-28: "switching back to widget mode did not remove the kid tablet set up".
    // Mutation: drop the device-bit term ⇒ red (JS not yet answered ⇒ the plain path ⇒ kidsMode survives).
    @Test
    fun leavingKidModeDoesNotWaitForJsToAnswer() {
        assertTrue("JS unanswered (UNAVAILABLE = not kid) but the device bit says kid",
            isKidTabletNow(jsSaysKid = DeviceModeView.UNAVAILABLE.isKidTablet, deviceBitSaysKid = true))
        assertTrue(isKidTabletNow(jsSaysKid = true, deviceBitSaysKid = false))
        assertFalse("a family dashboard stays on the plain layout path", isKidTabletNow(jsSaysKid = false, deviceBitSaysKid = false))
    }
}
