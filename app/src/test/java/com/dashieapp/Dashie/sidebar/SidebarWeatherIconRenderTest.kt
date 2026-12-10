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
 * The sidebar Weather glyph draws, AND draws in the right place (I, 2026-11-13).
 *
 * 🔴 Why placement and not just ink: artwork/icon-weather.svg carries a CROPPED viewBox, "15.5 -1 74 74", and an
 * Android <vector> has no viewBox origin — only viewportWidth/Height from (0,0). The crop therefore survives the
 * transcription as a group translate of (-15.5, +1), two hand-written numbers with nothing else holding them to
 * the SVG. Get one wrong and the mark slides off-centre or clips at an edge while every other check stays green:
 * aapt parses it, the path data still matches the SVG byte for byte, and an ink COUNT barely moves.
 *
 * So this asserts where the ink lands, which is the only thing those two numbers control.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SidebarWeatherIconRenderTest {

    private val size = 96

    @Test
    fun `the weather icon renders centred and unclipped`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val d = ContextCompat.getDrawable(activity, R.drawable.ic_sidebar_weather)
            ?: error("ic_sidebar_weather did not resolve to a Drawable")
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))

        var opaque = 0
        var x0 = size; var y0 = size; var x1 = -1; var y1 = -1
        for (y in 0 until size) for (x in 0 until size) {
            if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 128) {
                opaque++
                if (x < x0) x0 = x; if (x > x1) x1 = x
                if (y < y0) y0 = y; if (y > y1) y1 = y
            }
        }

        val out = File("build/test-artifacts").apply { mkdirs() }
            .resolve("ic_sidebar_weather.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("WEATHER ICON: $opaque opaque px of ${size * size}, ink box [$x0,$y0..$x1,$y1] → ${out.absolutePath}")
        println("WEATHER ICON: a green here does NOT prove the glyph is the right PICTURE — only that it drew, " +
            "centred and unclipped. Shape parity with artwork/icon-weather.svg is scripts/check-icon-mirrors.mjs.")

        assertTrue("the icon rendered EMPTY — nothing would show on the strip", opaque > size * size / 100)

        // Nothing may touch the edge: a wrong group translate slides the mark until it clips.
        assertTrue("the ink touches the canvas edge — the group translate has moved the mark off its crop",
            x0 >= 2 && y0 >= 2 && x1 <= size - 3 && y1 <= size - 3)

        // The crop was chosen to centre the content box, so the rendered ink must be centred too.
        val cx = (x0 + x1) / 2.0
        val cy = (y0 + y1) / 2.0
        assertTrue("ink centre x=$cx is not the canvas centre — check android:translateX against the SVG viewBox",
            kotlin.math.abs(cx - size / 2.0) <= 3.0)
        assertTrue("ink centre y=$cy is not the canvas centre — check android:translateY against the SVG viewBox",
            kotlin.math.abs(cy - size / 2.0) <= 3.0)
    }
}
