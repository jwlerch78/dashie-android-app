package com.dashieapp.Dashie.sidebar

/**
 * What "Change today's theme" offers, and what is on screen now: ONE list, rendered by the dashboard's chooser
 * ([EventThemePopout.bindChooser], from the header and from the hamburger's Theme row) AND by Settings → Theme →
 * Change today's theme (halite/settings/pages/display/ThemeTodayPage.kt). John, 2026-11-18: "call up the options that
 * are typically available from the theme changer in the submenu on the main dashboard" — so the two cannot be two
 * lists (standing rule 1; a second copy is how a row appears on one surface and not the other).
 *
 * John's holiday ruling, same day ("Holiday row + one 'off'"): every theme that can show TODAY is a row, and
 * "No theme today" always means the household's own theme.
 *
 * Pure: no views, no Android. Native still decides nothing — every input is what the web reported on the payload.
 */
data class TodayThemeSnapshot(
    val state: EventThemeState? = null,
    val occasion: EventThemeOccasion? = null,
    val holiday: EventThemeHoliday? = null,
)

sealed class TodayThemeOption {
    abstract val label: String
    abstract val checked: Boolean

    /** A team playing today or later this week (game day's rows, as before). */
    data class Team(val choice: EventThemeState.Choice, override val checked: Boolean) : TodayThemeOption() {
        override val label get() = choice.label
    }

    /** Today's holiday — painted, held under a higher theme, or turned off for today. */
    data class Holiday(val holiday: EventThemeHoliday, override val checked: Boolean) : TodayThemeOption() {
        override val label get() = holiday.name
    }

    /** "No theme today": the household's own theme. */
    data class NoTheme(override val checked: Boolean) : TodayThemeOption() {
        override val label get() = NO_THEME_LABEL
    }

    /** "Clear birthday theme" — an action, never checked; only while a birthday is painted. */
    data class ClearBirthday(val occasion: EventThemeOccasion) : TodayThemeOption() {
        override val label get() = CLEAR_BIRTHDAY_LABEL
        override val checked get() = false
    }

    companion object {
        const val NO_THEME_LABEL = "No theme today"
        const val CLEAR_BIRTHDAY_LABEL = "Clear birthday theme"
    }
}

/** What an automatic theme is painting right now, for Settings' NOW SHOWING and Display's Theme row. */
data class TodayThemeNow(val name: String, val kind: String)

object TodayThemeOptions {

    /** Teams, then the holiday, then "No theme today", then "Clear birthday theme" — the chooser's order. */
    fun build(s: TodayThemeSnapshot): List<TodayThemeOption> {
        val teams = s.state?.choices.orEmpty()
        val painted = s.state?.current?.teamKey
        val out = mutableListOf<TodayThemeOption>()
        teams.forEach { out += TodayThemeOption.Team(it, checked = it.teamKey == painted) }
        s.holiday?.let { out += TodayThemeOption.Holiday(it, checked = it.painted) }
        // "No theme today" has something to turn off only when a team or a holiday is eligible today.
        if (teams.isNotEmpty() || s.holiday != null) out += TodayThemeOption.NoTheme(checked = isOwnThemeChosen(s))
        s.occasion?.let { out += TodayThemeOption.ClearBirthday(it) }
        return out
    }

    /** The household chose its own theme for today, and nothing automatic is painting. */
    fun isOwnThemeChosen(s: TodayThemeSnapshot): Boolean =
        now(s) == null && (s.state?.isOff == true || s.holiday?.offToday == true)

    /** Anything to change today at all. */
    fun hasAny(s: TodayThemeSnapshot): Boolean = build(s).isNotEmpty()

    /**
     * What is painting, in John's order (2026-10-06: birthday > game day > holiday), or null for the household's own
     * theme. Only what the web reported as PAINTED counts: a held or turned-off holiday is not on screen.
     */
    fun now(s: TodayThemeSnapshot): TodayThemeNow? = when {
        s.occasion != null -> TodayThemeNow(birthdayName(s.occasion), "Birthday theme")
        s.state?.current != null -> TodayThemeNow("${s.state.current.label} game day", "Game-day theme")
        s.holiday?.painted == true -> TodayThemeNow(s.holiday.name, "Holiday theme")
        else -> null
    }

    private fun birthdayName(o: EventThemeOccasion): String =
        o.names.firstOrNull()?.let { "$it’s birthday" } ?: "Birthday"
}
