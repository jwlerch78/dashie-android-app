package com.dashieapp.Dashie.controlcenter

import android.app.Activity
import android.text.Spanned
import android.text.style.ClickableSpan
import android.widget.FrameLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.controlcenter.ControlCenterAdapter.CcListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Control Center crashed whenever an accessibility client (uiautomator, VoiceView on Fire OS, TalkBack) read it while
 * the trial promo row was showing (KS, Fire, vc369, 2026-10-11):
 *
 *     IndexOutOfBoundsException: setSpan (-1 ... -1) at AccessibilityNodeInfo.replaceClickableSpan
 *
 * Cause: ControlCenterOverlay builds that row as `PromoText(text, linkText = "", …)`, so the binder set a ZERO-LENGTH
 * ClickableSpan with SPAN_EXCLUSIVE_EXCLUSIVE. SpannableString keeps it; replaceClickableSpan copies the text into a
 * SpannableStringBuilder, which silently drops such a span, then asks the COPY where the span starts (-1) and sets a
 * replacement there. A crash on a kid tablet with no overlay permission leaves it dark (no background relaunch), so an
 * accessibility user opening the Control Center turned the tablet off.
 *
 * These legs build the node the same way an a11y client does: createAccessibilityNodeInfo() on the bound TextView.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CcAccessibilitySpanTest {

    private fun bound(item: CcListItem, textId: Int): TextView {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val adapter = ControlCenterAdapter { }
        adapter.submitList(listOf(item))
        val parent = FrameLayout(activity)
        val vh = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0))
        adapter.onBindViewHolder(vh, 0)
        return vh.itemView.findViewById(textId)
    }

    private fun clickableSpans(tv: TextView): Int =
        (tv.text as? Spanned)?.getSpans(0, tv.text.length, ClickableSpan::class.java)?.size ?: 0

    @Test
    fun `the trial promo row (empty link) survives an accessibility read`() {
        // Exactly what ControlCenterOverlay.kt adds for the trial promo.
        val tv = bound(CcListItem.PromoText("Your free trial ends in 3 days.", "", "", highlighted = true), R.id.ccPromoText)
        val node = tv.createAccessibilityNodeInfo()   // threw IndexOutOfBounds before the fix
        assertEquals("Your free trial ends in 3 days.", node.text?.toString())
        assertEquals("an empty link must not leave a zero-length span behind", 0, clickableSpans(tv))
    }

    @Test
    fun `a promo row WITH a link keeps its clickable span (the fix must not pass by deleting links)`() {
        val tv = bound(CcListItem.PromoText("Try more. ", "Learn how", "open_x"), R.id.ccPromoText)
        assertEquals(1, clickableSpans(tv))
        assertNotNull(tv.createAccessibilityNodeInfo().text)
    }

    @Test
    fun `a section header whose subtitle ends in a dash (empty link) survives an accessibility read`() {
        val tv = bound(CcListItem.SectionHeader("Voice", subtitle = "Off — ", subtitleAction = "open_voice"), R.id.ccSectionHeader)
        assertNotNull(tv.createAccessibilityNodeInfo().text)
        assertEquals(0, clickableSpans(tv))
    }

    @Test
    fun `a section header with a real link keeps it`() {
        val tv = bound(CcListItem.SectionHeader("Voice", subtitle = "Off — Turn on", subtitleAction = "open_voice"), R.id.ccSectionHeader)
        assertEquals(1, clickableSpans(tv))
        assertNotNull(tv.createAccessibilityNodeInfo().text)
    }
}
