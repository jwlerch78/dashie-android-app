package com.dashieapp.Dashie.halite.widgets

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Board D-078 — "a visible bar over a null owner is an unexitable bar".
 *
 * ## What happened (John, Fire TV, 09-18; reproduced on `.staging` vc256, 09-21)
 *
 * He opened the photos upload dialog, scanned the QR and picked photos on his phone, and when he
 * backed out the photos menu bar was still on screen — but BACK would not dismiss it.
 *
 * Two independent causes, both measured on the device, and a fix for either alone leaves the other:
 *
 * **① the idle timeout fires UNDERNEATH the dialog.** The timeout is reset from exactly one place,
 * `handleDpadKey` — so it measures "no key reached the MANAGER", not "the user is idle". While a
 * dialog owns the window every key goes to the dialog:
 * ```
 * 19:06:46  Idle timer (re)scheduled for 45s
 * 19:07:31  Idle timeout (45s) — auto-deactivating photos   ← dialog still open
 * ```
 * **② no timer needed at all.** The dialog can be opened with the widget never activated (touch
 * `onLongPress`), and the dismiss handler used to re-show the bar by poking JS directly. Stranded
 * in 17 seconds on the device, with no `Activated` line anywhere.
 *
 * 🔑 **The control that makes these causes and not stories:** dismissing the same dialog after 9 s
 * left BACK working normally. Without that leg, "BACK is dead" could have been true of every path
 * and the timeout would have been a coincidence. Leg 3 below is that control, kept.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeWidgetFocusManagerModalTest {

    private lateinit var activity: Activity
    private lateinit var manager: NativeWidgetFocusManager
    private lateinit var widget: FakeWidget

    /** Records what the manager did to it, so a leg can assert on lifecycle rather than on logs. */
    private class FakeWidget : NativeDpadWidget {
        var activateCount = 0
        var deactivateCount = 0
        var navKeys = mutableListOf<String>()
        override fun onActivate() { activateCount++ }
        override fun onDeactivate() { deactivateCount++ }
        override fun onNavKey(action: String): Boolean { navKeys += action; return true }
    }

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
        manager = NativeWidgetFocusManager(activity) { null }
        widget = FakeWidget()
    }

    private fun advance(seconds: Long) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun pressBack(): Boolean = manager.handleDpadKey(KeyEvent.KEYCODE_BACK)

    // ── ① the timeout must not fire under a modal ────────────────────────────────────────────

    @Test
    fun `the idle timeout does NOT fire while a widget modal is showing`() {
        manager.activate("photos", widget)
        manager.setModalShowing(true)

        advance(60)   // past IDLE_TIMEOUT_MS (45s) — John's QR scan was longer than this

        assertTrue("the widget must still be owned — the timeout fired under the open dialog, " +
            "which is exactly what stranded the bar on the Fire TV", manager.hasActiveWidget())
        assertTrue("BACK must still reach the widget", pressBack())
    }

    @Test
    fun `🔒 CONTROL — with NO modal the timeout still fires`() {
        manager.activate("photos", widget)

        advance(60)

        assertFalse("a user who walks away must still release the widget — if this passes only " +
            "because the timer never fires, the leg above proves nothing", manager.hasActiveWidget())
    }

    @Test
    fun `closing the modal restarts the clock rather than leaving it suspended`() {
        manager.activate("photos", widget)
        manager.setModalShowing(true)
        advance(60)
        manager.setModalShowing(false)

        assertTrue("still owned immediately after the modal closes", manager.hasActiveWidget())
        advance(30)
        assertTrue("30s < 45s — the user gets a FULL window after they come back", manager.hasActiveWidget())
        advance(20)
        assertFalse("…and the timeout resumes normally after that", manager.hasActiveWidget())
    }

    // ── ② a modal dismissed over a widget that was never active ──────────────────────────────

    @Test
    fun `THE ROUTE-2 BUG — a widget that was never activated cannot receive BACK`() {
        // No activate() — this is the touch onLongPress path, and the state the old dismiss
        // handler left behind when it re-showed the bar by poking JS directly.
        assertFalse("nothing is owned", manager.hasActiveWidget())
        assertFalse("BACK is dead — the bar is visible in JS and unexitable", pressBack())
    }

    @Test
    fun `activating on modal dismiss makes BACK work even with no prior activation`() {
        // What PhotoWidgetController.setOnDismissListener now does.
        manager.setModalShowing(true)
        manager.setModalShowing(false)
        manager.activate("photos", widget)

        assertTrue(manager.hasActiveWidget())
        assertTrue("BACK must now reach the widget", pressBack())
        assertTrue("and the bar must have been shown through the SANCTIONED path", widget.activateCount == 1)
    }

    // ── controls on the mechanism itself ─────────────────────────────────────────────────────

    @Test
    fun `🔒 CONTROL — suspending with nothing active does not spuriously grant ownership`() {
        manager.setModalShowing(true)
        manager.setModalShowing(false)

        assertFalse("a modal closing must not hand focus to a widget that never had it",
            manager.hasActiveWidget())
        assertEquals(0, widget.activateCount)
    }

    @Test
    fun `🔒 CONTROL — setModalShowing is idempotent`() {
        manager.activate("photos", widget)
        manager.setModalShowing(true)
        manager.setModalShowing(true)
        manager.setModalShowing(false)

        advance(30)
        assertTrue("a double-open must not leave the clock double-scheduled or stopped",
            manager.hasActiveWidget())
        advance(20)
        assertFalse(manager.hasActiveWidget())
    }

    private fun assertEquals(expected: Int, actual: Int) =
        org.junit.Assert.assertEquals(expected.toLong(), actual.toLong())
}
