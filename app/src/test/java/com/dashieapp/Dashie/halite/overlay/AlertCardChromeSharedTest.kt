package com.dashieapp.Dashie.halite.overlay

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.halite.schedule.ReminderAlertView
import com.dashieapp.Dashie.halite.schedule.ScheduledAction
import com.dashieapp.Dashie.halite.timer.TimerAlertView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The reminder alert and the timer alarm are ONE card, asserted rather than asserted-in-a-comment.
 *
 * ## 🔴 Why this exists, which is a mistake of mine worth keeping visible
 *
 * [AlertCardChrome] was extracted so these two surfaces could not drift. It shipped with the two
 * timer cards on it — and `ReminderAlertView` **kept drawing its own** `#1E1E1E` panel at radius 24
 * inside its own `#B3000000` scrim for a day afterwards. So the class written to prevent a second
 * copy *was* the second copy, underneath a KDoc paragraph stating the opposite.
 *
 * **Nothing failed.** Every test passed, both cards rendered correctly, `lint:discovery` was quiet.
 * The only way to find it was to go and check a claim I had written myself. That is the shape of
 * the defect: a shared-drawing seam has no runtime symptom until the two copies disagree, and when
 * they do it shows up as a corner radius or a shade of orange that nobody can date.
 *
 * ⇒ **A comment saying a seam is closed is not evidence that it is.** These legs are the evidence.
 * They compare the two cards' *drawn values* — not their source — so they stay true through a
 * refactor and go red the moment either card starts drawing its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertCardChromeSharedTest {

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
    }

    private fun reminder(announcement: Boolean = false) = ReminderAlertView(
        activity,
        ScheduledAction(
            id = "r-1",
            createdAt = 0L,
            fireAtEpochMs = 0L,
            notifyText = "Take the bread out",
        ),
        announcement = announcement,
        firedAtMs = 0L,
        onDismiss = {}
    )

    private fun timerAlarm() = TimerAlertView(
        activity, timerName = "Pasta", firedAtMs = 0L, onExtend = {}, onDismiss = {}
    )

    /** The scrim is the whole modal: get it wrong and the card floats on a lit dashboard. */
    private fun scrimColor(v: View): Int = (v.background as ColorDrawable).color

    /** The panel is the FrameLayout's only child — the chrome centres exactly one card in it. */
    private fun panel(v: ViewGroup): View = v.getChildAt(0)

    private fun panelBg(v: ViewGroup): GradientDrawable = panel(v).background as GradientDrawable

    @Test
    fun `both cards sit on the same scrim`() {
        assertEquals(
            "a reminder and a timer alarm must dim the dashboard identically",
            scrimColor(reminder()), scrimColor(timerAlarm())
        )
        assertEquals(AlertCardChrome.SCRIM, scrimColor(reminder()))
    }

    @Test
    fun `both cards draw the same panel`() {
        val r = panelBg(reminder())
        val t = panelBg(timerAlarm())
        assertEquals("panel color drifted", r.color?.defaultColor, t.color?.defaultColor)
        assertEquals("corner radius drifted", r.cornerRadius, t.cornerRadius, 0.01f)
        assertEquals(AlertCardChrome.CARD_BG, r.color?.defaultColor)
    }

    /**
     * John's words for the start card were *"the same size as the 'timer ended' alert"* — a
     * statement that these are one shape, not three. A width that drifts is the first thing that
     * makes two cards look like two designs.
     */
    @Test
    fun `both cards are the chrome's standard width`() {
        val want = AlertCardChrome.dp(activity, AlertCardChrome.WIDTH_DP)
        assertEquals(want, panel(reminder()).layoutParams.width)
        assertEquals(want, panel(timerAlarm()).layoutParams.width)
    }

    /**
     * ⚠️ The ANNOUNCEMENT variant is the control for the leg above. It is deliberately WIDER — a
     * fired AI answer can be a paragraph — so a test that found every card identical would be
     * proving that the width is hard-coded somewhere, not that the two alerts agree.
     */
    @Test
    fun `an announcement is deliberately wider, so the width leg can actually fail`() {
        val standard = panel(reminder()).layoutParams.width
        val wide = panel(reminder(announcement = true)).layoutParams.width
        assertTrue("the announcement card must be wider than the standard alert", wide > standard)
    }

    /** Both swallow taps. A modal you can press through is not a modal. */
    @Test
    fun `both cards swallow taps`() {
        assertTrue(reminder().isClickable)
        assertTrue(timerAlarm().isClickable)
    }

    /** Both claim the same rung: ruling 3 puts the timer alarm level with the reminder alert. */
    @Test
    fun `both cards claim the same elevation`() {
        assertEquals(reminder().elevation, timerAlarm().elevation, 0.01f)
        assertEquals(AlertCardChrome.dp(activity, 300).toFloat(), timerAlarm().elevation, 0.01f)
    }

    /** Sanity: the fixtures really built cards, so a green above is not a green over nothing. */
    @Test
    fun `the fixtures actually build cards`() {
        assertNotNull(panel(reminder()))
        assertNotNull(panel(timerAlarm()))
        assertTrue((panel(reminder()) as ViewGroup).childCount > 0)
        assertTrue((panel(timerAlarm()) as ViewGroup).childCount > 0)
    }
}
