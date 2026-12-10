package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import com.dashieapp.Dashie.util.DeviceInfoHelper

/**
 * The ONE device-class rule that per-device setting DEFAULTS are derived from.
 *
 * Extracted from [WidgetFontScaling] on 2026-09-30 when a second feature (the calendar's
 * `hours_to_show` default, John: *"Hours default should be 12 for the tv and mios and 10 for smaller
 * displays"*) needed the same classification. CLAUDE.md seam rule 1: share the first copy rather than
 * write a second. [WidgetFontScaling] and [CalendarHoursDefault] are both thin maps over this.
 *
 * ── Why size AND density, never size alone, and never pixels ─────────────────────────────────────
 *
 * `smallestScreenWidthDp` is NOT a device identity. The measured values are **sw600dp / sw800dp /
 * sw1080dp** — Android's *standard framework buckets*, shared by many devices. An Echo Show 8
 * (1280×800) reports the same **sw800dp** as the Samsung, so size alone would collide, and narrowing
 * the band cannot fix a collision that lands exactly on the bucket value. Density separates them.
 *
 * Measured 2026-09-29 with `am get-config` on real hardware:
 * ```
 *   Fire HD 10  KFRAPWI   sw600dp  -tvdpi  (213)   <- tvdpi is a rare legacy density
 *   Samsung     SM-X200   sw800dp  -hdpi   (240)
 *   Mio 15/32   rk3576_u  sw1080dp -mdpi   (160)   <- Echo Show 8 is sw800dp + mdpi: excluded
 * ```
 *
 * ⚠️ AND NOTE WHAT PIXEL COUNT WOULD HAVE DONE. The 32" Mio has FEWER short-axis pixels (1080) than
 * the 10" Samsung (1200), because it is a big low-density panel. Any rule keyed on pixel count —
 * including `SidebarScaling.computeDeviceBoost`'s `physicalShort >= 1000` bucket — classifies the
 * wall display and the tablet together. Do not key a default on pixels.
 *
 * 🔴 [MIO_PANEL] covers the 15" AND the 32", which are ELECTRONICALLY IDENTICAL (same sw, same
 * density) and cannot be told apart from the device. Every default keyed on this class must therefore
 * be one that is correct for BOTH, which is true of the two that exist today (font 100, hours 12).
 * A future setting that genuinely needs to distinguish them cannot use this enum — it needs a
 * user-declared answer, not a derivation.
 *
 * 🔑 [UNKNOWN] IS NOT A FAILURE STATE — it is the answer for every device nobody has measured, and
 * each consumer decides what it means. [WidgetFontScaling] maps it to the unchanged value;
 * [CalendarHoursDefault] maps it to `"auto"`, the existing working behaviour. Neither guesses.
 */
enum class DeviceSizeClass {
    /** Leanback / television. Answered first and unconditionally. */
    TV,

    /** Fire HD 10 class: sw600dp + tvdpi. */
    FIRE_TABLET,

    /** Samsung SM-X200 class: sw800dp + hdpi. */
    LARGE_TABLET,

    /** Mio 15" and 32" wall panels: sw1080dp + mdpi. Distance-viewed, low density. */
    MIO_PANEL,

    /** Anything unmeasured. Consumers map this to their own unchanged/working value. */
    UNKNOWN;

    companion object {
        // Bands are snug on the MEASURED values rather than wide ranges that happen to contain
        // them, so the rule is an allowlist and the fall-through is UNKNOWN. ±10dp / ±13dpi absorbs
        // a framework rounding difference without reaching a neighbouring bucket (600→800→1080 are
        // 200+ apart; tvdpi 213 → hdpi 240 is 27 apart, mdpi 160 → tvdpi 213 is 53).
        private val FIRE_SW = 590..610
        private val FIRE_DPI = 206..220          // tvdpi 213

        private val LARGE_SW = 790..810
        private val LARGE_DPI = 233..247         // hdpi 240

        private val MIO_SW = 1070..1090
        private val MIO_DPI = 154..166           // mdpi 160

        /**
         * This device's class. TV is answered first and unconditionally, so a TV that happens to
         * report a matching size/density bucket is still [TV].
         */
        fun of(context: Context): DeviceSizeClass {
            if (DeviceInfoHelper.isTVDevice(context)) return TV
            val config = context.resources.configuration
            return ofConfig(config.smallestScreenWidthDp, config.densityDpi)
        }

        /**
         * The size/density rule on its own — pure, so it is unit-testable without Android.
         * Does NOT and cannot answer [TV]: leanback is a package-manager feature, not a metric.
         * Callers that need the TV answer must use [of].
         */
        fun ofConfig(smallestScreenWidthDp: Int, densityDpi: Int): DeviceSizeClass = when {
            smallestScreenWidthDp in FIRE_SW && densityDpi in FIRE_DPI -> FIRE_TABLET
            smallestScreenWidthDp in LARGE_SW && densityDpi in LARGE_DPI -> LARGE_TABLET
            smallestScreenWidthDp in MIO_SW && densityDpi in MIO_DPI -> MIO_PANEL
            else -> UNKNOWN
        }
    }
}
