package com.dashieapp.Dashie.sidebar

import android.view.View
import android.widget.TextView

/**
 * The clock and weather at the TOP of the kid sidebar (R5, John 2026-10-11: "moving the time into the top left ...
 * remove the date, and also put the weather down below the time at the top of the sidebar"; canvas
 * 1rsVGodtdrDRRLzUJmWXth, R5-Menu). Kept out of SidebarStripView, which is past its size budget: the strip only
 * creates this, switches it with the kid chrome, and tints it with its icons.
 *
 * The clock is a TextClock (h:mm, no date) and ticks by itself. The weather line shows the reading JS pushed
 * ([KidSidebarWeather]) and hides while there is none. The portrait bottom bar mirrors both
 * (BottomBarController.syncFromSidebar), so a tablet that draws this never needs the web's own time line - which is
 * what lets the web drop it whenever `DashieNative.setKidSidebarWeather` exists.
 */
internal class KidSidebarClock(root: View) {
    val clock: TextView = root.findViewById(com.dashieapp.Dashie.R.id.sidebarKidClock)
    val weather: TextView = root.findViewById(com.dashieapp.Dashie.R.id.sidebarKidWeather)
    /** The weather emoji, on its own line under the temperature so it can be larger (John 10-13). */
    val weatherIcon: TextView = root.findViewById(com.dashieapp.Dashie.R.id.sidebarKidWeatherIcon)

    private var on = false
    private var last: KidSidebarWeather? = null

    /** The kid chrome went on or off (SidebarStripView.setKidTabletChrome). */
    fun setOn(on: Boolean) {
        this.on = on
        clock.visibility = if (on) View.VISIBLE else View.GONE
        paintWeather()
    }

    /** JS pushed a reading, or null for none. Main thread. */
    fun setWeather(w: KidSidebarWeather?) {
        last = w
        paintWeather()
    }

    fun tint(color: Int) {
        clock.setTextColor(color)
        weather.setTextColor(color)
    }

    private fun paintWeather() {
        val w = last
        weather.text = w?.tempText() ?: ""
        weather.contentDescription = w?.let { "${it.temp} degrees" }
        weather.visibility = if (on && w != null) View.VISIBLE else View.GONE
        weatherIcon.text = w?.icon ?: ""
        weatherIcon.visibility = if (on && w != null && w.icon.isNotEmpty()) View.VISIBLE else View.GONE
    }
}
