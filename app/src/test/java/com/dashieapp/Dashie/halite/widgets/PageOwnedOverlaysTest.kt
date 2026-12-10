package com.dashieapp.Dashie.halite.widgets

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * D-264: a family page's rotator strip re-appeared over the kid menu after a Family -> Kid reload, because the gate
 * re-shows every still-registered FULL_ONLY view when the new page sets FULL. Each leg names its mutation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PageOwnedOverlaysTest {

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** The family page's state: FULL mode, one rotator strip placed for slot_004. */
    private fun familyPage(): Triple<FrameLayout, NativeWidgetVisibilityGate, MutableMap<String, RotatorPillsController>> {
        val ctx = RuntimeEnvironment.getApplication()
        val root = FrameLayout(ctx)
        val gate = NativeWidgetVisibilityGate()
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.FULL)
        val map = mutableMapOf<String, RotatorPillsController>()
        map["slot_004"] = RotatorPillsController(ctx, root, { null }, gate, "slot_004").also { it.setBounds(927, 79, 347, 370) }
        idle()
        return Triple(root, gate, map)
    }

    private fun visibleStrips(root: FrameLayout) =
        (0 until root.childCount).map { root.getChildAt(it) }.count { it is RotatorViewStrip && it.visibility == View.VISIBLE }

    // POSITIVE CONTROL: without the clear, the bug reproduces. If this leg stops failing-to-hide, the harness no longer
    // models the defect and the next leg proves nothing.
    @Test fun `without the clear, the new page's FULL re-shows the old page's strip (the bug)`() {
        val (root, gate, _) = familyPage()
        assertEquals("the family page shows its strip", 1, visibleStrips(root))
        gate.onTopLevelNavigationStarted(); idle()
        assertEquals("hidden during the reload", 0, visibleStrips(root))
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.FULL); idle()
        assertEquals("...and back on the kid page", 1, visibleStrips(root))
    }

    // Mutation: drop the clear from the page-start path (or the remove() inside it) -> red.
    @Test fun `with the clear, the new page's FULL shows no strip and the controller is forgotten`() {
        val (root, gate, map) = familyPage()
        gate.onTopLevelNavigationStarted()
        val cleared = PageOwnedOverlays.clearRotatorBars(map) { it.remove() }
        idle()
        gate.setUiMode(NativeWidgetVisibilityGate.UiMode.FULL); idle()
        assertEquals(listOf("slot_004"), cleared)
        assertTrue("controller map must be empty so the new page creates its own", map.isEmpty())
        assertEquals(0, visibleStrips(root))
        assertEquals("the strip's views are detached", 0, (0 until root.childCount).count { root.getChildAt(it) is RotatorViewStrip })
    }

    // The fix only runs if BOTH page-start bodies call it. They're a declared hand-copy (MainWebViewRecreation:
    // "Bodies are copied from the bootstrap/activity sites"); a fix in one is the D-168 shape.
    // Mutation: delete the call from either file -> red, naming it.
    @Test fun `both onPageLoadStarted bodies call clearOnNavigation after dropping the gate`() {
        for (f in listOf("MainWebViewBootstrap.kt", "MainWebViewRecreation.kt")) {
            val src = File("src/main/java/com/dashieapp/Dashie/$f").readText()
            val body = src.substring(src.indexOf("onPageLoadStarted = {"))
            val gate = body.indexOf("onTopLevelNavigationStarted()")
            val clear = body.indexOf("PageOwnedOverlays.clearOnNavigation(")
            assertTrue("$f: clearOnNavigation missing from onPageLoadStarted", clear >= 0)
            assertTrue("$f: clear must follow the gate drop (gate=$gate clear=$clear)", gate in 0 until clear)
        }
    }

    // The kid-boot path WRAPS the handler; the clear runs there only because the wrapper calls `previous` first.
    // Mutation: the wrapper stops calling previous -> red.
    @Test fun `the kid-boot wrapper still runs the original page-start handler first`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/kidboot/KidBootCoordinator.kt").readText()
        assertTrue(Regex("onPageLoadStarted\\s*=\\s*\\{\\s*previous\\?\\.invoke\\(\\)").containsMatchIn(src))
    }
}
