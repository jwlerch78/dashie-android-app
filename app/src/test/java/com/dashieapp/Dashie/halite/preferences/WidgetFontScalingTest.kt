package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The per-device-class widget-font default, and the two directions it must not get wrong.
 *
 * Every measured value below was read off a real device on 2026-09-29 with `am get-config`
 * (not derived from pixels — see the note in [WidgetFontScaling] on why pixel count mis-orders
 * these devices).
 *
 * Rule 9 — each leg shown RED by mutation before being trusted:
 *  1. **Drop the `densityDpi` term from either branch** ⇒ `echoShow8SizeCollisionIsExcluded`
 *     fails. 🔑 This is the mutation that matters, and the whole reason the rule has two axes:
 *     sw600dp/sw800dp/sw1080dp are Android's *standard framework buckets*, not device
 *     identities, and an Echo Show 8 (1280×800) reports the same **sw800dp** as the Samsung.
 *     Size alone is not an allowlist, and narrowing the band cannot fix a collision that lands
 *     exactly on the bucket value.
 *  2. Make the `else` branch return `FIRE_TABLET` (or anything but `BASE`) ⇒ `mioIsUnchanged`,
 *     `unknownFormFactorIsUnchanged` and both boundary legs fail. This is John's requirement
 *     ("everything else unchanged") expressed as the fall-through.
 *  3. Widen `FIRE_SW` to the originally-proposed `560..699` ⇒ no leg here fails, which is why
 *     leg 1 exists. ⚠️ Recorded as measured, not predicted: a wider band is only *detectably*
 *     wrong once a colliding device is named, and the density term is what makes it safe
 *     regardless.
 */
class WidgetFontScalingTest {

    // ── The three measured device classes ────────────────────────────────────────────────────

    @Test
    fun fireHd10GetsTheFireDefault() {
        // KFRAPWI: sw600dp -tvdpi
        assertEquals(WidgetFontScaling.FIRE_TABLET, WidgetFontScaling.defaultForConfig(600, 213))
    }

    @Test
    fun samsungGetsTheLargeTabletDefault() {
        // SM-X200: sw800dp -hdpi
        assertEquals(WidgetFontScaling.LARGE_TABLET, WidgetFontScaling.defaultForConfig(800, 240))
    }

    @Test
    fun mioIsUnchanged() {
        // rk3576_u, both the 15" and the 32": sw1080dp -mdpi. Electronically identical to each
        // other, which is fine precisely because both want BASE.
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(1080, 160))
    }

    // ── The collision the density axis exists to prevent ─────────────────────────────────────

    @Test
    fun echoShow8SizeCollisionIsExcluded() {
        // Echo Show 8 is 1280×800 at mdpi ⇒ the SAME sw800dp as the Samsung, different density.
        // Without the density term this would silently inherit the Samsung's 120.
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(800, 160))
    }

    @Test
    fun fireSizeWithWrongDensityIsExcluded() {
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(600, 160))
    }

    // ── The fall-through is the requirement, not a fallback ──────────────────────────────────

    @Test
    fun unknownFormFactorIsUnchanged() {
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(720, 213))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(480, 160))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(1600, 320))
    }

    @Test
    fun justOutsideTheFireBandIsUnchanged() {
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(589, 213))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(611, 213))
    }

    @Test
    fun justOutsideTheLargeTabletBandIsUnchanged() {
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(789, 240))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(811, 240))
    }

    @Test
    fun everyDefaultIsInsideTheSettingsRange() {
        // A default outside MIN..MAX would be silently coerced on the first write, so the
        // rendered value and the stored value would disagree.
        for (v in listOf(WidgetFontScaling.BASE, WidgetFontScaling.FIRE_TABLET, WidgetFontScaling.LARGE_TABLET)) {
            assertEquals(v, v.coerceIn(DisplayPreferences.MIN_WIDGET_FONT_SIZE, DisplayPreferences.MAX_WIDGET_FONT_SIZE))
        }
    }
}
