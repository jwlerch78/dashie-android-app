package com.dashieapp.Dashie.halite.settings.pages.display

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Display → Theme → Holiday themes (A, John 2026-11-16): the screen's data, read from and written through the
 * dashboard's `window.dashieHolidayThemes` (js/ui/themes/holiday-theme-bridge.js).
 *
 * 🔴 KOTLIN HOLDS NO DATE RULE. Every date, winner and the household's country comes back from the JS resolver the
 * dashboard paints from, so this screen cannot describe a schedule the dashboard does not follow (standing rule 1).
 * The settings are household-wide user_settings keys, JS-owned like eventTheme — no Kotlin pref, nothing to sync.
 *
 * Every bridge call is synchronous on the JS side and returns the new state, so `evaluateJavascript`'s own result is
 * the answer: no new @JavascriptInterface method. A missing bridge (the kiosk shell, or an old webapp) is a named DROP
 * and an empty view, never a silent row.
 */
data class HolidayRow(
    val id: String, val name: String, val on: Boolean, val edited: Boolean, val themeReady: Boolean,
    val start: String?, val end: String?, val startMmDd: String?, val endMmDd: String?, val defaultRule: String?,
)

data class HolidayOverlap(
    val a: String, val b: String, val aName: String, val bName: String, val from: String, val to: String,
    val winner: String, val defaultWinner: String, val mainDaysKept: List<String>, val keptFor: String,
)

data class HolidayThemesView(
    val enabled: Boolean, val country: String?, val countryName: String?,
    val holidays: List<HolidayRow>, val overlaps: List<HolidayOverlap>,
) {
    companion object {
        fun parse(json: String): HolidayThemesView? = try {
            val o = JSONObject(json)
            HolidayThemesView(
                enabled = o.optBoolean("enabled", false),
                country = o.optString("country").takeIf { it.isNotBlank() && it != "null" },
                countryName = o.optString("countryName").takeIf { it.isNotBlank() && it != "null" },
                holidays = o.optJSONArray("holidays").objects().map { h ->
                    HolidayRow(h.getString("id"), h.getString("name"), h.optBoolean("on", true), h.optBoolean("edited"),
                        h.optBoolean("themeReady"), h.str("start"), h.str("end"), h.str("startMmDd"), h.str("endMmDd"), h.str("defaultRule"))
                },
                overlaps = o.optJSONArray("overlaps").objects().map { x ->
                    HolidayOverlap(x.getString("a"), x.getString("b"), x.getString("aName"), x.getString("bName"),
                        x.getString("from"), x.getString("to"), x.getString("winner"), x.getString("defaultWinner"),
                        x.optJSONArray("mainDaysKept").strings(), x.optString("keptFor"))
                },
            )
        } catch (e: Exception) {
            PersistentLog.warn("HolidayThemes", "DROP: HOLIDAYTHEME screen could not read the state (${e.message})")
            null
        }

        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
        private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }
    }
}

object HolidayThemesState {
    private const val TAG = "HolidayThemes"

    /** The last state read, for the rows (and the Theme page's summary). null = not read yet, or unavailable. */
    @Volatile var view: HolidayThemesView? = null
        private set

    /** JSON-quoted, for an argument spliced into the bridge call. */
    fun q(s: String): String = JSONObject.quote(s)

    /**
     * Run `window.dashieHolidayThemes.<call>` in the dashboard and hand back the state it returns.
     * [call] is e.g. `state()` or `setOn("hanukkah", false)`, built only from [q]-quoted values.
     */
    fun call(call: String, onState: (HolidayThemesView?) -> Unit) {
        val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
            PersistentLog.warn(TAG, "DROP: HOLIDAYTHEME screen has no dashboard WebView - $call not run")
            onState(null)
            return
        }
        // BUNDLE-EXEMPT: dashieHolidayThemes — the Holiday themes row is visibleWhen account.isLinked, and a linked
        // device runs the WEBAPP (the kiosk shell is what an unlinked device loads), so the global exists wherever the
        // row is reachable. The kiosk bundle has no holiday controller and must not gain a household theme writer.
        val js = "(function(){try{var a=window.dashieHolidayThemes;if(!a)return 'missing';return a.$call;}" +
            "catch(e){return 'threw: '+(e&&e.message);}})()"
        wv.post {
            wv.evaluateJavascript(js) { raw ->
                val text = try { JSONTokener(raw ?: "null").nextValue() as? String } catch (e: Exception) { null }
                val parsed = when {
                    text == null -> { PersistentLog.warn(TAG, "DROP: HOLIDAYTHEME $call returned no state"); null }
                    text == "missing" -> { PersistentLog.warn(TAG, "DROP: HOLIDAYTHEME window.dashieHolidayThemes is not on this page - $call not run"); null }
                    text.startsWith("threw: ") -> { PersistentLog.warn(TAG, "DROP: HOLIDAYTHEME $call $text"); null }
                    else -> HolidayThemesView.parse(text)
                }
                if (parsed != null) view = parsed
                Log.d(TAG, "$call -> ${if (parsed == null) "none" else "${parsed.holidays.size} holidays, ${parsed.overlaps.size} overlaps"}")
                onState(parsed)
            }
        }
    }
}
