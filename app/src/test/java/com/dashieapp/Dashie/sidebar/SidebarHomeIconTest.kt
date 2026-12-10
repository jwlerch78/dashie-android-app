package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import java.lang.reflect.Proxy

/**
 * The house button wears the Smart Home mark while the widget holds it (John 10-14: "use the same icon that we have on
 * iOS instead of the HA logo"), driven through the controller's real path: JS's setEnabledViews → applyEnabledViews.
 * The mode is injected (homeShowsSmartHome); JsBridgeSmartHomeDelegate.mode's own legs cover which prefs give replace_ha.
 *
 * What a green does NOT prove: that a tablet's layout rebuild reaches setEnabledViews after a mode change (the Fire
 * window 10-14 observed the rebuild; the picture on a device is owed), nor the icon's look (SidebarSmartHomeIconRenderTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SidebarHomeIconTest {

    private lateinit var activity: Activity
    private lateinit var sidebar: NativeSidebarController
    private var replaceHa = false
    private val calls = mutableListOf<String>()

    private fun callbacks(): NativeSidebarController.Callbacks =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NativeSidebarController.Callbacks::class.java)) { _, m, _ ->
            calls += m.name
            when (m.name) {
                "isDashBarPinned", "isSidebarEnabled" -> true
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
        sidebar = NativeSidebarController(activity, callbacks(), showsDashboard = { true }, homeShowsSmartHome = { replaceHa })
        sidebar.initialize()
    }

    private val homeIcon get() = activity.findViewById<ImageView>(R.id.sidebarIconViewHomeAssistant)
    /**
     * WHICH picture a drawable is, by its rasterised ALPHA mask. Not ConstantState identity: each load gets its own state,
     * so identity said "different" even for the untouched XML icon (this test's first run - the control caught it). Alpha,
     * not color, because applyTheme recolors the icons (SRC_IN) and that must not change the answer.
     */
    private fun mask(d: Drawable): List<Boolean> {
        val n = 48
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val copy = d.constantState?.newDrawable()?.mutate() ?: d
        copy.setBounds(0, 0, n, n); copy.draw(Canvas(bmp))
        return (0 until n * n).map { android.graphics.Color.alpha(bmp.getPixel(it % n, it / n)) > 128 }
    }
    private fun state(res: Int) = mask(ContextCompat.getDrawable(activity, res)!!)
    private val homeShown get() = mask(homeIcon.drawable)

    @Test
    fun `control - the two marks are distinguishable, and the XML starts on the HA logo`() {
        assertTrue("the comparison below could not tell the two icons apart",
            state(R.drawable.ic_sidebar_smart_home) != state(R.drawable.ic_sidebar_home_assistant))
        assertTrue("the XML should start on the HA logo", homeShown == state(R.drawable.ic_sidebar_home_assistant))
    }

    // Mutation: drop the setHomeShowsSmartHome call from applyEnabledViews ⇒ red (the button keeps the HA logo).
    @Test
    fun `replace_ha - the house button shows the Smart Home mark and reads Smart Home`() {
        replaceHa = true
        sidebar.setEnabledViews(listOf("calendar", "sports", "home"))
        assertTrue("the house button still shows the HA logo", homeShown == state(R.drawable.ic_sidebar_smart_home))
        assertEquals("Smart Home", homeIcon.contentDescription)
    }

    @Test
    fun `leaving replace_ha puts the HA logo back on the next layout sync`() {
        replaceHa = true
        sidebar.setEnabledViews(listOf("calendar", "home"))
        replaceHa = false
        sidebar.setEnabledViews(listOf("calendar", "home"))
        assertTrue("the HA logo did not come back", homeShown == state(R.drawable.ic_sidebar_home_assistant))
        assertEquals("Home Assistant", homeIcon.contentDescription)
    }

    @Test
    fun `the sign-in badge still wins - a tap while HA needs a login opens the HA login, not the widget`() {
        replaceHa = true
        sidebar.setEnabledViews(listOf("calendar", "home"))
        activity.findViewById<View>(R.id.sidebarBadgeHaWarning).visibility = View.VISIBLE
        calls.clear()
        activity.findViewById<View>(R.id.sidebarBtnViewHomeAssistant).performClick()
        assertTrue("expected the HA login, got $calls", "onHaLoginRequested" in calls)
    }
}
