package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The sidebar Smart Home glyph actually DRAWS (HC 10-14), the same check as SidebarSportsIconRenderTest: aapt
 * accepting the vector proves only that it parses. Rasterised and ink counted; the PNG is written for eyes.
 *
 * 🔴 THE INK-COUNT BOUNDS ALONE ARE NOT A FILL-RULE GATE, THOUGH THEY WERE BELIEVED TO BE (I, 2026-11-13).
 * They were written for the SOLID house this icon used to be, where the fill rule changed nothing. Against the
 * 11-13 OUTLINE house, deleting `android:fillType="evenOdd"` fills the DOOR solid — a real, visible defect —
 * and moves the count only 1900 -> 2080 of 9216. The mutant PASSED, and the message "check the fill rule" on a
 * bound it cannot reach is worse than no message: it tells the next reader the case is covered.
 *
 * ⇒ the fill rule is now asserted where it actually shows: the door pixel. That assertion is verified to RED on
 * exactly that mutation, which is the only reason it is worth having.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SidebarSmartHomeIconRenderTest {

    private val size = 96          // the 24-unit viewBox at x4, so an SVG unit is 4 px

    private fun render(): Bitmap {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val d = ContextCompat.getDrawable(activity, R.drawable.ic_sidebar_smart_home)
            ?: error("ic_sidebar_smart_home did not resolve to a Drawable")
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        return bmp
    }

    private fun Bitmap.inked(x: Int, y: Int) = android.graphics.Color.alpha(getPixel(x, y)) > 128

    @Test
    fun `the smart home icon rasterises to a recognisable amount of ink`() {
        val bmp = render()

        var opaque = 0
        for (y in 0 until size) for (x in 0 until size) if (bmp.inked(x, y)) opaque++

        // Written for eyes, not for the assertion — an icon is a picture and a number is not a
        // substitute for looking at it.
        val out = File("build/test-artifacts").apply { mkdirs() }
            .resolve("ic_sidebar_smart_home.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SMART HOME ICON: $opaque opaque px of ${size * size} → ${out.absolutePath}")
        println("SMART HOME ICON: a green here does NOT prove the glyph is the right SHAPE, that it matches " +
            "artwork/icon-smart-home.svg (that is scripts/check-icon-mirrors.mjs), or that the strip shows it.")

        val total = size * size
        assertTrue("the icon rendered EMPTY — nothing would show on the strip", opaque > total / 100)
        assertTrue("the icon rendered as a near-solid block", opaque < total / 2)
    }

    @Test
    fun `the door is a hole, not ink — the fillType evenOdd gate`() {
        val bmp = render()

        // The door's inner rect is SVG x 10.5..13.5, y 15.08..18.75 → px 42..54, 60..75. Its centre must be
        // TRANSPARENT: with Android's default nonZero winding the door fills solid and this pixel goes opaque.
        assertTrue(
            "the door filled SOLID — android:fillType=\"evenOdd\" is missing from the house path",
            !bmp.inked(48, 67)
        )
        // The house's hollow interior above the door, same reason.
        assertTrue("the house interior filled solid — check fillType", !bmp.inked(32, 52))
        // Positive control: a pixel that MUST be ink, so a bitmap that drew nothing cannot pass the two above.
        assertTrue("the left wall drew no ink — the icon did not render at all", bmp.inked(16, 60))
    }

    @Test
    fun `the two signal arcs are present in the top-left`() {
        val bmp = render()
        // John's requirement, 11-13: "the 2 wave lines added to the top left". The arcs live inside SVG
        // x 1.4..6.4, y 1.4..6.4 → px 5..26, and nothing else in the icon reaches there (the roof apex is at
        // SVG y 3.19 but x 12 = px 48), so ink in this box is the arcs and only the arcs.
        var ink = 0
        for (y in 5 until 27) for (x in 5 until 27) if (bmp.inked(x, y)) ink++
        assertTrue("the signal arcs are missing from the top-left corner", ink > 20)
    }
}
