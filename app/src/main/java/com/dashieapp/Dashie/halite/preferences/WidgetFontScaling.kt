package com.dashieapp.Dashie.halite.preferences

import android.content.Context

/**
 * Per-device-class DEFAULT for `widget_font_size` (the web widgets' `--widget-font-scale`).
 *
 * John, 2026-09-29, verbatim across two messages: *"I don't want 100 to be 150 on every device"* and
 * *"Mio 32 and 15 and tv devices don't change from what 100 is today. How can we land fire tablet and
 * Samsung in the vicinity of what I suggested?"* — Fire ≈150, Samsung ≈120, and **everything else
 * byte-for-byte unchanged.**
 *
 * The size/density rule itself now lives in [DeviceSizeClass], shared with [CalendarHoursDefault]
 * (2026-09-30). This object is only the class→value map. Read [DeviceSizeClass] for why the rule uses
 * two axes and why pixel count would mis-order these devices.
 *
 * 🔑 THIS IS A DEFAULT ARGUMENT, NOT A MIGRATION. It is passed to `prefs.getInt(KEY, …)`, so it
 * applies only where the pref was never written. A device someone deliberately set keeps its value —
 * which is precisely what John asked for. Nothing is rewritten and nothing migrates.
 *
 * ⚠️ SO IT IS UNOBSERVABLE ON THE DEVICES IT WAS DESIGNED FOR, AND THAT IS CORRECT.
 * On 2026-09-29 the Fire already held an explicit 150 and the Samsung an explicit 120 — exactly the
 * values derived here — so installing this changes nothing visible on either. What it buys is that a
 * NEW, RESET or ADDITIONAL device of those classes arrives correct without anyone touching Settings.
 * A future reader seeing "no effect" has not found a regression. (O caught this; the screens were
 * measured and nobody had checked whether anything was listening.)
 *
 * 🔴 THESE VALUES ARE A CORRECTION LAYER ON A JS-SIDE ZOOM, AND DO NOT STAND ALONE (found 2026-09-30,
 * recorded because it is load-bearing and was in nobody's documentation). `core-initializer.js`
 * applies a per-iframe `baselineZoom` before any of this: 1.0 TV / 1.1 Fire / 1.5 Samsung / 1.8 Mio.
 * The EFFECTIVE text scale is the product:
 * ```
 *   Fire     1.1 × 1.50 = 1.65
 *   Samsung  1.5 × 1.20 = 1.80
 *   Mio      1.8 × 1.00 = 1.80
 *   TV       1.0 × 1.00 = 1.00
 * ```
 * The tablets CONVERGE — that is what John was tuning for, not the raw numbers here. ⚠️ So anyone
 * "simplifying" either lever alone breaks the convergence: raising Mio's font to match the Samsung's
 * 120 would take the Mio to 2.16, not to parity. Change the two together or not at all.
 * (Also undocumented and relevant: `baselineZoom` is computed ONCE at boot off `window.innerWidth`
 * with no resize listener, so a Samsung booted portrait gets 1.1 instead of 1.5 — a ~27 % text
 * difference by pose at boot. A font-size complaint may be that, not this.)
 *
 * ── Deliberately NOT compensating for the system font scale ──────────────────────────────────────
 *
 * Android's own `font_scale` is a further multiplier (Samsung 1.1, Fire 1.0, Mio 1.0/unset). The
 * values here do NOT compensate for it: John chose 150 and 120 **while it was already active**, so
 * reproducing his numbers reproduces what he approved. Compensating would move both off it.
 */
object WidgetFontScaling {

    /** Unchanged behaviour — TV, Mio, and every unrecognised device. */
    const val BASE = 100

    /** Fire HD 10 class. John's Fire held an explicit 150. */
    const val FIRE_TABLET = 150

    /** Samsung SM-X200 class. John's Samsung held an explicit 120. */
    const val LARGE_TABLET = 120

    /** The default for this device. */
    fun defaultFor(context: Context): Int = forClass(DeviceSizeClass.of(context))

    /**
     * The size/density rule on its own — pure, so it is unit-testable without Android.
     *
     * ⚠️ Anything not explicitly allowed returns [BASE]. That failure direction is John's requirement
     * ("everything else unchanged"), so a new form factor, an Echo Show, or a device reporting
     * unexpectedly all land on the unchanged value rather than on a guess.
     */
    fun defaultForConfig(smallestScreenWidthDp: Int, densityDpi: Int): Int =
        forClass(DeviceSizeClass.ofConfig(smallestScreenWidthDp, densityDpi))

    /**
     * Class → font default. 🔑 [DeviceSizeClass.MIO_PANEL] maps to [BASE] deliberately: the Mio is
     * already carrying `baselineZoom` 1.8 (see the class note above), so it needs no font bump on
     * top. It is NOT an oversight that the Mio sits with TV and UNKNOWN here.
     */
    fun forClass(cls: DeviceSizeClass): Int = when (cls) {
        DeviceSizeClass.FIRE_TABLET -> FIRE_TABLET
        DeviceSizeClass.LARGE_TABLET -> LARGE_TABLET
        DeviceSizeClass.TV,
        DeviceSizeClass.MIO_PANEL,
        DeviceSizeClass.UNKNOWN -> BASE
    }
}
