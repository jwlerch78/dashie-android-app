package com.dashieapp.Dashie.halite.preferences

import android.content.Context

/**
 * Per-device-class DEFAULT for the calendar's `hours_to_show` (vertical density of the timed grid).
 *
 * John, 2026-09-30, verbatim: *"Hours default should be 12 for the tv and mios and 10 for smaller
 * displays"*. The class rule is [DeviceSizeClass], shared with [WidgetFontScaling]; this object is
 * only the class→value map.
 *
 * 🔑 A DEFAULT ARGUMENT, NOT A MIGRATION — same as [WidgetFontScaling]. Passed to
 * `prefs.getString(KEY, …)`, so a device someone deliberately set keeps its value, and John's own
 * devices (which already hold explicit 10 from the review) see no change. It exists so a NEW, RESET
 * or ADDITIONAL device arrives correct.
 *
 * ── Why "auto" is the fall-through, when the font rule's fall-through is a NUMBER ─────────────────
 *
 * 🔴 O ruled this on 2026-09-30 and the reasoning is worth keeping, because the blunt reading of
 * John's sentence ("10 for smaller displays") would make **10** the fall-through and that is the
 * wrong shape:
 *   1. It would INVERT the safety property inside a change that relies on it. [WidgetFontScaling]'s
 *      fall-through is *the unchanged value* — that is what makes it safe on unmeasured hardware. Two
 *      adjacent per-device defaults with opposite safety semantics invite the next reader to "make
 *      them consistent" in whichever direction they read first.
 *   2. `"auto"` is WORKING BEHAVIOUR, not a null. Moving an Echo Show off a functioning default onto
 *      a guessed constant is a regression with no requester — John asked for TV/Mio 12 and his
 *      smaller displays 10; he did not ask for "every unmeasured device 10".
 *   3. It costs almost nothing: the Mio already had to be matched POSITIVELY (it is not on the
 *      unchanged value here), so positive matching was required regardless. Fire and Samsung are the
 *      same pattern a second time, not new machinery.
 * ⇒ Every value below is reached by a positive band match. [DeviceSizeClass.UNKNOWN] keeps `"auto"`.
 *
 * ── Why this one is not a correction layer, unlike the font default ──────────────────────────────
 *
 * 🔑 `hoursToShow` is the ONLY size lever in the app that is OUTCOME-specified rather than
 * factor-specified. Every other knob multiplies an invisible per-device base (see the `baselineZoom`
 * note in [WidgetFontScaling]); this one names the result and the renderer solves for the pixels —
 * `calendar-weekly.js` computes `scale = (viewport / n) / 30`. So it self-normalises against pane
 * size, widget zoom and `baselineZoom` alike: **12 hours is 12 hours on a Fire and on a 32" Mio.**
 * That is why the numbers here are small and legible while the font numbers needed a convergence
 * table to explain, and it is the property to preserve if these levers are ever reworked.
 */
object CalendarHoursDefault {

    /** The existing working behaviour: a fixed 30 px/hour, however many that fits. */
    const val AUTO = "auto"

    /** Distance-viewed screens — TV and the Mio wall panels. */
    const val DISTANCE_HOURS = "12"

    /** Hand-held / desk-distance tablets — Fire and Samsung. */
    const val TABLET_HOURS = "10"

    /** The default for this device. */
    fun defaultFor(context: Context): String = forClass(DeviceSizeClass.of(context))

    /** Pure form, for tests and for deriving from a known class. */
    fun defaultForConfig(smallestScreenWidthDp: Int, densityDpi: Int): String =
        forClass(DeviceSizeClass.ofConfig(smallestScreenWidthDp, densityDpi))

    /**
     * Class → hours default.
     *
     * ⚠️ [DeviceSizeClass.MIO_PANEL] sits with [DeviceSizeClass.TV] here and with UNKNOWN in
     * [WidgetFontScaling]. That is not an inconsistency: the Mio is distance-viewed (so it wants the
     * TV's sparser grid) while already carrying `baselineZoom` 1.8 (so it wants no extra font). The
     * two settings group the same device differently because they answer different questions.
     */
    fun forClass(cls: DeviceSizeClass): String = when (cls) {
        DeviceSizeClass.TV, DeviceSizeClass.MIO_PANEL -> DISTANCE_HOURS
        DeviceSizeClass.FIRE_TABLET, DeviceSizeClass.LARGE_TABLET -> TABLET_HOURS
        DeviceSizeClass.UNKNOWN -> AUTO
    }
}
