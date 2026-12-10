package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * A CHILD popout that opens BESIDE the active popout, next to the row that opened it, while the parent stays open.
 *
 * ## Why (John, 2026-10-20, verbatim)
 * *"For the theme change in the submenu, can we open it up as a separate menu to the right instead of using that
 * submenu space again?"* Until this, [SidebarPopoutManager] held ONE popout and `togglePopout` dismissed the
 * hamburger to draw the chooser in its place. His answers to the structure's three questions:
 *  1. after a pick *"everything should close"* — the caller's pick handler dismisses the PARENT, and the parent
 *     always takes its flyout with it ([SidebarPopoutManager.dismissPopout]);
 *  2. *"to the right or replace like today if no room"* — [place] returns null and the caller falls back;
 *  3. *"build as general so we can build on it later"* — nothing here knows about themes. A caller passes a
 *     layout, the parent row, an id and a binder.
 *
 * ## 🔴 It MIRRORS; it does not assume the strip is on the left
 * The strip is placed with `Gravity.START` (`NativeSidebarController`) and the manifest sets `supportsRtl="true"`,
 * so on a right-to-left device locale the strip and its popouts sit on the RIGHT edge. That is reasoned from the
 * platform rule, not observed: we ship no RTL translations, but layout direction follows the device locale. An
 * always-right flyout would never fit there, and the fallback firing on every open would read as "the flyout is
 * broken on that tablet". So [place] tries right of the parent, then left, and only then gives up (O, 10-20).
 *
 * ## Remote control lives HERE, not in the controller (O, 2026-10-20)
 * While a flyout is open the controller hands it every popout key ([handleKey]). Up/Down/Right move through its
 * rows — the first press enters it, the same way every popout is entered — Select clicks, and Left/Back close it
 * and put focus back on the row that opened it. The next flyout inherits all of it.
 *
 * Markers: `FLYOUT: <id> opened …` · `FLYOUT: <id> no room beside the parent …` · `FLYOUT: <id> closed (…)`.
 */
class SidebarFlyout(private val activity: Activity) {

    /** Where a flyout goes. [height] is [WRAP] unless the flyout is taller than the room beside its parent. */
    data class Placement(val x: Int, val y: Int, val height: Int, val side: String)

    sealed class Result {
        data class Opened(val view: View) : Result()
        /** The same flyout was open and its row was activated again, so it closed. Not a failure. */
        object Closed : Result()
        /** No room on either side of the parent. The caller does what it did before flyouts existed. */
        object NoRoom : Result()
    }

    companion object {
        private const val TAG = "SidebarFlyout"
        private const val GAP_DP = 8
        private const val SAFE_MARGIN_DP = 16
        private const val TOP_MARGIN_DP = 8
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /**
         * Pure, so both sides and every clamp are unit-tested without a device.
         * Right of the parent first, then left of it; null when neither side has [width] free.
         * Vertically the flyout's top lines up with [rowTop], clamped between [topMargin] and the PARENT's
         * bottom — it never hangs below the menu it came from, which in portrait is the bottom bar.
         */
        fun place(
            parentLeft: Int, parentRight: Int, parentBottom: Int, rowTop: Int,
            width: Int, height: Int, screenWidth: Int,
            gap: Int, safeMargin: Int, topMargin: Int,
        ): Placement? {
            if (width <= 0 || height <= 0) return null
            val right = parentRight + gap
            val left = parentLeft - gap - width
            val (x, side) = when {
                right + width <= screenWidth - safeMargin -> right to "right"
                left >= safeMargin -> left to "left"
                else -> return null
            }
            val room = parentBottom - topMargin
            if (room <= 0) return null
            if (height > room) return Placement(x, topMargin, room, side)
            return Placement(x, rowTop.coerceIn(topMargin, parentBottom - height), WRAP, side)
        }
    }

    var id: String? = null
        private set
    var view: View? = null
        private set
    private var parent: View? = null
    private var row: View? = null

    val isOpen: Boolean get() = view?.parent != null

    private val decor: FrameLayout get() = activity.window.decorView as FrameLayout
    private fun px(dp: Int) = (dp * activity.resources.displayMetrics.density).toInt()

    /**
     * Open [layoutResId] beside [parent], lined up with [row]. Activating the same id again closes it.
     * [beforeMeasure] fills the rows BEFORE measuring, for the same reason as `togglePopout`'s: a flyout
     * measured empty is placed for its empty height.
     */
    fun open(layoutResId: Int, parent: View, row: View, id: String, beforeMeasure: (View) -> Unit): Result {
        if (this.id == id && isOpen) {
            close("its row was activated again")
            return Result.Closed
        }
        close("another flyout opened")

        val content = LayoutInflater.from(activity).inflate(layoutResId, FrameLayout(activity), false)
        beforeMeasure(content)
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val width = widthOf(content, screenWidth)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        // Not scaled yet: the caller scales it after this returns, the same way as its parent. So place it as
        // the parent is drawn (same scale, same relative pivot); reposition() re-reads its real transform.
        val h = content.measuredHeight
        val s = parent.scaleX
        val px = if (parent.width > 0) parent.pivotX / parent.width * width else 0f
        val py = if (parent.height > 0) parent.pivotY / parent.height * h else 0f
        val p = placeBeside(parent, row, width, h, screenWidth, s, px, py) ?: run {
            Log.i(TAG, "FLYOUT: $id no room beside the parent (width=$width screen=$screenWidth) - caller falls back")
            return Result.NoRoom
        }
        decor.addView(content, FrameLayout.LayoutParams(width, p.height).apply {
            leftMargin = p.x
            topMargin = p.y
        })
        // Same D-003b leak guard every popout carries: a click here must not reach HA underneath.
        content.consumeMouseButtonPresses()
        this.view = content
        this.id = id
        this.parent = parent
        this.row = row
        Log.i(TAG, "FLYOUT: $id opened ${p.side} of the parent beside ${nameOf(row)} " +
            "x=${p.x} y=${p.y} w=$width h=${content.measuredHeight}")
        return Result.Opened(content)
    }

