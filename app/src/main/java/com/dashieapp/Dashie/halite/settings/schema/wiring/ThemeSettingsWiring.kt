package com.dashieapp.Dashie.halite.settings.schema.wiring

import android.content.Context
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.sidebar.TodayThemeSnapshot
import com.dashieapp.Dashie.sidebar.TodayThemeStore

/**
 * The theme-family value providers for native Settings, and the one fact the Display schema
 * needs about a family that is not the family's NAME: does it have an animated overlay?
 *
 * ── Why this file exists, rather than three more lines in DisplaySettingsWiring ──────────────
 * The Animations toggle and Animation Level were gated on
 * `Condition.NotEquals("display.themeFamily", "default")` — a PROXY for "this family has themed
 * animations" that was true only while `default` was the sole non-animated family. It stopped
 * being true when `blue` shipped: a Blue-theme user sees an Animations toggle that controls
 * nothing, because `interface.themeAnimationsEnabled` gates the theme OVERLAY system
 * (`js/ui/themes/theme-overlay-applier.js:47`) and Blue has no overlay to enable. Every new
 * non-seasonal family Y adds would add another dead toggle.
 *
 * So the condition becomes a property of the family instead of a proxy for it, and the property
 * needs a home that is not a `visibleWhen` argument.
 *
 * ── 🔴 THIS IS A MIRROR, AND IT IS REGISTERED AS ONE ────────────────────────────────────────
 * The ONE WRITER of "which families have an overlay" is JS:
 * `js/ui/themes/theme-overlay-config-registry.js` → `themeFamilyConfigMap`. Kotlin cannot import
 * it — native Settings renders before any WebView answer is available, and the toggle's
 * visibility must be decided synchronously — so this set mirrors those keys. Per standing rule 1
 * that mirror is not left bare: it carries a `JS_KOTLIN_CONTRACTS.md` row and
 * `npm run lint:theme-overlays` compares this set against the registry's keys in the same run.
 *
 * ⚠️ The failure it prevents is silent in BOTH directions, which is why the gate exists rather
 * than a comment: a family added to the JS registry but not here has working animations and no
 * way to turn them on; a family listed here but not in the registry is today's bug again.
 */
object ThemeSettingsWiring {

    /** The SharedPreferences file the WebView's theme choice is mirrored into. */
    private const val THEME_PREFS = "dashie_theme_prefs"

    /**
     * Theme families that have an animated overlay. Mirrors `themeFamilyConfigMap` in
     * `js/ui/themes/theme-overlay-config-registry.js` — keep the two in step; the gate names
     * this constant by symbol, so do not inline it.
     */
    val FAMILIES_WITH_OVERLAY = setOf("halloween", "christmas", "thanksgiving", "hanukkah", "newyear", "valentines", "stpatricks",
        "birthday-blue", "birthday-purple", "birthday-pink", "birthday-green")

    /** Does this family have an animated overlay to switch on? Unknown families: no. */
    fun familyHasOverlay(family: String?): Boolean =
        family != null && FAMILIES_WITH_OVERLAY.contains(family)

    /**
     * The family an AUTOMATIC theme is painting right now (a birthday, or today's holiday), or null. Only what the web
     * reported as PAINTED counts — a held or turned-off holiday is not on screen. Game day paints `gameday`, which has
     * no overlay, so it is not named here.
     */
    fun paintedFamily(s: TodayThemeSnapshot): String? = when {
        s.occasion != null -> s.occasion.family
        s.holiday?.painted == true -> s.holiday.family
        else -> null
    }

    /**
     * Does the dashboard have an overlay to switch on — the household's stored family OR the one painted today?
     *
     * 🔴 John, 2026-11-20 (Fire TV): "our settings page updates lost the ability to turn off theme animations or change
     * from high to low." Automatic holiday themes (11-16) paint Thanksgiving RENDER-ONLY (js/ui/themes/holiday-slot.js
     * — `display.themeFamily` is never written by a holiday), so a household on Default/Blue watched an animated
     * overlay while this gate, reading only the stored family, hid both rows. Asking about the stored family alone is
     * the same proxy defect this file was written to remove, one level over.
     */
    fun hasOverlayNow(storedFamily: String?, today: TodayThemeSnapshot): Boolean =
        familyHasOverlay(storedFamily) || familyHasOverlay(paintedFamily(today))

    private fun storedFamily(context: Context): String =
        context.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE)
            .getString("theme_family", "default") ?: "default"

    /**
     * Registers the theme-family values the Display page reads. Called from
     * `DisplaySettingsWiring.registerDisplayPagePreferences`, which used to hold them inline.
     */
    fun registerThemeValues(vp: HaliteSettingsValueProvider, context: Context) {
        // Theme family (synced to WebView settingsStore)
        vp.registerString("display.themeFamily",
            getter = { storedFamily(context) },
            setter = {
                context.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE)
                    .edit().putString("theme_family", it).apply()
            })

        // Theme display (read-only)
        vp.registerString("display.themeDisplay",
            getter = {
                when (val family = storedFamily(context)) {
                    "default" -> "Default"
                    "halloween" -> "Halloween"
                    "christmas" -> "Christmas"
                    "thanksgiving" -> "Thanksgiving"
                    "hanukkah" -> "Hanukkah"
                    "newyear" -> "New Year"
                    "valentines" -> "Valentine's"
                    "stpatricks" -> "St. Patrick's"
                    "birthday-blue" -> "Birthday Blue"
                    "birthday-purple" -> "Birthday Purple"
                    "birthday-pink" -> "Birthday Pink"
                    "birthday-green" -> "Birthday Green"
                    else -> family.replaceFirstChar { it.uppercase() }
                }
            },
            setter = { })

        // 🔴 Read-only and DERIVED: the Animations rows gate on this, not on the family name.
        // A row that asks "which family is this?" to decide whether animations exist is the
        // defect this replaces.
        vp.registerReadOnlyBoolean("display.themeHasOverlay") {
            hasOverlayNow(storedFamily(context), TodayThemeStore.snapshot)
        }
    }
}
