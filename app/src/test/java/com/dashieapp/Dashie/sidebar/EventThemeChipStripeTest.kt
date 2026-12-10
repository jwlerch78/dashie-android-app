package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import com.dashieapp.Dashie.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Event Theme chooser's colour block with a LEFT stripe in the team's second colour (John via Y, 2026-09-14: "Can
 * these color blocks have the secondary color stripe on the left side?"; O -79 approved `staging 0b007d14b`).
 *
 * The web half is Y's `fddfccfaa` (each row carries `alternateColor`, null when the team has none). The native half must
 * leave a row WITHOUT a second colour exactly as it paints today, so old JS on a new APK changes nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemeChipStripeTest {

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val density get() = activity.resources.displayMetrics.density

    private fun colourOf(d: Drawable) = (d as GradientDrawable).color!!.defaultColor

    @Test fun `🔴 a valid second colour paints a LEFT stripe over the team fill`() {
        val chip = View(activity)
        EventThemePopout.paintChip(chip, "#e31837", "#ffb612")
        val bg = chip.background
        assertTrue("expected fill + stripe layers, got ${bg?.javaClass?.simpleName}", bg is LayerDrawable)
        bg as LayerDrawable
        assertEquals(2, bg.numberOfLayers)
        assertEquals("the fill is the team colour", Color.parseColor("#e31837"), colourOf(bg.getDrawable(0)))
        assertEquals("the stripe is the second colour", Color.parseColor("#ffb612"), colourOf(bg.getDrawable(1)))
        val gravity = bg.getLayerGravity(1)
        assertEquals("the stripe hugs the LEFT (start) edge", Gravity.START, gravity and Gravity.START)
        val width = bg.getLayerWidth(1)
        assertTrue("the stripe is a narrow band of the 27dp chip, was $width px", width in 1 until (27 * density).toInt() / 2)
        val radii = (bg.getDrawable(1) as GradientDrawable).cornerRadii!!
        assertTrue("left corners follow the chip's rounding", radii[0] > 0f && radii[6] > 0f)
        assertTrue("the stripe's inner (right) edge is square", radii[2] == 0f && radii[4] == 0f)
    }

    @Test fun `CONTROL - no second colour paints today's single rounded fill`() {
        for (chip in listOf(View(activity).also { EventThemePopout.paintChip(it, "#e31837") },
                            View(activity).also { EventThemePopout.paintChip(it, "#e31837", null) })) {
            val bg = chip.background
            assertTrue("no stripe without a second colour, got ${bg?.javaClass?.simpleName}", bg is GradientDrawable)
            assertEquals(Color.parseColor("#e31837"), colourOf(bg))
            assertEquals(6f * density, (bg as GradientDrawable).cornerRadius)
        }
    }

    @Test fun `🔴 an unparseable second colour paints today's fill and no stripe`() {
        val chip = View(activity)
        EventThemePopout.paintChip(chip, "#e31837", "zz")
        assertTrue(chip.background is GradientDrawable)
        assertEquals(Color.parseColor("#e31837"), colourOf(chip.background))
    }

    @Test fun `🔴 a chooser row carries alternateColor from the payload, null when absent or JSON null`() {
        val state = EventThemeState.fromThemePayload(JSONObject("""{"gameDay":{"teamKey":"kc","label":"Chiefs","color":"#e31837",
            "choices":[
              {"teamKey":"kc","label":"Chiefs","color":"#e31837","alternateColor":"#ffb612"},
              {"teamKey":"tb","label":"Bucs","color":"#d50a0a","alternateColor":null},
              {"teamKey":"uf","label":"Gators","color":"#0021a5"}]}}"""))!!
        assertEquals(listOf("#ffb612", null, null), state.choices.map { it.alternateColor })
    }

    @Test fun `🔴 each chooser row's chip gets the stripe from its own choice`() {
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        val kc = EventThemeState.Choice("kc", "Chiefs", "#e31837", "8:15 PM", alternateColor = "#ffb612")
        val uf = EventThemeState.Choice("uf", "Gators", "#0021a5", "Sat 7:00 PM")
        EventThemePopout { null }.bindChooser(content, EventThemeState(current = kc, choices = listOf(kc, uf))) {}
        val rows = content.findViewById<LinearLayout>(R.id.popoutEventThemeChoices)
        assertTrue("Chiefs has a second colour", rows.getChildAt(0).findViewById<View>(R.id.eventThemeRowChip).background is LayerDrawable)
        assertTrue("Gators has none", rows.getChildAt(1).findViewById<View>(R.id.eventThemeRowChip).background is GradientDrawable)
    }
}
