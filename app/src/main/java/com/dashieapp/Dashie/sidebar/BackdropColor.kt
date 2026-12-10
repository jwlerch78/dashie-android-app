package com.dashieapp.Dashie.sidebar

import android.graphics.Color

/**
 * ROW 204 — the sidebar backdrop strip's colour is a function of **what is behind it**, and that
 * is a property of the LAYOUT, not only of the theme.
 *
 * In widgets layout the strip sits against the dashboard's gap area, so `gridGap` unifies the two
 * — the documented intent (`THEMING_ARCHITECTURE.md:163`: *"Prefer gridGap so the strip visually
 * unifies with the dashboard gap area"*). In **HA/kiosk layout there is no Dashie gap area at
 * all** — the webview shows Home Assistant's own page — so a `gridGap` strip reads as a stray
 * periwinkle band framing the white rounded panel. Device-confirmed on a Samsung tablet
 * (2026-09-07): `currentBackdropColor: themedStripBackdrop → #FF9EB4FE` against a light HA
 * dashboard, which is exactly the reported bug.
 *
 * 📌 The old code never consulted the layout **at all**: it read `backdropNeutral` (driven only by
 * `setVisuallySuppressed`, the fullscreen-modal path) and the theme. So this is not a decision
 * that outlived its reason — it is one whose reason was never encoded.
 *
 * ⚠️ The HA branch resolves to the **panel** colour, deliberately NOT the neutral white/black used
 * for transition holds: neutral would still band against a dark HA theme. Matching the panel makes
 * panel + strip read as one rounded surface, so nothing is drawn around it.
 *
 * Lives in its own file, apart from [NativeSidebarController], for two reasons: the decision can
 * then be tested without an Activity, and the controller was at its file-size ceiling — extracting
 * a genuinely separate concern is the right answer there, not raising the budget.
 *
 * Returns the colour **plus a source label**, so the caller logs which branch actually ran rather
 * than asserting one.
 */
/**
 * ROW 226 — after a DARK-MODE change, may the colour the web app pushed still be used?
 *
 * The pushed backdrop colour (`--bg-primary`, `SidebarStripView.setBackdropColor`) is **owned by
 * the web app**, and ownership is what decides this — not the colour, which carries no record of
 * the mode it was chosen for.
 *
 * - **Widgets layout:** a theme change re-runs the palette push, so a FRESH colour arrives and the
 *   pushed value is trustworthy. `true`.
 * - **HA/kiosk layout:** the WebView is showing Home Assistant. The Dashie theme JS never runs
 *   again, so the last colour the *dashboard* pushed sits there indefinitely — light, while the
 *   user has just asked for dark. `false`: drop it and let the mode-aware drawables take over.
 *
 * 🔴 Device-reported (John, `.41`, 2026-09-09): *"I went from widget to kiosk mode and am switching
 * from light to dark mode. For some reason the sidebar and it's background are stuck in light mode
 * even though the icons on the sidebar switched properly."* Then the control that located it:
 * ***"it is only there when the sidebar is PINNED."***
 *
 * 📌 This is the *ownership* half of the fix. The other half is in
 * `SidebarStripView.setPinnedBackground`, which now refuses a pushed colour whose stamped mode
 * disagrees with the current one — the bare early return there was wrong even with a FRESH colour,
 * so leaving it would have cured this symptom and left the trap for the next surface that stops
 * re-pushing.
 *
 * Same shape and the same home as [resolveBackdropColor]: what the strip paints is a property of
 * the LAYOUT, testable without an Activity, and kept out of the controller — which is at its
 * file-size ceiling, where extracting the concern is the right answer and raising the budget is
 * not (this file exists for that reason).
 *
 * `showsDashboard` is deliberately the same predicate [resolveBackdropColor] takes and that board
 * row 225 gates the widget-scoped settings rows on — shared, not re-derived (standing rule 1).
 */
internal fun pushedColourSurvivesModeChange(showsDashboard: Boolean): Boolean = showsDashboard

internal fun resolveBackdropColor(
    backdropNeutral: Boolean,
    showsDashboard: Boolean,
    themedStripBackdrop: Int?,
    panelBackdrop: Int?,
    isDarkMode: Boolean
): Pair<Int, String> {
    val neutral = if (isDarkMode) Color.BLACK else Color.WHITE

    // Transition hold outranks everything: during a reload / fullscreen hold the dashboard is not
    // painted, so there is nothing behind the strip to match.
    if (backdropNeutral) return neutral to "NEUTRAL (transition hold)"

    // HA/kiosk layout: match the PANEL so no band is drawn around it.
    if (!showsDashboard) {
        panelBackdrop?.let {
            return it to "PANEL (HA/kiosk layout — no dashboard gap area to unify with)"
        }
        // Un-themed kiosk: fall to neutral rather than to gridGap, which is the wrong quantity
        // in this layout by construction and must not be reachable as a fallback here.
        return neutral to "NEUTRAL (HA/kiosk layout, no panel colour pushed)"
    }

    // Widgets layout: the dedicated gap colour. Unchanged behaviour.
    themedStripBackdrop?.let { return it to "gridGap (widgets layout)" }
    panelBackdrop?.let { return it to "panel (FALLBACK — gridGap not pushed)" }
    return neutral to "HARDCODED neutral (no theme at all)"
}
