package com.dashieapp.Dashie.halite.screensaver

import android.app.Activity
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * GitHub dashie-android-app#23: the Weather & Time card must not outlive the screensaver.
 *
 * The card registered its scroll listener on `forecastScrollView.viewTreeObserver` in its constructor, before
 * the view was attached. A ViewTreeObserver taken before attach is MERGED into the window's observer on attach,
 * so the lambda (and through it the card and its ~90 child views) stayed registered on the window after the card
 * was removed: one leaked card per screensaver activation. The reporter measured +71..+91 views per activation on
 * a Fire HD 10.
 *
 * This counts the window observer's scroll listeners across add/remove cycles. It was RED against 1.1.11
 * (one more listener per cycle). The count is read by reflection because ViewTreeObserver exposes no getter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeatherClockOverlayLeakTest {

    private fun scrollListenerCount(observer: ViewTreeObserver): Int {
        val field = ViewTreeObserver::class.java.getDeclaredField("mOnScrollChangedListeners")
        field.isAccessible = true
        val cow = field.get(observer) ?: return 0
        // ViewTreeObserver.CopyOnWriteArray has no size(); its backing list is `mData`.
        val data = cow.javaClass.getDeclaredField("mData").apply { isAccessible = true }.get(cow)
        return (data as java.util.List<*>).size
    }

    @Test
    fun `removing the card leaves no scroll listener on the window`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().get()
        val host = FrameLayout(activity)
        activity.setContentView(host)
        val window = activity.window.decorView.viewTreeObserver
        val before = scrollListenerCount(window)

        repeat(3) {
            val card = WeatherClockOverlayView(activity)
            host.addView(card, ViewGroup.LayoutParams(800, 600))
            host.removeView(card)
        }

        assertEquals(
            "each screensaver activation left a scroll listener (and its card) on the window",
            before, scrollListenerCount(window),
        )
    }

    @Test
    fun `the counter can see a window scroll listener`() {
        // Positive control: if reflection read the wrong field this would stay 0 and the test above would be vacuous.
        val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().get()
        val window = activity.window.decorView.viewTreeObserver
        val before = scrollListenerCount(window)
        window.addOnScrollChangedListener { }
        assertTrue(scrollListenerCount(window) == before + 1)
    }
}
