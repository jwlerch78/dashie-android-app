package com.dashieapp.Dashie.sidebar

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The last theme payload's "today" half, for a surface that is NOT the sidebar: Settings runs in its own activity
 * (SettingsActivity) and cannot reach [NativeSidebarController]'s fields. Written in ONE place — the same
 * `setThemeColors` parse that fills the sidebar's copy — so the dashboard chooser and Settings read one answer.
 *
 * Listeners hear every change, so an open Settings screen redraws when its own choice comes back from the web as a
 * fresh payload (the web repaints, then pushes; Settings never guesses the outcome).
 */
object TodayThemeStore {
    @Volatile var snapshot: TodayThemeSnapshot = TodayThemeSnapshot()
        private set

    private val listeners = CopyOnWriteArrayList<(TodayThemeSnapshot) -> Unit>()

    fun set(next: TodayThemeSnapshot) {
        if (next == snapshot) return
        snapshot = next
        listeners.forEach { runCatching { it(next) } }
    }

    fun addListener(l: (TodayThemeSnapshot) -> Unit) { listeners += l }
    fun removeListener(l: (TodayThemeSnapshot) -> Unit) { listeners -= l }
}
