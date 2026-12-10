package com.dashieapp.Dashie.halite.settings.schemas

/**
 * The named team colors the D-pad color screen offers (John, 2026-09-14: "We need a color picker on the d-pad
 * selection UI. Even if it's limited like our family member color picker"; O -79 approved `staging 8f5a47d7d`).
 *
 * 🔴 NOT NATIVE-ONLY ANY MORE, AND THIS COMMENT USED TO SAY IT WAS. It read *"there is no JS list to agree with and no
 * contract row"*, which was true when written and became false on 2026-10-22: `js/shared/sports/youth-team-colors.js`
 * mirrors this list for the add-a-kids-team sheet in the WebView, it carries a JS_KOTLIN_CONTRACTS row, and
 * `npm run lint:youth-palette` fails the build when the two differ in value, name OR order. ⇒ **editing this list
 * alone breaks that gate. Change both, in the same commit.** (Recorded rather than silently fixed because the old
 * wording is exactly what would send the next editor to change one side and stop.)
 *
 * Any `#rrggbb` is still valid to `saveYouthTeam`; "Other color…" still takes a typed code.
 *
 * ⚖️ Nine colours added 2026-10-23 on John's report (*"I wasn't able to do light green and no one is going to know hex
 * codes here"*), chosen by surveying the 577 teams in the JS league catalogues rather than by taste: the old sixteen
 * left 8.7 % of real team colours with no near swatch, these bring it to 0.9 %. The full reasoning, including why
 * `Light Green` is here although the pro data ranks it nowhere, is in the JS file's header — one copy, not two.
 */
object YouthTeamColors {
    data class Named(val hex: String, val name: String)

    val PALETTE: List<Named> = listOf(
        Named("#041E42", "Midnight Navy"),
        Named("#0B2265", "Navy"),
        Named("#0033A0", "True Blue"),
        Named("#005A9C", "Royal Blue"),
        Named("#6CACE4", "Sky Blue"),
        Named("#008E97", "Teal"),
        Named("#154734", "Forest Green"),
        Named("#00843D", "Green"),
        Named("#00B140", "Bright Green"),
        Named("#7CD992", "Light Green"),
        Named("#FFD100", "Yellow"),
        Named("#FFB612", "Gold"),
        Named("#CEB888", "Vegas Gold"),
        Named("#FF8200", "Bright Orange"),
        Named("#FA4616", "Orange"),
        Named("#E31837", "Red"),
        Named("#7A0019", "Maroon"),
        Named("#5E0A2F", "Wine"),
        Named("#E0457B", "Pink"),
        Named("#552583", "Purple"),
        Named("#4F2C1D", "Brown"),
        Named("#111111", "Black"),
        Named("#7C878E", "Gray"),
        Named("#C2C3C0", "Silver"),
        Named("#FFFFFF", "White"),
    )

    /** The palette name for a stored hex (case-insensitive), or null when the hex is not in the palette. */
    fun nameOf(hex: String?): String? = PALETTE.find { it.hex.equals(hex, ignoreCase = true) }?.name
}
