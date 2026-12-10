package com.dashieapp.Dashie.sidebar

import android.util.Log

/**
 * The kid-tablet part of the native sidebar (kid-tablet plan
 * `.reference/build-plans/20260927_KID_TABLET_DASHBOARD_SHELL.md` §7b, IU mockup v4). Kept OUT of
 * NativeSidebarController, which is past its file-size budget: that controller only calls in here.
 *
 * - **Device-keyed chrome (John's ruling 13):** on a kid-tablet DEVICE the hamburger is replaced by
 *   "My stuff" and the person switcher for WHOEVER is acting ([apply]).
 * - **Control Center (John's M1):** a kid may open it only on a kid-tablet DASHBOARD
 *   ([controlCenterAllowed] → KidTabletGate.allowsAction), which is the Parents route out.
 * - **Who is acting** (John, 2026-10-07): the switcher is that kid's avatar with their name under it
 *   ([setPerson], from JS's setKidSidebarPerson, contract row 190).
 * - **The two buttons open JS surfaces** on the dashboard: `window.dashieKidTablet.showMenu()` (My
 *   stuff) and `.showSwitcher()` ("Who's using Dashie?", U's picker incl. grown-ups). Installed by
 *   js/core/initialization/kid-tablet-boot.js. Feature-detected: absent (an old webapp) is a DROP.
 */
internal class KidSidebarChrome(
    private val isKidRole: () -> Boolean,
    private val isKidTabletDevice: () -> Boolean,
    private val webViewProvider: () -> android.webkit.WebView? = { null }
) {
    /** Gate for Control Center opened from anywhere other than the hamburger funnel (the JS bridge). */
    fun controlCenterAllowed(source: String): Boolean {
        val ok = KidTabletGate.allowsAction(
            HamburgerPopout.HamburgerAction.CONTROL_CENTER, isKidRole(), isKidTabletDevice())
        if (!ok) Log.w(TAG, "DROP: KIDGATE refused CONTROL_CENTER from $source - kid profile active, not a kid-tablet dashboard")
        return ok
    }

    fun wireButtons(strip: SidebarStripView, onInteraction: () -> Unit) {
        strip.btnKidMenu.setOnClickListener { onInteraction(); callJs("showMenu", "My stuff") }
        // Dashie Kids' Home (John 10-20). Only the dashboard page defines showHome; a page without it logs the DROP below.
        strip.btnKidHome.setOnClickListener { onInteraction(); callJs("showHome", "Home") }
        strip.btnKidSwitcher.setOnClickListener { onInteraction(); callJs("showSwitcher", "switcher") }
        strip.kidSwitcherName.setOnClickListener { onInteraction(); callJs("showSwitcher", "switcher") }
    }

    /** Who is acting, kept so a rebuilt strip shows them again ([apply]). */
    private var person: KidSidebarPerson? = null

    /** JS said who is acting (DashieNative.setKidSidebarPerson, contract row 190). Main thread. */
    fun setPerson(json: String?, strip: SidebarStripView?) {
        person = KidSidebarPerson.parse(json)
        Log.i(TAG, "KIDSIDEBAR: person ${person?.name?.ifEmpty { "<unnamed>" } ?: "<none>"} strip=${strip != null}")
        strip?.setKidPerson(person)
    }

    /** The last weather JS pushed, kept so a rebuilt strip shows it again ([apply]). */
    private var weather: KidSidebarWeather? = null

    /** JS pushed the weather it shows (DashieNative.setKidSidebarWeather, contract row "KID SIDEBAR WEATHER"). Main thread. */
    fun setWeather(json: String?, strip: SidebarStripView?) {
        weather = KidSidebarWeather.parse(json)
        Log.i(TAG, "KIDSIDEBAR: weather ${weather?.let { "${it.icon} ${it.tempText()}" } ?: "<none>"} strip=${strip != null}")
        strip?.kidClock?.setWeather(weather)
    }

    private fun callJs(method: String, what: String) {
        val wv = webViewProvider() ?: run {
            Log.w(TAG, "DROP: KIDTABLET $what tapped - no dashboard WebView")
            return
        }
        wv.post {
            wv.evaluateJavascript(
                // BUNDLE-EXEMPT: dashieKidTablet — installed by the webapp's kid-tablet-boot.js on the DASHBOARD
                // shell. The kid buttons are meant to be visible only there; a sign-out that reloads the KIOSK shell
                // left them showing until SignOutUiReset.resetKidState (2026-10-06), so in kiosk this reads 'missing'.
                "(function(){ var k = window.dashieKidTablet; " +
                    "if (k && typeof k.$method === 'function') { k.$method(); return 'ok'; } return 'missing'; })()"
            ) { result ->
                if (result?.contains("missing") == true) {
                    Log.w(TAG, "DROP: KIDTABLET $what tapped - window.dashieKidTablet.$method absent (old webapp?)")
                }
            }
        }
    }

    /** Swap the hamburger for the kid buttons (or back). The caller re-applies the strip tier. */
    fun apply(strip: SidebarStripView?) {
        val on = isKidTabletDevice()
        Log.i(TAG, "KIDGATE: kid-tablet chrome ${if (on) "ON (My stuff + switcher, strip tier)" else "off"}")
        strip?.setKidTabletChrome(on)
        strip?.setKidPerson(person)
        strip?.kidClock?.setWeather(weather)
    }

    companion object {
        private const val TAG = "KidSidebarChrome"
    }
}
