package com.dashieapp.Dashie.sidebar

/**
 * 🔴 **ROW 205 / ROW 183 ROUND 6 — the bottom a popout may align to, decided from the ONE reading
 * that can tell a dead band from a live one.**
 *
 * This is the fourth bound this popout has had. Rounds 1 (decor), 2 (content view) and 3 (visible
 * frame) each shipped the most plausible source and each came back from a device wrong; round 5
 * (`getInsetsIgnoringVisibility(systemBars())`) fixed the Fire tablet's 3 px Control Center row and
 * **introduced a ~60 px dead gap on every immersive tablet**, John's Samsung included. The reason
 * all four failed is one property, and it is why this file exists:
 *
 * > **Every other candidate reads the SAME on both devices.** Measured side by side (round 4's
 * > instrumentation line, both devices): `sysBarsBottom` 0/0 · `navBarBottom` 0/0 ·
 * > `sysBarsIgnVisBottom` 64/72 · `frameBottom == decorH` on both · `displayGetSize` excluding the
 * > bar height on both (736 of 800; 1128 of 1200). **A bound built on any of them cannot
 * > distinguish a bar that occupies from a bar that is merely configured**, so it must be wrong on
 * > one of the two devices — and rounds 3–5 each discovered which one from a device.
 *
 * `tappableElement` is the one API that answers the question the popout is actually asking — *where
 * can a finger land?* — rather than *does a bar exist?*:
 *
 * | | Fire tablet `GN43T4035025014Q` | Samsung `R9JT10FWLQE` |
 * |---|---|---|
 * | the bar | hidden, but **occupying** 64 px | hidden, **occupying nothing** |
 * | `tappableBottom` | **64** — 🟢 MEASURED 2026-09-07 11:29:21 | **0** — ⚠️ EXPECTED, see below |
 * | `sysBarsIgnVisBottom` | 64 | 72 — reads the same *kind* of number on both, which is the trap |
 * | ⇒ bound | `800 − 64` = **736** (the CC row is reachable) | unclamped **1200** (no dead band) |
 *
 * 🔴 **THE SAMSUNG'S 0 IS NOT OUR MEASUREMENT.** It is derived from John's own test of the device —
 * asked, and answered verbatim: **"the band responds"**, i.e. a touch started in the bottom 60 px
 * registers. A live band is by definition a `tappableElement` inset of 0, so the reading follows from
 * the behaviour; but the Samsung is his device and it carries `49584eab`, three commits behind the
 * instrumentation, so **nobody has read that number off it.** It is stated as a fixture built from a
 * user report, and it is labelled that way in `PopoutBoundTest` too, because a fixture the author
 * wrote is exactly what made this session's crash parser match 0 of 39 real reports while its own
 * test stayed green.
 *
 * 📌 **The falsifiable prediction, so this round can be shown wrong the same way the last three
 * were:** when the Samsung is brought to the vc208 pin, its `POPOUT-BOUND` line must read
 * **`clamped=false`**. A `clamped=true` there means `tappableElement` tracks `ignVis` on that OEM,
 * this bound is round 5 by another name, and the fix is dead — go to the panel-height route
 * (`NativeSidebarController`, the upstream cause of the 789 that `SidebarPopoutManager` already
 * names). The `note` this returns prints both readings on every open precisely so that verdict costs
 * one log line and not another round trip.
 *
 * ⚠️ **Why the decision lives here and not at the call site.** The two API calls that produce these
 * numbers cannot be faked: Robolectric 4.14.1 has no inset setter (`ShadowViewRootImpl` exposes only
 * `getWindowInsets`), so *which* API is read is provable on a device and nowhere else. What CAN be
 * pinned in a JVM test is what we do with the readings — so both readings are inputs here and the
 * choice between them is code under test. Swapping `tappableBottom` for `ignoringVisibilityBottom`
 * below reddens the Samsung leg by name and leaves the Fire leg green, which is the injection
 * recorded with this unit.
 */
internal object PopoutBound {

    /** What one open measured, and what it decided. */
    internal data class Result(val usable: Int, val note: String)

    /**
     * @param decorH decor height — the whole screen, system bars included.
     * @param frameBottom `getWindowVisibleDisplayFrame().bottom`; kept from round 3 because it is
     *   correct wherever it differs and costs nothing where it does not.
     * @param tappableBottom `getInsets(tappableElement()).bottom` — **the discriminator.**
     * @param ignoringVisibilityBottom `getInsetsIgnoringVisibility(systemBars()).bottom` — round 5's
     *   input, kept ONLY so the log can say when the two disagree. Not consulted for the bound.
     */
    fun compute(
        decorH: Int,
        frameBottom: Int,
        tappableBottom: Int,
        ignoringVisibilityBottom: Int,
    ): Result {
        if (decorH <= 0) {
            // Not laid out yet. 0 makes the caller keep the raw strip bottom, and it says so.
            return Result(0, "decorH=$decorH — not laid out, no clamp")
        }

        val frame = if (frameBottom > 0) frameBottom else Int.MAX_VALUE
        // 🔴 THE FIX, and the whole of it. A tappable inset of 0 means nothing is eating touches at
        // the bottom, so there is NOTHING to clamp to — Int.MAX_VALUE, not `decorH - 0`, so the
        // frame decides alone.
        val derived = if (tappableBottom > 0) decorH - tappableBottom else Int.MAX_VALUE

        val usable = minOf(frame, derived)
        val resolved = if (usable == Int.MAX_VALUE || usable <= 0) decorH else usable

        val note = if (tappableBottom == ignoringVisibilityBottom) {
            "tappable=$tappableBottom ignVis=$ignoringVisibilityBottom agree"
        } else {
            // Rule 2: the ONE case the last three rounds turned on must never be silent. On John's
            // Samsung this is the line that says the round-5 bound would have eaten 60 px.
            "tappable=$tappableBottom ignVis=$ignoringVisibilityBottom DIVERGE — round 5 would " +
                "have given ${decorH - ignoringVisibilityBottom}"
        }
        return Result(resolved, note)
    }
}
