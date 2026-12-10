package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * White icons on a white strip (Fire, 10-10; KS). A LIGHT kid palette pushed onto a device whose dark pref is on —
 * the designed kid-tablet state (theme-applier.js skips syncAndroidDarkMode for kid themes) — was stamped with the
 * PRE-push mode ("dark"), so after a pref-reading re-tint the icons went white and row 226's guard kept the white
 * panel, believing the colour agreed with dark.
 *
 * What this proves: the CONTROLLER's order (the stamp comes from the palette, not the previous mode). It does NOT
 * prove the Fire got there in this order — those events rolled out of its log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SidebarThemeStampTest {

    private lateinit var sidebar: NativeSidebarController
    private lateinit var activity: Activity

    /** Every Callbacks method answered by name: pinned, enabled and a DARK device pref; everything else a default. */
    private fun callbacks(): NativeSidebarController.Callbacks =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NativeSidebarController.Callbacks::class.java)) { _, m, _ ->
            when (m.name) {
                "isDarkMode", "isDashBarPinned", "isSidebarEnabled" -> true
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    String::class.java -> ""
                    List::class.java -> emptyList<Any>()
                    else -> null
                }
            }
        } as NativeSidebarController.Callbacks

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, content, true)
        activity.setContentView(content)
        sidebar = NativeSidebarController(activity, callbacks(), showsDashboard = { true })
        sidebar.initialize()
        sidebar.onPinChanged(true)
    }

    private fun panelThemedColor(): Int? =
        (activity.findViewById<android.view.View>(R.id.sidebarStripPanel).background as? GradientDrawable)?.color?.defaultColor

    // Mutation: stamp setBackdropColor with the pre-push `isDarkMode` again => red (the panel stays themed white
    // under white icons).
    @Test
    fun `a light kid palette on a dark device - a later dark re-tint never leaves white icons on the white panel`() {
        sidebar.setThemeColors("""{"bgPrimary":"#FFFFFF","isDark":false}""")
        assertEquals("the light palette paints the panel white", Color.WHITE, panelThemedColor())
        sidebar.refreshTheme(true)   // a pref-reading re-tint: the device is (correctly) dark
        assertNotEquals("white icons must not sit on the themed white panel", Color.WHITE, panelThemedColor())
    }

    @Test
    fun `control - a dark palette keeps its themed panel through a dark re-tint`() {
        sidebar.setThemeColors("""{"bgPrimary":"#1E1E1E","isDark":true}""")
        sidebar.refreshTheme(true)
        assertEquals(Color.parseColor("#1E1E1E"), panelThemedColor())
    }
}
