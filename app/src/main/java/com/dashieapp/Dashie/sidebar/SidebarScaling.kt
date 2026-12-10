package com.dashieapp.Dashie.sidebar

import android.content.Context
import android.content.res.Configuration
import com.dashieapp.Dashie.halite.preferences.DisplayPreferences
import kotlin.math.min

/**
 * Computes the effective sidebar/popout scale factor.
 *
 * Android's dp base sizes (30dp icons, 286dp popouts) are already larger than
 * the JS CSS pixel equivalents (20px icons), so the boost values are scaled
 * down compared to the JS --sidebar-boost (1.15/1.3/1.5).
 *
 * TV devices get no boost (1.0) since they're viewed from a distance and the
 * native dp sizes are already appropriate.
 *
 * Effective scale = deviceBoost × DisplaySize. (The sidebarIconSize preference was a third
 * factor here until 2026-09-30; see effectiveMultiplier for why it was retired.)
 */
object SidebarScaling {

    /**
     * Device-based boost factor derived from physical screen dimensions.
     * Reduced from JS values since Android dp base sizes are already larger.
     *
     * TV devices: 0.75 (icons viewed at 10ft distance — need slim footprint)
     * Tablets (bucket by physicalShort — pixels on the short axis, AFTER any
     * system decoration cut-outs from the display metrics):
     *   physicalShort < 700    → 1.0   (Echo Show 5, ONN — 30dp is fine)
     *   physicalShort 700–999  → 0.85  (Fire tablet-class — noticeable shrink)
     *   physicalShort >= 1000  → 1.2   (Samsung, Mio — moderate bump)
     *
     * Note on the 700 threshold: Fire HD 10 in landscape reports widthPixels=1280,
     * heightPixels=736 (hardware 800 short, minus ~64px for system decorations),
     * so the bucket must be < 736 to catch it. Echo Show 5 is ~480 short.
     */
    fun computeDeviceBoost(context: Context): Float {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return 0.75f

        val dm = context.resources.displayMetrics
        val physicalShort = min(dm.widthPixels, dm.heightPixels)
        return when {
            physicalShort >= 1000 -> 1.2f
            physicalShort >= 700  -> 0.85f
            else                  -> 1.0f
        }
    }

    /**
     * Vertical-spacing boost — applied to button height and inter-button gaps.
     * Scaled MORE aggressively than icons on smaller devices so the absolute
     * air around each icon decreases (not just proportionally). Samsung/Mio
     * stay at 1.0 (unchanged from XML base); smaller devices get tighter.
     *
     * Derivation: the "air" around an icon = buttonHeight - iconSize. If both
     * shrink by the same %, air shrinks proportionally but the RATIO of air
     * to icon stays the same, so visually the icons still look equally spread
     * out. Shrinking buttons faster than icons reduces the absolute air gap.
     */
    fun computeSpacingBoost(context: Context): Float {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return 0.60f  // was 0.75

        val dm = context.resources.displayMetrics
        val physicalShort = min(dm.widthPixels, dm.heightPixels)
        return when {
            physicalShort >= 1000 -> 1.0f   // Samsung, Mio — keep XML-base 50dp / 8dp
            physicalShort >= 700  -> 0.70f  // Fire tablet — tighter than icons (see bucket note above)
            else                  -> 1.0f   // Echo Show — keep XML base
        }
    }

    /**
     * Combined multiplier: deviceBoost × DisplaySize.
     * Used for both sidebar strip icons and popout scaling.
     *
     * Display Size is the per-device "make native chrome bigger" knob and, since the Sidebar Icon
     * Size retirement, the ONLY user-facing one that reaches the sidebar. At Display Size 100% the
     * factor is 1.0 (unchanged behavior).
     *
     * ⚠️ KNOWN GAP, DELIBERATELY LEFT OPEN — READ THIS BEFORE LOWERING MIN_DISPLAY_SIZE.
     * `MIN_DISPLAY_SIZE` is 100, so Display Size can only GROW chrome. Sidebar Icon Size could shrink
     * it (0.75 / 0.9), so retiring it removed the ability to slim the sidebar; only the automatic
     * `computeDeviceBoost` shrinks anything now.
     *
     * 🔴 Lowering the floor to 75 was PROPOSED AND REJECTED (O, 2026-09-30), and the reason is the part
     * that matters: **the two levers are not the same shape.** Sidebar Icon Size was SIDEBAR-scoped;
     * Display Size is GLOBAL chrome. So a 75 floor would not restore the retired capability, it would
     * grant a different one — and a user who wants a slimmer sidebar with everything else normal is
     * served by neither. Calling 75 "the replacement" would make a real reduction in capability read as
     * a like-for-like swap. (That framing was mine and it was wrong.)
     *
     * 📊 And the shrink direction has no demonstrated user: across staging `user_devices`,
     * `sidebarIconSize` was 17 rows at the default "1", 20 absent, ZERO non-default — nobody had ever
     * set 0.75 or 0.9. ⚠️ Staging only; prod (~14 external households) was not readable and is
     * unmeasured, so this is "no evidence of use", not "proof of no use".
     *
     * ⇒ If a real request for a slimmer sidebar ever appears, the right fix is a sidebar-scoped one, or
     * a floor change made deliberately WITH that requester named — a one-line follow-up either way. Do
     * not make it pre-emptively as part of a simplification; that adds scope in the opposite direction
     * from the simplification's purpose.
     */
    fun effectiveMultiplier(context: Context): Float {
        val boost = computeDeviceBoost(context)
        // 🔴 sidebarIconSize IS NO LONGER READ (retired 2026-09-30 — John: "Yes - let's remove sidebar
        // icon size"). It multiplied into the same pixels as Display Size, so the sidebar had two
        // user-facing knobs and one outcome. The read is gone rather than the row alone, because a
        // removed row plus a live read strands any device that set 1.3 at 1.3 with no way to see or
        // change it. Staging held zero non-default values when this landed; prod was unmeasured.
        // See the retirement note in DisplayPageSchema.kt for the full reasoning and the counts.
        val displaySize = com.dashieapp.Dashie.halite.preferences.DisplaySizeScale.scale(context)
        return boost * displaySize
    }
}
