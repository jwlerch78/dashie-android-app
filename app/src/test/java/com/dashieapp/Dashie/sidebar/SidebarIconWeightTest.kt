package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
 * The sidebar view icons draw with ONE line weight (HC 11-13). John: "the location and calendar seem to be
 * thicker/blacker lines than the others ... I like the line thickness and color of the calendar and location icons."
 *
 * MEASURED on the Kingtop 11-13 (screenshot, same formula as below, icons ~36 px): calendar 2.99 px, location 2.82,
 * smart home 2.33, sports 2.22, tasks 1.94, weather 1.88. A thinner line also antialiases LIGHTER, which is the
 * "blacker" half of the report. The calendar is the reference (stroke 2 of a 24 viewport = 3.0 px at 36 px, so the
 * formula reads it within 0.01 px on the device).
 *
 * Line width = 2 × ink area ÷ ink outline length (a thin stroke of width w and length L has area wL and outline 2L).
 * Rendered at 144 px (×4) and divided by 4, so it is in 36-px sidebar pixels. The 4-neighbour outline count
 * over-reads diagonals, equally for every icon, so it compares icons; it is not an absolute ruler.
 *
 * 🔴 A green does NOT prove the icons look alike in any other way (size, optical balance, style), that the strip
 * shows these drawables, or that the web sidebar (the artwork SVGs) matches; the PNGs are written for eyes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SidebarIconWeightTest {

    private val size = 144
    private val icons = linkedMapOf(
        "calendar" to R.drawable.ic_sidebar_calendar,
        "location" to R.drawable.ic_sidebar_location,
        "tasks" to R.drawable.ic_sidebar_tasks,
        "sports" to R.drawable.ic_sidebar_sports,
        "weather" to R.drawable.ic_sidebar_weather,
        "smart_home" to R.drawable.ic_sidebar_smart_home,
    )

    private fun render(id: Int): Bitmap {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val d = ContextCompat.getDrawable(activity, id) ?: error("drawable $id did not resolve")
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        return bmp
    }

    /** Line width in 36-px sidebar pixels. */
    private fun lineWidth(b: Bitmap): Double {
        var area = 0.0; var outline = 0
        fun inked(x: Int, y: Int) = x in 0 until size && y in 0 until size && Color.alpha(b.getPixel(x, y)) >= 128
        for (y in 0 until size) for (x in 0 until size) {
            area += Color.alpha(b.getPixel(x, y)) / 255.0
            if (inked(x, y)) for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) if (!inked(x + dx, y + dy)) outline++
        }
        return 2 * area / outline / 4
    }

    @Test
    fun `every sidebar view icon is drawn at the calendar's line weight`() {
        val out = File("build/test-artifacts").apply { mkdirs() }
        val widths = icons.mapValues { (name, id) ->
            val b = render(id)
            out.resolve("weight_$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            lineWidth(b)
        }
        val ref = widths.getValue("calendar")
        widths.forEach { (n, w) -> println("SIDEBAR_ICON_WEIGHT $n=${"%.2f".format(w)}px (calendar ${"%.2f".format(ref)})") }
        println("SIDEBAR_ICON_WEIGHT a green does NOT prove size, style or the web artwork match; look at build/test-artifacts/weight_<name>.png")
        val off = widths.filter { (_, w) -> Math.abs(w - ref) > TOLERANCE_PX }
        assertTrue("line weight differs from the calendar's by more than $TOLERANCE_PX px: $off", off.isEmpty())
    }

    companion object { const val TOLERANCE_PX = 0.3 }
}
