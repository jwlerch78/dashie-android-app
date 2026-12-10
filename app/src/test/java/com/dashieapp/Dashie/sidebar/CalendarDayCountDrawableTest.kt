package com.dashieapp.Dashie.sidebar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The sidebar Week icon shows the number of days inside the calendar outline (John, 2026-09-13).
 *
 * NATIVE graphics, so these legs read real rendered PIXELS: "the number is drawn" and "the theme tint
 * reaches the number" are claims about a bitmap, not about a field. The last leg writes a preview sheet
 * (dark + light, with the Month icon beside it for the pair's size) to
 * `app/build/outputs/calendar-day-count-preview/` for John's look — a preview, NOT device proof.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarDayCountDrawableTest {

    private lateinit var context: Context

    private val size = 96

    /** The body interior in viewport units, clear of the outline's strokes (header y 9, edges 3/21). */
    private fun bodyRegion(px: Int): IntArray {
        val u = px / 24f
        return intArrayOf((6 * u).toInt(), (11 * u).toInt(), (18 * u).toInt(), (20 * u).toInt())
    }

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun render(d: Drawable, px: Int = size, tint: Int? = null): Bitmap {
        d.setBounds(0, 0, px, px)
        d.colorFilter = tint?.let { PorterDuffColorFilter(it, PorterDuff.Mode.SRC_IN) }
        return Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { d.draw(Canvas(it)) }
    }

    private fun opaqueInBody(bmp: Bitmap): List<Int> {
        val (l, t, r, b) = bodyRegion(bmp.width).toList()
        return (t until b).flatMap { y -> (l until r).map { x -> bmp.getPixel(x, y) } }.filter { Color.alpha(it) > 200 }
    }

    @Test
    fun `defaults to a full week - 7`() {
        val d = CalendarDayCountDrawable(context)
        assertEquals(7, d.dayCount)
        assertEquals("7", d.label)
    }

    @Test
    fun `🔴 the number is DRAWN inside the body - the empty outline has nothing there`() {
        val outlineOnly = render(requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_sidebar_calendar_frame)).mutate())
        assertEquals("CONTROL: the outline's body must be empty, or this leg cannot see a digit", 0, opaqueInBody(outlineOnly).size)
        val withSeven = render(CalendarDayCountDrawable(context))
        assertTrue("no digit pixels inside the calendar body - the icon is just an empty calendar", opaqueInBody(withSeven).size > 20)
    }

    @Test
    fun `a different count draws a different glyph`() {
        val seven = opaqueInBody(render(CalendarDayCountDrawable(context, 7)))
        val five = opaqueInBody(render(CalendarDayCountDrawable(context, 5)))
        assertNotEquals(seven, five)
    }

    @Test
    fun `🔴 the theme tint reaches the digits - light mode's dark grey, never white`() {
        val lightModeTint = 0xFF212121.toInt()
        val pixels = opaqueInBody(render(CalendarDayCountDrawable(context), tint = lightModeTint))
        assertTrue("CONTROL: the digit must render at all", pixels.isNotEmpty())
        val white = pixels.count { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }
        assertEquals("white digits under the light-mode tint are invisible on a light strip", 0, white)
    }

    @Test
    fun `counts clamp to 1 through 31 and two digits fit the body`() {
        val d = CalendarDayCountDrawable(context)
        d.dayCount = 0; assertEquals(1, d.dayCount)
        d.dayCount = 99; assertEquals(31, d.dayCount)
        d.dayCount = 14; assertEquals("14", d.label)
        val bmp = render(d)
        val outline = render(requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_sidebar_calendar_frame)).mutate())
        val u = size / 24f
        // Digit pixels = opaque here but NOT in the empty outline. None may sit outside the inner body
        // (x 4..20, y 10..20): the outline's own strokes are 2 units wide around x 3/21 and y 9, so a
        // fixed window would count the calendar itself as spill.
        val insideX = (4 * u).toInt()..(20 * u).toInt()
        val insideY = (10 * u).toInt()..(20 * u).toInt()
        val spilled = (0 until size).flatMap { y -> (0 until size).map { x -> x to y } }.count { (x, y) ->
            Color.alpha(bmp.getPixel(x, y)) > 200 && Color.alpha(outline.getPixel(x, y)) <= 200 &&
                (x !in insideX || y !in insideY)
        }
        assertEquals("two digits spill outside the calendar body", 0, spilled)
    }

    /**
     * O's check: the SMALLEST strip icon we ship. `SidebarScaling`: TV device boost 0.75 × Sidebar Icon
     * Size "Very Small" 0.75 × Display Size 100% (its floor) = 0.5625; view icons are 30dp × that × 1.2
     * ≈ 20dp. At density 1.0 that is 20 px — the worst case across every device class.
     */
    private val smallestShippedPx = 20

    @Test
    fun `🔴 at the smallest shipped size every digit 1-9 still draws a DISTINCT glyph in the body`() {
        val glyphs = (1..9).map { n -> opaqueOrFaintInBody(render(CalendarDayCountDrawable(context, n), smallestShippedPx)) }
        assertTrue("CONTROL: at $smallestShippedPx px a digit must still leave pixels in the body", glyphs.all { it.isNotEmpty() })
        assertEquals(
            "two different counts render identically at $smallestShippedPx px - the number is not legible there",
            9, glyphs.toSet().size
        )
    }

    /** At 20 px antialiasing leaves few fully opaque pixels, so compare every visibly inked pixel. */
    private fun opaqueOrFaintInBody(bmp: Bitmap): List<Pair<Int, Int>> {
        val (l, t, r, b) = bodyRegion(bmp.width).toList()
        return (t until b).flatMap { y -> (l until r).map { x -> x to y } }.filter { (x, y) -> Color.alpha(bmp.getPixel(x, y)) > 96 }
    }

    @Test
    fun `preview sheet for John - dark and light, Month icon beside it`() {
        val cell = 72          // 36dp view icon at xhdpi, the Fire TV class
        val scale = 3          // enlarged so the sheet is readable on a Mac screen
        val counts = listOf(7, 5, 14)
        val cols = 1 + counts.size
        val pad = 16
        val sheet = Bitmap.createBitmap(cols * (cell + pad) + pad, 2 * (cell + pad) + pad, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        listOf(true to 0xFFFFFFFF.toInt(), false to 0xFF212121.toInt()).forEachIndexed { row, (dark, tint) ->
            val top = pad + row * (cell + pad)
            val bg = if (dark) 0xFF1C1C1E.toInt() else 0xFFF2F2F7.toInt()
            canvas.drawRect(0f, (top - pad / 2).toFloat(), sheet.width.toFloat(), (top + cell + pad / 2).toFloat(),
                android.graphics.Paint().apply { color = bg })
            val month = render(requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_sidebar_calendar)).mutate(), cell, tint)
            canvas.drawBitmap(month, pad.toFloat(), top.toFloat(), null)
            counts.forEachIndexed { i, n ->
                val icon = render(CalendarDayCountDrawable(context, n), cell, tint)
                canvas.drawBitmap(icon, (pad + (i + 1) * (cell + pad)).toFloat(), top.toFloat(), null)
            }
        }
        val big = Bitmap.createScaledBitmap(sheet, sheet.width * scale, sheet.height * scale, false)
        val dir = File("build/outputs/calendar-day-count-preview").apply { mkdirs() }
        val out = File(dir, "week-icon-preview.png")
        out.outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("preview not written to ${out.absolutePath}", out.length() > 0)
        println("PREVIEW: ${out.absolutePath}")
    }
}
