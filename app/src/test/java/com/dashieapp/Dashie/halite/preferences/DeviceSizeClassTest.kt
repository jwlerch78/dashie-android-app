package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared device-class rule and the two defaults derived from it.
 *
 * Every measured value below was read off real hardware on 2026-09-29 with `am get-config` — not
 * derived from pixels (see [DeviceSizeClass] on why pixel count mis-orders these devices).
 *
 * Rule 9 — mutations that must turn a leg RED, verified by running them:
 *  1. **Drop the `densityDpi` term from any branch** ⇒ [echoShow8SizeCollisionIsNotTheSamsung] and
 *     [echoShow8StaysOnAutoHours] fail. 🔑 The mutation that matters: sw600/800/1080 are Android's
 *     *standard framework buckets*, not device identities, and an Echo Show 8 (1280×800) reports the
 *     same sw800dp as the Samsung. Size alone is not an allowlist.
 *  2. **Make the `else` branch anything but UNKNOWN** ⇒ [unmeasuredDevicesAreUnknown] and both
 *     boundary legs fail.
 *  3. **Map UNKNOWN to "10" in [CalendarHoursDefault]** (the blunt reading of John's sentence) ⇒
 *     [echoShow8StaysOnAutoHours] and [unmeasuredDevicesKeepWorkingHoursBehaviour] fail. This is the
 *     leg that encodes O's conservative ruling.
 *  4. **Map MIO_PANEL to LARGE_TABLET's font** ⇒ [mioTakesTheTvFontAndTheTvHours] fails.
 *  5. **Swap MIO_PANEL to TABLET_HOURS** ⇒ [mioTakesTheTvFontAndTheTvHours] fails.
 */
class DeviceSizeClassTest {

    // ── The classifier ───────────────────────────────────────────────────────────────────────────

    @Test
    fun fireHd10IsFireTablet() {
        // KFRAPWI: sw600dp -tvdpi (213)
        assertEquals(DeviceSizeClass.FIRE_TABLET, DeviceSizeClass.ofConfig(600, 213))
    }

    @Test
    fun samsungIsLargeTablet() {
        // SM-X200: sw800dp -hdpi (240)
        assertEquals(DeviceSizeClass.LARGE_TABLET, DeviceSizeClass.ofConfig(800, 240))
    }

    @Test
    fun mioIsMioPanel() {
        // rk3576_u, BOTH the 15" and the 32": sw1080dp -mdpi (160). Electronically identical.
        assertEquals(DeviceSizeClass.MIO_PANEL, DeviceSizeClass.ofConfig(1080, 160))
    }

    @Test
    fun echoShow8SizeCollisionIsNotTheSamsung() {
        // Echo Show 8 is 1280×800 at mdpi ⇒ the SAME sw800dp as the Samsung, different density.
        // Without the density term this would silently inherit the Samsung's class.
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(800, 160))
    }

    @Test
    fun fireSizeWithWrongDensityIsExcluded() {
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(600, 160))
    }

    @Test
    fun mioSizeWithWrongDensityIsExcluded() {
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(1080, 240))
    }

    @Test
    fun unmeasuredDevicesAreUnknown() {
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(720, 213))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(480, 160))   // Echo Show 5
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(1600, 320))
    }

    @Test
    fun justOutsideEachBandIsUnknown() {
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(589, 213))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(611, 213))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(789, 240))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(811, 240))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(1069, 160))
        assertEquals(DeviceSizeClass.UNKNOWN, DeviceSizeClass.ofConfig(1091, 160))
    }

    @Test
    fun ofConfigNeverReturnsTv() {
        // TV is a package-manager feature, not a metric — only DeviceSizeClass.of(context) can
        // answer it. A pure-rule caller that expected TV here would be silently wrong.
        val everyBucket = listOf(600 to 213, 800 to 240, 1080 to 160, 800 to 160, 480 to 160, 1600 to 320)
        for ((sw, dpi) in everyBucket) {
            assertTrue("TV must not come from the size/density rule", DeviceSizeClass.ofConfig(sw, dpi) != DeviceSizeClass.TV)
        }
    }

    // ── Hours: John 2026-09-30, "12 for the tv and mios and 10 for smaller displays" ─────────────

    @Test
    fun tvAndMioGetTwelveHours() {
        assertEquals("12", CalendarHoursDefault.forClass(DeviceSizeClass.TV))
        assertEquals("12", CalendarHoursDefault.forClass(DeviceSizeClass.MIO_PANEL))
    }

    @Test
    fun tabletsGetTenHours() {
        assertEquals("10", CalendarHoursDefault.defaultForConfig(600, 213))   // Fire
        assertEquals("10", CalendarHoursDefault.defaultForConfig(800, 240))   // Samsung
    }

    @Test
    fun unmeasuredDevicesKeepWorkingHoursBehaviour() {
        // 🔑 O's conservative ruling (2026-09-30): 'auto' is WORKING BEHAVIOUR, not a null, and the
        // fall-through must stay the unchanged value so this rule's safety semantics match
        // WidgetFontScaling's. Nobody asked for "every unmeasured device 10".
        assertEquals("auto", CalendarHoursDefault.forClass(DeviceSizeClass.UNKNOWN))
        assertEquals("auto", CalendarHoursDefault.defaultForConfig(720, 213))
        assertEquals("auto", CalendarHoursDefault.defaultForConfig(1600, 320))
    }

    @Test
    fun echoShow8StaysOnAutoHours() {
        // The collision device, on the hours side: it must NOT pick up the Samsung's 10, and must NOT
        // be swept onto a guessed constant by a blunt fall-through.
        assertEquals("auto", CalendarHoursDefault.defaultForConfig(800, 160))
    }

    @Test
    fun everyDerivedHoursValueIsAPickerOption() {
        // A derived value with no matching option would leave the native picker showing nothing.
        // ⚠️ Mirrors the option list in CalendarPageSchema.kt hoursToShowSubScreen() — if you add a
        // derived value, add the option there too. Kept as a literal because the schema needs an
        // Android context to build; this is the cheap guard, not a substitute for reading that file.
        val options = setOf("auto", "6", "8", "10", "12", "16", "24")
        for (cls in DeviceSizeClass.values()) {
            assertTrue(
                "CalendarHoursDefault.forClass($cls) is not an option in CalendarPageSchema",
                CalendarHoursDefault.forClass(cls) in options
            )
        }
    }

    // ── The deliberate asymmetry, asserted so nobody "makes it consistent" ───────────────────────

    @Test
    fun mioTakesTheTvFontAndTheTvHours() {
        // The Mio groups with TV for HOURS (distance-viewed ⇒ sparser grid) and with TV for FONT
        // (already carrying baselineZoom 1.8 ⇒ no extra text scale). Same group both times here, but
        // for DIFFERENT reasons — and it groups with UNKNOWN on font while UNKNOWN is 'auto' on
        // hours, which is the asymmetry a future reader is most likely to "tidy up".
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.forClass(DeviceSizeClass.MIO_PANEL))
        assertEquals("12", CalendarHoursDefault.forClass(DeviceSizeClass.MIO_PANEL))

        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.forClass(DeviceSizeClass.UNKNOWN))
        assertEquals("auto", CalendarHoursDefault.forClass(DeviceSizeClass.UNKNOWN))
    }

    @Test
    fun theFontRuleIsUnchangedByAddingTheMioBand() {
        // Regression guard on 4855a870: extracting DeviceSizeClass added a POSITIVE Mio band where
        // the Mio previously fell through. Font behaviour must be byte-identical for every class.
        assertEquals(WidgetFontScaling.FIRE_TABLET, WidgetFontScaling.defaultForConfig(600, 213))
        assertEquals(WidgetFontScaling.LARGE_TABLET, WidgetFontScaling.defaultForConfig(800, 240))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(1080, 160))  // was fall-through, now a band
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(800, 160))
        assertEquals(WidgetFontScaling.BASE, WidgetFontScaling.defaultForConfig(720, 213))
    }
}
