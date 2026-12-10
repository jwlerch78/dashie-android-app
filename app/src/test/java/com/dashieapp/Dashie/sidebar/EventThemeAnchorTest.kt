package com.dashieapp.Dashie.sidebar

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The header banner's anchor for the Event Theme chooser: parse the webapp's `{left, top, width, height,
 * dpr}` and convert CSS px to window px (John via Y, 2026-09-13; O's condition: the Kotlin parser test is
 * shown red). Robolectric only for a real `org.json` and `Rect`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemeAnchorTest {

    private fun anchorJson(left: Any? = 0, top: Any? = 8, width: Any? = 1290, height: Any? = 92, dpr: Any? = 1.5) =
        org.json.JSONObject().apply {
            listOf("left" to left, "top" to top, "width" to width, "height" to height, "dpr" to dpr).forEach { (k, v) ->
                if (v != null) put(k, v)
            }
        }.toString()

    @Test
    fun `the keys are exactly what the webapp sends`() {
        assertEquals(listOf("left", "top", "width", "height", "dpr"), EventThemeAnchor.KEYS)
    }

    @Test
    fun `🔴 CSS px become window px through dpr AND the WebView offset`() {
        val a = EventThemeAnchor.fromJson(anchorJson(left = 90, top = 8, width = 1290, height = 92, dpr = 1.5))
        assertNotNull(a)
        // A pinned strip pushes the WebView right: its window offset must be added, not ignored.
        assertEquals(Rect(104 + 135, 0 + 12, 104 + 135 + 1935, 12 + 138), a!!.toWindowRect(webViewX = 104, webViewY = 0))
    }

    @Test
    fun `🔴 a non-default dpr moves the rect - the case Display Size and the TV boost produce`() {
        val a = EventThemeAnchor.fromJson(anchorJson(left = 10, top = 20, width = 100, height = 50, dpr = 2.0))!!
        assertEquals(Rect(20, 40, 220, 140), a.toWindowRect(0, 0))
        val b = EventThemeAnchor.fromJson(anchorJson(left = 10, top = 20, width = 100, height = 50, dpr = 1.0))!!
        assertEquals("the same CSS rect at dpr 1 must NOT land where dpr 2 does", Rect(10, 20, 110, 70), b.toWindowRect(0, 0))
    }

    @Test
    fun `a missing, zero or non-numeric key opens nothing`() {
        assertNull(EventThemeAnchor.fromJson(anchorJson(dpr = null)))
        assertNull(EventThemeAnchor.fromJson(anchorJson(width = 0)))
        assertNull(EventThemeAnchor.fromJson(anchorJson(dpr = 0)))
        assertNull(EventThemeAnchor.fromJson(anchorJson(height = "tall")))
    }

    @Test
    fun `not JSON at all opens nothing`() {
        assertNull(EventThemeAnchor.fromJson("header"))
        assertNull(EventThemeAnchor.fromJson(null))
    }
}
