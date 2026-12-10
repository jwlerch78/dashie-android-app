package com.dashieapp.Dashie.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 183 / 205 — **`PopoutBound` is DIAGNOSTIC ONLY. Nothing here decides where a popout goes.**
 *
 * This class was written to prove that `tappableElement` distinguishes a device whose hidden nav bar
 * eats touches from one whose does not. **It does not, and no other API does either.** The bound it
 * computed is reverted (2026-09-07, John's word); the computation survives only because its log line
 * is what falsified four rounds of fixes, and because a future reader with a genuine reachability
 * problem should not have to re-instrument to get the number.
 *
 * ## The fixtures — both fully MEASURED now, and one of them had to be corrected
 *
 * | | source |
 * |---|---|
 * | **Fire** `decorH=800 frameBottom=800 tappable=64 ignVis=64` | 🟢 Read live off `GN43T4035025014Q`, 2026-09-07 11:29:21.853, verbatim from `POPOUT-BOUND-CANDIDATES`; corroborated at 11:30:55 by `TouchDebug` off a different insets object, and at 12:33 by `tappableBottomDecor=64` off the third. |
 * | **Samsung** `decorH=1200 frameBottom=1200 tappable=72 ignVis=72` | 🟢 Read live off `R9JT10FWLQE`, 2026-09-07 12:23:16, all four numbers. ✏️ **`tappable` was `0` in this file until that reading** — inferred from John's *"the band responds"* rather than measured. See the field's own KDoc; the correction is left visible. |
 *
 * ## 🔴 What the measurement actually established
 *
 * **The band is LIVE on BOTH devices, by John's own finger:** `TAP-DOWN at (1043,1137)` on the
 * Samsung — 9 px beyond its declared `app=1128` frame — and `TAP-DOWN at (719,763)` on the Fire —
 * 27 px inside its 64-px band. Four injected `input tap`s on the Fire agree with his finger, which
 * also validates `input tap` as an instrument for this question.
 *
 * So `tappableElement` reports a dead band on both devices that is dead on neither. **The premise
 * under rounds 3–6 was never tested and is false**; round 5 clamped ~60 px of live touch area off
 * John's daily device to defend against it. Six rounds, one regression, zero underlying bugs.
 *
 * 📌 **The fixture lesson, twice in one session from opposite directions:** a crash parser here
 * matched 0 of 39 real reports because its fixtures were written by the author from an assumed
 * format, and its replacement was transcribed from a peer's *prose*. This file's Samsung value was
 * inferred from a *user's sentence*. **All three are evidence about the author, the peer or the
 * sentence — not about the system.** Only a reading off the thing itself is a measurement.
 *
 * ## The injection recorded with the revert (rule 9)
 *
 * The behavioural leg is in `PopoutAlignmentBottomTest`: **re-introduce the clamp** in
 * `SidebarPopoutManager.alignmentBottom` (return `minOf(raw, bound.usable)` instead of `raw`) and
 * **`the popout aligns to the strip's own bottom, band or no band` goes RED** (789 → 736), along
 * with `the last row keeps its full height rather than being clamped away`. Restore, green.
 */
class PopoutBoundTest {

    // ── The Fire tablet, measured 2026-09-07 11:29:21.853 (see the class KDoc for provenance).
    private val fireDecorH = 800
    private val fireFrameBottom = 800
    private val fireTappable = 64
    private val fireIgnVis = 64
    private val fireStripBottom = 789        // the raw alignment bottom from the same log line

    // ── The Samsung. NOW FULLY MEASURED — and the correction is the point of this block.
    private val samsungDecorH = 1200
    private val samsungFrameBottom = 1200

    /**
     * 🔴 **CORRECTED IN PLACE, 2026-09-07 12:23:16 — this fixture used to say `0`, and the device
     * says `72`.**
     *
     * The `0` was not measured. It was *derived* from John's answer to the band test (*"the band
     * responds"*) on the reasoning that a touchable band must report a `tappableElement` inset of
     * zero. That reasoning was wrong: **the band IS touchable — his own finger at `(1043,1137)`,
     * 9 px beyond this device's declared `app=1128` frame, reached the app — and `tappableElement`
     * reports `72` anyway.** The API does not answer "can a finger land here"; it reports the bar's
     * size, exactly like `ignVis`.
     *
     * 📌 **Left corrected rather than deleted, deliberately.** The wrong value was labelled
     * throughout as a user report rather than a measurement, and that label is the only reason the
     * leg built on it was never quoted as proof. **A fixture inferred from a user's words is
     * evidence about the words, not about the device** — the same lesson as the crash-parser
     * fixture transcribed from a peer's prose, arriving twice in one session from different
     * directions.
     */
    private val samsungTappable = 72
    private val samsungIgnVis = 72
    private val samsungStripBottom = 1188    // its raw alignment bottom (A s188 cont. 5)

    @Test fun `the Fire tablet's arithmetic is unchanged — only its meaning is`() {
        // ✏️ RENAMED. This leg used to be called "the Fire tablet's dead band is clamped away" and
        // asserted the same number it asserts now. The number was never in doubt; what was wrong
        // was the word DEAD. John's finger at (719,763) landed 27 px inside that band and reached
        // the app, so 736 is the bottom of the bar — not the bottom of what a user can touch.
        val r = PopoutBound.compute(fireDecorH, fireFrameBottom, fireTappable, fireIgnVis)

        assertEquals("the diagnostic still derives 800 - 64; it is simply no longer a bound",
            736, r.usable)
        assertTrue(
            "and the strip's raw bottom (789) still exceeds it, so the counterfactual stays real " +
                "rather than passing for a shape that never occurs",
            fireStripBottom > r.usable
        )
    }

    @Test fun `NO reading tells the two devices apart — the negative result`() {
        // 🔴 THIS LEG REPLACES ITS OWN OPPOSITE. It used to read "the two devices are told apart by
        // tappableElement and by nothing else", and it passed — on a fixture whose Samsung value
        // was inferred from John's words rather than read off the device. The device says 72.
        //
        // Measured across both machines, every quantity available to the process:
        //   sysBars 0/0 · ignVis 64/72 · navBar 0/0 · navBarIgnVis 64/72 · displayGetSize 736/1128
        //   winMetricsIgnVis 64/72 · tappable 64/72 · tappableDecor 64/72 · gesture 64/72
        //   navVisible false/false · and dumpsys `app=` 1280x736 / 1920x1128 from OUTSIDE the process
        // All of them say "there is a bar of size N". NONE of them says "a finger cannot land here",
        // which is the only thing that ever differed — and it turned out not to differ either.
        assertEquals("both devices report a bar via ignVis", fireIgnVis > 0, samsungIgnVis > 0)
        assertEquals("…and both report one via tappableElement too, which is what killed round 6",
            fireTappable > 0, samsungTappable > 0)

        val fire = PopoutBound.compute(fireDecorH, fireFrameBottom, fireTappable, fireIgnVis)
        val samsung = PopoutBound.compute(samsungDecorH, samsungFrameBottom, samsungTappable, samsungIgnVis)
        assertEquals("the diagnostic derives the same shape on both — 800-64", 736, fire.usable)
        assertEquals("…and 1200-72; identical treatment, opposite ground truth", 1128, samsung.usable)
    }

    @Test fun `the diagnostic still reports what a clamp WOULD have cost`() {
        // Kept, and this is the counterfactual the revert deliberately leaves visible: if anyone
        // ever does hit a genuine unreachable popout, they get the number without re-instrumenting.
        val r = PopoutBound.compute(samsungDecorH, samsungFrameBottom, samsungTappable, samsungIgnVis)
        assertEquals("a clamp here would have bounded the popout at 1128", 1128, r.usable)
        assertEquals(
            "…cutting 60px off a strip that ends at 1188 — and John's own finger at (1043,1137) " +
                "landed INSIDE that 60px and reached the app, which is why the clamp is reverted",
            60, samsungStripBottom - r.usable
        )
    }

    @Test fun `the note names both readings, and says plainly that they agree`() {
        // Rule 2, downgraded with the function: this is now a diagnostic line, not a verdict.
        val samsung = PopoutBound.compute(samsungDecorH, samsungFrameBottom, samsungTappable, samsungIgnVis)
        assertTrue("the note must name BOTH readings: ${samsung.note}",
            samsung.note.contains("tappable=72") && samsung.note.contains("ignVis=72"))
        assertTrue("and on every device measured so far they AGREE — the DIVERGE branch has never " +
            "been taken by real hardware: ${samsung.note}", samsung.note.contains("agree"))

        val fire = PopoutBound.compute(fireDecorH, fireFrameBottom, fireTappable, fireIgnVis)
        assertTrue("same on the Fire: ${fire.note}", fire.note.contains("agree"))
    }

    @Test fun `the DIVERGE branch is kept for a device we have not met`() {
        // ⚠️ Dead against every reading taken to date, and kept ON PURPOSE rather than deleted: a
        // future OEM where the two APIs disagree is exactly the case worth hearing about, and this
        // is the only line that would say so. Exercised here with synthetic values, and LABELLED as
        // synthetic — no device has ever produced them.
        val r = PopoutBound.compute(1200, 1200, 0, 72)
        assertTrue("it must name both numbers and the counterfactual: ${r.note}",
            r.note.contains("DIVERGE") && r.note.contains("1128"))
    }

    @Test fun `an unlaid-out decor yields no bound at all`() {
        // The negative control on the guard: 0 makes the caller keep the raw strip bottom, which is
        // the pre-row-183 behaviour, rather than clamping a popout to a window that has no height.
        val r = PopoutBound.compute(0, 0, 0, 0)
        assertEquals(0, r.usable)
        assertTrue("and it is not silent about why: ${r.note}", r.note.contains("not laid out"))
    }

    @Test fun `a device with no bar and no frame reading is left alone`() {
        // The other negative control: every reading absent must not invent a bound. This is the
        // pre-API-30 path's shape (legacy visible inset = 0) and a desktop-ish window's shape.
        val r = PopoutBound.compute(1000, 0, 0, 0)
        assertEquals("with nothing to go on, the decor is the bound and nothing gets clamped",
            1000, r.usable)
    }
}
