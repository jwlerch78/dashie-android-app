package com.dashieapp.Dashie.controlcenter

/**
 * The three D-pad focus zones of the Control Center overlay.
 *
 * The card grid is a RecyclerView with a custom column model; the Close button (header) and
 * the hide-inactive toggle (footer) are chrome that sits outside it.
 */
internal enum class DpadZone { HEADER, GRID, FOOTER }

/**
 * Where a vertical D-pad key moves focus between the overlay's zones.
 *
 * Split out of ControlCenterOverlay so it can be tested without an Activity, a RecyclerView
 * or a remote control. This function IS the defect that shipped: before 2026-09-02 the
 * overlay's key handler knew only about the grid and returned "consumed" for every arrow
 * key, so a DOWN press at the bottom of the grid re-focused the same card instead of moving
 * on. Android's own focus search never ran either, because the key had already been eaten.
 * The result was that the Close button and the hide-inactive toggle could not be reached by
 * remote at all — the finding behind the 2026-09 Amazon rejection.
 */
internal object CcDpadZones {

    /**
     * @param current zone holding focus when the key arrived
     * @param goingUp true for DPAD_UP, false for DPAD_DOWN
     * @param gridCanMove whether the grid model found another card in the same column; only
     *        meaningful when [current] is [DpadZone.GRID]
     * @return the zone that should hold focus after the key
     */
    fun nextZone(current: DpadZone, goingUp: Boolean, gridCanMove: Boolean): DpadZone =
        when (current) {
            // One control each, and nothing beyond them: UP off the header and DOWN off the
            // footer stay put rather than wrapping. Wrapping would let a held-down key cycle
            // the whole overlay, which on a TV remote is very easy to do by accident.
            DpadZone.HEADER -> if (goingUp) DpadZone.HEADER else DpadZone.GRID
            DpadZone.FOOTER -> if (goingUp) DpadZone.GRID else DpadZone.FOOTER

            DpadZone.GRID -> when {
                gridCanMove -> DpadZone.GRID
                goingUp -> DpadZone.HEADER
                else -> DpadZone.FOOTER
            }
        }
}
