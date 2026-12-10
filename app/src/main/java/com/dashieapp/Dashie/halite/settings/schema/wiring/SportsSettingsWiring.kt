package com.dashieapp.Dashie.halite.settings.schema.wiring

import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider

/**
 * Value-provider wiring for the Sports settings page.
 *
 * ── WHY ITS OWN FILE (2026-11-21) ──────────────────────────────────────────────
 * Extracted from [ConnectionSettingsWiring], which `app/file-size-gate.gradle` refused at 832
 * lines against its 800 budget when the sports WIDGET toggle's registration landed. The gate's own
 * remedy is "split the file by responsibility", and Sports is the cleanest seam in it: the sports
 * keys share no state with Connection, Music, Account, Subscription, Locations, Chores or Calendar,
 * and the block moved here whole, unchanged.
 *
 * 📌 Callers and doc references were updated with it. `SettingsSchemaWiring` calls this object now;
 * `ConnectionSettingsWiring` holds nothing sports-related.
 *
 * ── OWNERSHIP, which is why almost every setter here is empty ──────────────────
 * JS owns every `sports.*` value in `user_settings`. Kotlin MIRRORS them so the rows can render
 * without a round trip through the WebView, and the writes that persist go out through the toggle
 * interceptors in `SettingsCallbackWiring`. A setter added here "for symmetry" would make Kotlin
 * the writer — the ownership inversion `JsBridgeSportsDelegate`'s header and the `sports`
 * NON_DEVICE classification both rest on.
 */
object SportsSettingsWiring {

    // ── Sports ───────────────────────────────────────────────────

    /**
     * Read-only display values for the Sports page (Piece 0, v1).
     *
     * Registered read-only ON PURPOSE. `sports.targetCalendarId` is an ACCOUNT-level household
     * choice owned by JS in `user_settings`; Kotlin only mirrors it. A setter here would make
     * Kotlin the writer, which is the ownership inversion `JsBridgeSportsDelegate`'s header and
     * the `sports` NON_DEVICE classification both rest on. The picker writes by asking JS through
     * the WebView (the `CalendarItemEditing.addCalendarTag` precedent) — a later unit.
     */
    fun registerSportsPreferences(
        vp: HaliteSettingsValueProvider,
        context: android.content.Context
    ) {
        val prefs = com.dashieapp.Dashie.halite.preferences.SportsPreferences(context)
        // The native youth-team screen's draft keys (A s198): registered once, so they exist before any screen opens.
        YouthTeamEditState.register(vp)
        vp.registerString("sports.selectedTeamsDisplay",
            getter = {
                // Pro and college only — the Kids' teams section lists its own (John, 2026-09-16).
                when (val n = prefs.selectedTeams().size) {
                    0 -> "None"
                    1 -> "1 team"
                    else -> "$n teams"
                }
            },
            setter = { })
        vp.registerString("sports.targetCalendarDisplay",
            getter = {
                // Empty means NO TARGET CHOSEN — never a default. Falling back to the id when the
                // name has not arrived beats showing "Not set" for a target that IS set.
                if (!prefs.hasTarget) "Not set"
                else prefs.targetCalendarName.ifEmpty { prefs.targetCalendarId }
            },
            setter = { })

        // ── Game day (board: OCCASION THEMES) ────────────────────────────────
        //
        // 🔴 ONE REGISTRATION PER KEY, AND THAT IS WHAT MAKES TWO PAGES SAFE. The Sports page and
        // the Theme page both render `EventThemeSection`, and `HaliteSettingsValueProvider`
        // dispatches by KEY — so whichever doorway the user is standing in reaches THIS setter.
        // There is no second writer to drift from it, which is the seam rule satisfied by
        // construction rather than by a gate.
        //
        // 🔴 THESE SETTERS WRITE THE MIRROR ONLY. The JS write — which is the one that PERSISTS,
        // because JS owns both keys in `user_settings` — happens in the toggle INTERCEPTOR
        // registered in `SettingsCallbackWiring`, which runs BEFORE this and only calls `proceed()`
        // (hence this setter) once the call has gone out.
        //
        // ⚠️ Doing the JS push here instead would be the obvious shape and it is wrong twice over:
        // the interceptor path would double-dispatch, and — the one that actually bites — the
        // adapter flips the Switch OPTIMISTICALLY, so on a failed push this setter would decline to
        // write while `refreshItems()` left the Switch visually ON. `SchemaSettingsFragment:578-585`
        // spells out why: DiffUtil sees no model change and skips the rebind, so only the
        // interceptor's `cancel()` → `forceRebindAllItems()` snaps it back.
        vp.registerBoolean("eventTheme.enabled",
            getter = { prefs.eventThemeEnabled },
            setter = { prefs.eventThemeEnabled = it })

        // ── The sports WIDGET axis (John, 2026-11-21) ────────────────────────
        //
        // 🔴 THE COHORT FALLBACK IS RESOLVED **HERE, IN THE GETTER**, and that is what makes the
        // row correct without any value being written anywhere. `sports.widgetEnabled` is
        // TRI-STATE: an explicit choice wins, and an un-chosen household falls back to the beta
        // cohort. A getter can express that; a stored default cannot.
        //
        // ⚠️ `SchemaItem.Toggle.defaultValue` CANNOT do this job, and the reason is worth knowing
        // before reaching for it: `SchemaSettingsFragment.kt:284` renders a Toggle as
        // `isChecked = valueProvider.getBoolean(settingKey)` and never consults `defaultValue` at
        // all. So a cohort-dependent default plumbed through a schema would render as OFF for a
        // beta household whose widget is actually ON — a control that visibly disagrees with the
        // screen, which is the defect `SportsPageSchema`'s own header warns about.
        //
        // ⚠️ `FeatureVisibilityPreferences` is constructed INSIDE the getter, not captured: the
        // access level is empty from process start until JS syncs it, so a value read once at
        // wiring time would pin every household to the pre-sync answer. Precedent two hundred
        // for the same reason in `ConnectionSettingsWiring`'s `hasBetaAccess()` getter (cited by NAME,
        // not line: that file was resized by this very extraction, so a line number would be stale).
        //
        // 🔴 THE SETTER WRITES THE MIRROR ONLY — the JS write that PERSISTS happens in the toggle
        // INTERCEPTOR in `SettingsCallbackWiring`, for the same reason as the two keys above: only
        // the interceptor can `cancel()` and snap the optimistically-flipped Switch back when the
        // dashboard is unreachable. And it writes an EXPLICIT choice, which is correct — a tap IS a
        // choice, and from this moment the cohort no longer decides for this household.
        vp.registerBoolean("sports.widgetEnabled",
            getter = {
                prefs.widgetEnabledChoice
                    ?: com.dashieapp.Dashie.halite.preferences.AlphaSurfaces.sportsWidgetDefault(
                        com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(context).accessLevel
                    )
            },
            setter = { prefs.setWidgetEnabledChoice(it) })
    }
}
