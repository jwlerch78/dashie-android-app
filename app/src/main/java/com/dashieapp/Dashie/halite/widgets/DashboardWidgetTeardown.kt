package com.dashieapp.Dashie.halite.widgets

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * **The one way to take the dashboard's native widgets off a device (board D-011 / D-018).**
 *
 * The weather and photo cards are Kotlin views the JS dashboard positions. When a device stops
 * showing that dashboard — sign-out, account delete, or a switch into the kiosk shell — they
 * have to go. Three call sites did that by hand and **disagreed about the list**: account-delete
 * removed all three, the kiosk-shell load removed only photos, and sign-out removed none at all.
 *
 * Sign-out is the one John reported (09-09, Fire TV `.41`): the previous account's weather and
 * photo cards stayed painted over the signed-out kiosk screen. That path only ever *hid* them,
 * via [SignOutUiReset] forcing the gate to OFF — and hiding is weaker than removal in two ways
 * that matter here. A hidden card is still built, still holds its slideshow and photo source,
 * and still reappears the moment anything re-asserts visibility; and the hide only reaches
 * widgets that are currently **registered** with that gate instance, so a widget registered
 * against a stale gate, or unregistered by an earlier `setVisible(false)` (D.50), never hears it.
 * Removal does not depend on gate membership.
 *
 * So every site calls this instead. Removal is idempotent — each controller's `removeWidget()`
 * no-ops when it holds no view — so calling it on a device with no dashboard widgets is free.
 *
 * Loud on purpose, and in [PersistentLog] rather than `Log.i` (board D-029): the whole reason
 * John's report could not be settled is that every line in this path was logcat-only, so a
 * diagnostics upload taken afterwards said nothing about what the widgets did.
 */
object DashboardWidgetTeardown {

    private const val TAG = "WIDGETS"

    /**
     * Remove the dashboard's native widgets. [reason] names the path, so an uploaded log says
     * which transition ran the teardown — and, by its absence, which one did not.
     *
     * ⚠️ **The count is REMOVALS, not controllers — and it was the other way round for one day.**
     * The first version of this line counted the controllers that were merely non-null, which is
     * *wiring*, and wiring is three on every device that has ever shown a dashboard. On 09-17 a
     * Fire TV capture read `removed 3 controller(s)` on sign-out and was taken — by O and very
     * nearly by me — as proof that three cards had been on screen and were torn down. It proved
     * only that three controller objects existed. What exposed it was the capture's own duplicate
     * lines: the *second* firing of one event also read 3, and by then there was provably nothing
     * left to remove. ⇒ a number that cannot go down cannot be evidence. `removeWidget()` now
     * returns whether it actually held a view, and both figures are printed so the pair is legible:
     * `removed 0 of 3 wired` is the vacuous case, stated rather than disguised.
     */
    fun removeAll(
        photo: PhotoWidgetController?,
        weatherDaily: WeatherWidgetController?,
        weatherHourly: WeatherWidgetController?,
        reason: String
    ) {
        val wired = listOfNotNull(
            photo?.let { "photos" },
            weatherDaily?.let { "weather_daily" },
            weatherHourly?.let { "weather_hourly" }
        )
        // Each call reports whether it actually held a view, so the line below counts REMOVALS.
        val removed = listOfNotNull(
            "photos".takeIf { photo?.removeWidget() == true },
            "weather_daily".takeIf { weatherDaily?.removeWidget() == true },
            "weather_hourly".takeIf { weatherHourly?.removeWidget() == true }
        )
        PersistentLog.info(
            TAG,
            "WIDGETTEARDOWN: $reason — removed ${removed.size} of ${wired.size} wired: " +
                "[${removed.joinToString(", ").ifEmpty { "nothing was on screen" }}] " +
                "wired=[${wired.joinToString(", ").ifEmpty { "none" }}]"
        )
    }
}
