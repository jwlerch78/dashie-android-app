package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.dashieapp.Dashie.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Event Theme chooser's type size (John via Y, 2026-09-14: "All of the text for those menu items should be
 * smaller"). The chooser copied the hamburger frame, 21sp rows, and read too large on the .41 and the Samsung.
 *
 * What is pinned is the relation, not the numbers John may still move at the eyeball (17 vs 16):
 * - every menu label is SMALLER than the hamburger's row label (read from the inflated hamburger, not a literal);
 * - every menu label stays ABOVE 13sp, because `NativeSidebarController.applyThemeToViewTree` paints text
 *   <= 13sp in the SECONDARY colour — a label shrunk to 13sp would silently turn grey;
 * - the kickoff line stays at or below 13sp, so it keeps the secondary colour on purpose.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemeChooserTextSizeTest {

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private val giants = EventThemeState.Choice("new-york-giants", "New York Giants", "#0b2265", "8:20 PM")

    /** The same sp reading the theming pass uses (`NativeSidebarController.kt`). */
    @Suppress("DEPRECATION")
    private fun sp(view: TextView) = view.textSize / view.resources.displayMetrics.scaledDensity

    private fun textViews(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { textViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** The with-teams chooser: title, a team row with its kickoff, "No theme today", "Change default theme". */
    private fun chooserText(): Pair<List<TextView>, List<TextView>> {
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        EventThemePopout { null }.bindChooser(content, EventThemeState(current = giants, choices = listOf(giants))) {}
        val all = textViews(content)
        val kickoffs = all.filter { it.id == R.id.eventThemeRowKickoff }
        return (all - kickoffs.toSet()) to kickoffs
    }

    @Test fun `🔴 every chooser menu label is smaller than the hamburger row label`() {
        val hamburger = LayoutInflater.from(activity).inflate(R.layout.popout_hamburger, null)
        val hamburgerSp = sp(hamburger.findViewById(R.id.popoutLabelPin))
        val (labels, _) = chooserText()
        assertTrue("the with-teams chooser must have its four labels", labels.size >= 4)
        labels.forEach { label ->
            assertTrue("'${label.text}' is ${sp(label)}sp, not smaller than the hamburger's ${hamburgerSp}sp",
                sp(label) < hamburgerSp)
        }
    }

    @Test fun `every chooser menu label stays above 13sp so it keeps the primary colour`() {
        val (labels, _) = chooserText()
        labels.forEach { label ->
            assertTrue("'${label.text}' is ${sp(label)}sp; <= 13sp is painted secondary (grey)", sp(label) > 13f)
        }
    }

    @Test fun `the kickoff line stays at or below 13sp so it keeps the secondary colour`() {
        val (_, kickoffs) = chooserText()
        assertTrue("the team row must carry a kickoff line", kickoffs.size == 1)
        assertTrue("kickoff is ${sp(kickoffs[0])}sp; above 13sp it is painted primary", sp(kickoffs[0]) <= 13f)
    }
}