    /** Re-place with the rendered height, or after the parent moved. Closes if there is no longer room. */
    fun reposition() {
        val content = view ?: return
        val parent = parent ?: return
        val row = row ?: return
        if (content.height <= 0) return
        val p = placeBeside(
            parent, row, content.width, content.height, activity.resources.displayMetrics.widthPixels,
            content.scaleX, content.pivotX, content.pivotY,
        ) ?: return run { close("no room beside the parent after it moved") }
        val lp = content.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.leftMargin = p.x
        lp.topMargin = p.y
        lp.height = p.height
        content.layoutParams = lp
    }

    /** Remove the flyout if one is open. Returns the row that opened it, so a caller can put focus back. */
    fun close(reason: String): View? {
        val content = view ?: return null
        val openedFrom = row
        (content.parent as? ViewGroup)?.removeView(content)
        Log.i(TAG, "FLYOUT: $id closed ($reason)")
        view = null
        id = null
        parent = null
        row = null
        return openedFrom
    }

    /** D-pad while open. Mirrors the popout handler's moves so the two feel the same under a remote. */
    fun handleKey(keyCode: Int): Boolean {
        val content = view ?: return false
        val focusables = mutableListOf<View>().also { collectPopoutFocusables(content, it) }
        val idx = focusables.indexOfFirst { it.isFocused }
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                focusables.getOrNull(if (idx <= 0) focusables.lastIndex else idx - 1)?.requestFocus()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                focusables.getOrNull(if (idx < 0 || idx >= focusables.lastIndex) 0 else idx + 1)?.requestFocus()
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (idx >= 0) focusables[idx].performClick()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BACK -> {
                close("Left/Back")?.requestFocus()
                true
            }
            else -> false
        }
    }

    /**
     * 🔴 Works in DRAWN pixels, because popouts are SCALED after layout (`applyPopoutScale`, ~1.19x on the
     * Samsung). Found on the device 2026-10-20: placed from the unscaled width, the flyout sat ~70 px INSIDE
     * the hamburger. `getLocationInWindow` already returns the drawn top-left; the drawn size is size x scale.
     * The result is converted back to layout margins through the flyout's own [scale] and pivot, so this
     * follows whatever transform is applied rather than hard-coding the controller's pivot choice.
     */
    private fun placeBeside(
        parent: View, row: View, width: Int, height: Int, screenWidth: Int,
        scale: Float, pivotX: Float, pivotY: Float,
    ): Placement? {
        val parentLoc = IntArray(2).also { parent.getLocationInWindow(it) }
        val rowLoc = IntArray(2).also { row.getLocationInWindow(it) }
        val drawn = place(
            parentLeft = parentLoc[0], parentRight = parentLoc[0] + (parent.width * parent.scaleX).toInt(),
            parentBottom = parentLoc[1] + (parent.height * parent.scaleY).toInt(), rowTop = rowLoc[1],
            width = (width * scale).toInt(), height = (height * scale).toInt(), screenWidth = screenWidth,
            gap = px(GAP_DP), safeMargin = px(SAFE_MARGIN_DP), topMargin = px(TOP_MARGIN_DP),
        ) ?: return null
        // Drawn edge = layout edge + pivot x (1 - scale), so layout edge = drawn edge - pivot x (1 - scale).
        val layoutHeight = if (drawn.height == WRAP) WRAP else (drawn.height / scale).toInt()
        val pivotYUsed = if (layoutHeight == WRAP) pivotY else pivotY / height * layoutHeight
        return Placement(
            x = (drawn.x - pivotX * (1 - scale)).toInt(),
            y = (drawn.y - pivotYUsed * (1 - scale)).toInt(),
            height = layoutHeight,
            side = drawn.side,
        )
    }

    /** The layout's declared width (e.g. 286dp), capped to the screen; a wrap_content root is measured. */
    private fun widthOf(content: View, screenWidth: Int): Int {
        val max = (screenWidth - 2 * px(SAFE_MARGIN_DP)).coerceAtLeast(px(120))
        val declared = content.layoutParams?.width ?: WRAP
        if (declared > 0) return declared.coerceAtMost(max)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return content.measuredWidth.takeIf { it > 0 } ?: max
    }

    private fun nameOf(v: View): String =
        runCatching { activity.resources.getResourceEntryName(v.id) }.getOrDefault("row")
}
