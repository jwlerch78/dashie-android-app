package com.dashieapp.Dashie.controlcenter

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.FrameLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.controlcenter.ControlCenterAdapter.CcListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-626 (A, Samsung vc489, 2026-11-16): Control Center's "Purchase Now" was white on white in dark mode. On TOUCH the
 * button kept the XML's static white cell while its label followed the theme. These legs bind the real view holder in
 * BOTH themes and both input modes and require label and cell to come from the same theme.
 * (Reads the drawable's colour, not pixels: the device check is the observation, this pins the mechanism.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CcPromoButtonThemeTest {
    private val darkLabel = 0xFFFFFFFF.toInt(); private val darkCell = 0xFF2C2C2E.toInt()
    private val lightLabel = 0xFF000000.toInt(); private val lightCell = 0xFFFFFFFF.toInt()

    private fun bind(label: Int, cell: Int, dpad: Boolean): TextView {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val adapter = ControlCenterAdapter { }.apply { colorLabel = label; colorCellBg = cell; dpadEnabled = dpad }
        adapter.submitList(listOf(CcListItem.PromoButton("Purchase Now", "purchase-subscription")))
        val vh = adapter.onCreateViewHolder(FrameLayout(activity), adapter.getItemViewType(0))
        adapter.onBindViewHolder(vh, 0)
        return vh.itemView.findViewById(R.id.ccCtaButton)
    }

    private fun cellColour(tv: TextView): Int? {
        val ripple = tv.background as? RippleDrawable ?: return null
        return ((ripple.getDrawable(0) as? GradientDrawable)?.color)?.defaultColor
    }

    @Test fun `DARK mode on a touch tablet - light label on the DARK themed cell (the D-626 case)`() {
        val tv = bind(darkLabel, darkCell, dpad = false)
        assertEquals(darkLabel, tv.currentTextColor)
        assertEquals("the button kept the static white XML cell under a light label", darkCell, cellColour(tv))
    }

    @Test fun `LIGHT mode on a touch tablet - dark label on the white cell (the fix must not break light)`() {
        val tv = bind(lightLabel, lightCell, dpad = false)
        assertEquals(lightLabel, tv.currentTextColor)
        assertEquals(lightCell, cellColour(tv))
    }

    @Test fun `TV (d-pad), both themes - unchanged, still the themed cell`() {
        assertEquals(darkCell, cellColour(bind(darkLabel, darkCell, dpad = true)))
        assertEquals(lightCell, cellColour(bind(lightLabel, lightCell, dpad = true)))
    }

    @Test fun `label and cell are never the same colour in either theme`() {
        for ((l, c) in listOf(darkLabel to darkCell, lightLabel to lightCell)) {
            val tv = bind(l, c, dpad = false)
            assertTrue("label == cell: invisible", tv.currentTextColor != cellColour(tv))
        }
    }
}
