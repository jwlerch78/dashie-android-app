package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Rows 183 / 205 — **the popout aligns to the strip's own bottom. The clamp this class used to
 * enforce is REVERTED (2026-09-07), and the legs that enforced it were the premise checking
 * itself.**
 *
 * ## 🔴 Read this before re-adding anything
 *
 * For four rounds this class asserted *"the popout ends INSIDE the window"* and *"the last row is
 * fully inside the window"*, and it was green every time. **Those greens carried no information.**
 * The tests were written under the same unstated premise as the code they guarded — **that the
 * bottom band of the screen, where the system bars sit, is dead space no finger can reach** — so
 * they could only ever agree with it. A fixture that shares the implementation's assumption cannot
 * falsify it; here the assumption was not about a data format but about *the physical device*, and
 * nothing in a JVM test could have contradicted it.
 *
 * 📌 **The transferable lesson, and it generalises well past popouts: a test written to confirm a
 * design cannot falsify that design.** Rule 9 asks that an assertion be shown failing; these could
 * be shown failing, and were — for the wrong reason, because the injection and the test shared the
 * premise too.
 *
 * ## What was actually measured, 2026-09-07
 *
 * | device | reading |
 * |---|---|
 * | **Samsung `R9JT10FWLQE`** | John's finger, `TAP-DOWN at (1043,1137)` — **9 px beyond that device's own declared `app=1128` frame** — delivered to the app |
 * | **Fire `GN43T4035025014Q`** | John's finger, `TAP-DOWN at (719,763)` — **27 px inside the 64-px band** — delivered to the app |
 * | corroboration | four injected `input tap`s at y=770/795 on the Fire, agreeing with his finger |
 *
 * Every one of those taps sat in a region the inset APIs called untouchable (`tappableBottom` 64 /
 * 72). **All of them reached the app.** So the band is live on both devices, the Control Center row
 * N measured at 3 px was *drawn* clipped rather than made unreachable, and **a centre tap on it
 * would have worked from the start.**
 *
 * ⚠️ **Cost of the premise: six rounds, one user-visible regression (round 5 took ~60 px of live
 * touch area off John's daily device), and zero underlying bugs.** Row 183 was opened from a
 * synthetic rig state, never reproduced by a user, and its own row still said *"not established
 * whether this is a real product gap."* John: ***"we were chasing a UI bug when that UI has been
 * tested by actual human hands for months."***
 *
 * **Before any future clamp: get a `TAP-DOWN` in the band, on the device you care about.** The
 * diagnostics in `SidebarPopoutManager` are left in place so that costs one log line.
 *
 * ---
 *
 * ### The fixture below is UNCHANGED and still models the device faithfully
 *
 * What follows is the original characterisation, kept because the geometry it reproduces is real —
 * only the conclusion drawn from it was wrong.
 *
 * Row 183 — the strip is laid out taller than the window it lives in.
 *
 * Measured on N's HA-only Fire tablet (log + `evidence-N-s8-row183-popout-collapsed-20260906.xml`):
 * the window is **736** px; `sidebarStripPanel`'s LAYOUT height is **778** (its dump bounds are
 * clipped to `[0,11][78,736]`, but the log's `stripBot=789` gives the real one). So the alignment
 * bottom sat **53 px outside the parent**, and a row in `popout_hamburger.xml` is **52 px**: the
 * clipped band was exactly one row. The last row is Control Center — the primary action, after the
 * divider — which reported `[88,733][412,736]`, 3 px tall, icon and label 0×0. Nothing could be
 * tapped there; a centre tap hit the backdrop and dismissed the menu, and on an HA-only device that
 * was the last route into Settings.
 *
 * The arithmetic closes to the pixel: CC row `733..785`, +4 px bottom padding = **789** = the
 * alignment bottom; visible slice `736 − 733` = **3**.
 *
 * ## What this pins, and what it deliberately does not
 *
 * The property is **containment**: whatever the strip's layout height claims, the popout ends
 * inside the view it was added to. That is asserted on the OUTCOME — the popout's bottom edge —
 * rather than on the clamp helper, because a helper that returns the right number and is not
 * consulted is this codebase's recurring failure.
 *
 * It does NOT pin the strip panel being taller than its window; that is the upstream cause, it
 * belongs to `NativeSidebarController`, and it gets its own unit. Clamping is correct regardless.
 *
 * ## How the fixture makes the visible frame differ from the views — and what it cannot reach
 *
 * `ShadowView.setWindowVisibleDisplayFrame` **does not exist in Robolectric 4.14.1** (checked
 * against the resolved `shadows-framework` jar; `ShadowViewRootImpl` has no visible-frame setter
 * either). What Robolectric DOES honour was measured rather than assumed, with a throwaway probe:
 *
 * ```
 * PROBE183 [qualifiers-h736dp] decorH=800 contentH=800 frame=Rect(0,0-1280,736) frameBottom=736
 *                              rootWindowInsets=present insetBottom=0 displayMetrics=1280x736
 * PROBE183 [default]           decorH=800 contentH=800 frame=Rect(0,0-320,470)  frameBottom=470
 * ```
 *
 * So `getWindowVisibleDisplayFrame` tracks the **display**, and `@Config(qualifiers=…)` sets it.
 * The class is therefore configured `w1280dp-h736dp` (density 1.0, so dp == px) while the decor and
 * `android.R.id.content` are explicitly laid out at **800**. That reproduces the one distinction
 * rounds 1 and 2 both missed: **the frame says 736 and every view says 800.**
 *
 * ⚠️ **Two honest limits, stated because a green here must not be read as more than it is:**
 *  1. On the device the display is 800 and the frame is 736; here the display *is* 736. Robolectric
 *     cannot express that divergence. What the leg pins is that the code reads the FRAME and not a
 *     VIEW HEIGHT — which is exactly the bug — not that it would compute 736 from an 800-px display.
 *  2. `rootWindowInsets` is present but reports `systemBars().bottom == 0` (measured above), so
 *     **the `decorH − insetBottom` half of `usableBottom()` is NOT covered by this fixture.** It is
 *     a second, independent reading kept because the two disagree on some OEMs; only the frame half
 *     is under test. Do not cite this class as proof of the inset path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h736dp")
class PopoutAlignmentBottomTest {

    private lateinit var activity: Activity
    private lateinit var decor: ViewGroup
    private lateinit var anchor: View
    private lateinit var manager: SidebarPopoutManager

    /** N's device, to scale: a window shorter than the strip that is laid out inside it. */
    private val windowH = 736           // android.R.id.content — the USABLE area
    private val screenH = 800           // the decor: the whole screen, system bars included
    private val stripLayoutH = 778      // → alignment bottom 789: inside the decor, below the usable area
    private val stripTop = 11

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        decor = activity.window.decorView as ViewGroup
        // 🔴 The decor is the WHOLE SCREEN (800) and the usable content area is 736 — the 64px
        // difference is the system bars. This is the shape my first fix missed: it clamped to the
        // decor, so 789 < 800 never tripped, the DROP never printed, and N's device came back
        // byte-identically broken. The fixture now carries the difference so the leg can see it.
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 1280, screenH)
        // 🔴 ROUND 3. The content view is laid out at the FULL SCREEN (800), not at 736 — this app
        // draws behind the system bars, so `android.R.id.content` measures 800 on the real device
        // too. That is what made round 2 fail: I clamped to the content view, min(800,800) never
        // bit, and 789 sailed through a second time. `dumpsys window` on N's tablet: cur=1280x800,
        // app=1280x736; the 64px between them is the nav bar and NO VIEW'S HEIGHT CARRIES IT.
        activity.findViewById<View>(android.R.id.content).let {
            it.measure(
                View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY)
            )
            it.layout(0, 0, 1280, screenH)
        }
        anchor = View(activity).also {
            decor.addView(it, FrameLayout.LayoutParams(78, 14))
            it.layout(0, 722, 78, 736)
        }
        manager = SidebarPopoutManager(activity)
    }

    /** A strip laid out TALLER than the window it lives in — N's measured shape. */
    private fun overflowingStrip(): View = View(activity).also {
        decor.addView(it, FrameLayout.LayoutParams(78, stripLayoutH))
        it.layout(0, stripTop, 78, stripTop + stripLayoutH)   // bottom = 789, window = 736
    }

    private fun openOn(strip: View, id: String): View {
        val content = manager.togglePopout(
            R.layout.popout_hamburger, anchor, strip, id,
            SidebarPopoutManager.Alignment.BOTTOM
        )
        assertNotNull("the popout must open — nothing below means anything otherwise", content)
        // ⚠️ bind() is NOT optional in this fixture, and the rule-9 injection is what proved it.
        // Straight from the inflater BOTH sections are visible, so the locked section sits AFTER
        // the Control Center row and CC is not the last visible child — the very property the
        // defect is about. Without this call the containment leg passed under the injection: a
        // fixture that does not reproduce the device's shape cannot fail for the device's reason.
        HamburgerPopout {}.bind(content!!, isLocked = false, isPinned = true, layoutMode = "kiosk")
        content.measure(
            View.MeasureSpec.makeMeasureSpec(286, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
        return content
    }

    /** A descendant's bottom edge expressed in the popout root's coordinates. */
    private fun bottomWithinRoot(view: View, root: View): Int {
        var y = view.bottom
        var p = view.parent
        while (p is View && p !== root) { y += p.top; p = p.parent }
        return y
    }

    private fun requestedBottom(v: View): Int {
        val lp = v.layoutParams as FrameLayout.LayoutParams
        val h = if (lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) v.measuredHeight else lp.height
        return lp.topMargin + h
    }

    @Test fun `the fixture reproduces the device's divergence — frame 736, every view 800`() {
        // 🔴 THE FIXTURE'S OWN POSITIVE CONTROL, and it is the leg rounds 1 and 2 never had.
        // Both of those fixtures were internally consistent and simply did not contain the
        // distinction the bug lives in, so their greens meant "not looked". If this leg ever goes
        // red, every other green in this class is void — the fixture stopped modelling the device.
        val frame = android.graphics.Rect()
        decor.getWindowVisibleDisplayFrame(frame)

        assertEquals("the visible frame must be the USABLE area (the app frame on N's tablet)",
            windowH, frame.bottom)
        assertEquals("the decor must be the WHOLE SCREEN — round 1 clamped here and never bit",
            screenH, decor.height)
        assertEquals("the content view must ALSO be the whole screen — round 2 clamped here and " +
            "never bit either; this app draws behind the system bars",
            screenH, activity.findViewById<View>(android.R.id.content).height)
        assertTrue("the two must actually differ, or nothing below discriminates",
            frame.bottom < decor.height)
    }

    @Test fun `the fixture really does put the strip outside the window`() {
        // Without this the assertions below could pass for the wrong reason — on a strip that
        // fits, every placement is already inside the parent.
        val strip = overflowingStrip()
        assertTrue("strip bottom (${stripTop + stripLayoutH}) must exceed the window ($windowH)",
            stripTop + stripLayoutH > windowH)
    }

    @Test fun `the popout aligns to the strip's own bottom, band or no band`() {
        // 🔴 THE REVERT'S LEG, and it asserts the OPPOSITE of what this class asserted for four
        // rounds. See the class KDoc: the three legs that used to stand here were the premise
        // checking itself.
        val content = openOn(overflowingStrip(), "hamburger")
        manager.repositionActivePopout()

        val bottom = requestedBottom(content)
        assertEquals(
            "the popout must end at the strip's own bottom (${stripTop + stripLayoutH}). Clamping " +
                "it to $windowH is what took ~60px of LIVE touch area off John's Samsung — a real " +
                "regression, shipped to defend against a dead band that does not exist.",
            stripTop + stripLayoutH, bottom
        )
    }

    @Test fun `the last row keeps its full height rather than being clamped away`() {
        // The OUTCOME in the user's terms, inverted with the premise. The Control Center row now
        // ends BELOW the visible frame — and that is CORRECT, because a finger lands there:
        // measured 2026-09-07 on both devices (Fire (719,763), Samsung (1043,1137), John's own
        // hand, plus four injected taps agreeing on the Fire).
        val content = openOn(overflowingStrip(), "hamburger")
        manager.repositionActivePopout()

        val cc = content.findViewById<View>(R.id.popoutItemControlCenter)
        assertNotNull("the Control Center row must exist in the inflated layout", cc)
        val lp = content.layoutParams as FrameLayout.LayoutParams
        // ⚠️ `cc.bottom` is relative to its PARENT (popoutUnlockedSection), not to the popout root
        // — the 78-px difference is the logo wrapper above the section. Summing the chain is the
        // only way to get the row's position in the popout.
        val ccBottomInWindow = lp.topMargin + bottomWithinRoot(cc, content)
        assertTrue(
            "the Control Center row must reach past the ${windowH}px frame ($ccBottomInWindow) — " +
                "that band is touchable, and clamping it back was the regression",
            ccBottomInWindow > windowH
        )
    }

    @Test fun `no window-derived quantity is used as a bound any more`() {
        // 🔴 The regression leg for ALL FOUR wrong rounds, and it is one leg because they failed
        // the same way: each picked a different quantity (decor 800, content view 800, visible
        // frame 736, ignVis-derived 736, tappable-derived 736) and clamped to it. The fixture keeps
        // the divergence that made them look different from each other precisely so this leg can
        // assert that NONE of them is consulted now.
        assertEquals("the content view is the full screen — round 2's trap, still reproduced",
            screenH, activity.findViewById<View>(android.R.id.content).height)
        assertTrue("and the alignment bottom still sits below the visible frame, so a clamp to " +
            "ANY of them would still bite if one were re-added",
            stripTop + stripLayoutH in (windowH + 1)..screenH)

        val content = openOn(overflowingStrip(), "hamburger")
        manager.repositionActivePopout()

        assertEquals("clamped to the frame this would be $windowH; it must be the strip's own " +
            "bottom instead", stripTop + stripLayoutH, requestedBottom(content))
    }

    @Test fun `a strip that FITS is not moved`() {
        // The negative control: the clamp must be a no-op wherever the old behaviour was correct,
        // or every other device's popout placement shifts under it.
        val fitting = View(activity).also {
            decor.addView(it, FrameLayout.LayoutParams(78, 600))
            it.layout(0, 11, 78, 611)
        }
        val content = openOn(fitting, "hamburger-fits")
        manager.repositionActivePopout()

        val lp = content.layoutParams as FrameLayout.LayoutParams
        val h = if (lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) content.measuredHeight else lp.height
        assertTrue("a fitting strip must still bottom-align to the strip (611), unchanged — " +
            "got ${lp.topMargin + h}", lp.topMargin + h == 611)
    }
}
