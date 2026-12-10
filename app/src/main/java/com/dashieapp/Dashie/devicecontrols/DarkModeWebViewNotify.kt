package com.dashieapp.Dashie.devicecontrols

import android.util.Log
import android.webkit.WebView
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The ONE place Kotlin tells the page its color scheme changed. Logs the OUTCOME, not the attempt.
 *
 * ## Why this exists (D-100 half ②, `ThatTallGuy21` / dashie-android-app #11)
 *
 * He drives Dark Mode from Home Assistant; at sunrise an automation turns it off and his dashboard
 * can stay dark until he presses Refresh WebView. The path is wired end to end — the HA command
 * flips the system night mode, repaints six native surfaces, and pushes `onColorSchemeChanged` into
 * the WebView, and that facade genuinely exists in both `kiosk-shell.bundle.js` and
 * `js/ui/theme-applier.js`. So this was never an unwired path.
 *
 * 🔴 **The reason it sat undiagnosed for 18 days is that the line was `evaluateJavascript("if
 * (window.onColorSchemeChanged) …", null)` — hand-copied at SEVEN sites, six of them with a `null`
 * result callback, no `else` branch, and not one of them writing to [PersistentLog].** The guard
 * makes a missing facade a silent no-op, so on a remote device a push that did nothing and a push
 * that worked are indistinguishable in every log we could ever collect. The one copy that did warn
 * (the sidebar's) warned to `console.warn`, inside the WebView — which does not reach a diagnostics
 * upload either.
 *
 * ⇒ This object replaces all seven. It asks the PAGE what happened and logs that: `ok`, `missing`
 * (the facade is not defined — a `DROP:`) or `threw`. Standing rule 2: no silent drops.
 *
 * @param persistSuccess false for the page-load push, which fires on every `onPageFinished`
 *   INCLUDING iframe sub-navigations — persisting those would bury the rare real events it exists
 *   to surface. A miss is always persisted, whatever the caller.
 */
object DarkModeWebViewNotify {

    private const val TAG = "DarkModeNotify"
    private const val FACADE = "window.onColorSchemeChanged"

    fun push(webView: WebView, isDark: Boolean, source: String, persistSuccess: Boolean = true) {
        // Every former call site either already posted to the main thread or ran on it;
        // posting here makes that the helper's business instead of each caller's.
        webView.post {
            val js = "(function(){try{" +
                "if(typeof $FACADE!=='function')return 'missing';" +
                "$FACADE($isDark);return 'ok';" +
                "}catch(e){return 'threw: '+(e&&e.message);}})()"
            try {
                webView.evaluateJavascript(js) { raw ->
                    val outcome = raw?.trim()?.trim('"')?.replace("\\\"", "\"") ?: "null-result"
                    val detail = "colorScheme push isDark=$isDark source=$source -> $outcome"
                    if (outcome == "ok") {
                        Log.i(TAG, "🌓 $detail")
                        if (persistSuccess) PersistentLog.info("THEME", detail)
                    } else {
                        // `missing` is the live hypothesis for #11: the page has no facade (wrong
                        // page, or the theme JS has not initialised yet), so the write applied to
                        // the OS and nothing told the dashboard.
                        val msg = "DROP: $detail — the page did not apply it; " +
                            "the dashboard keeps its previous theme until something reloads it"
                        Log.w(TAG, "🌓 $msg")
                        PersistentLog.warn("THEME", msg)
                    }
                }
            } catch (e: Exception) {
                val msg = "DROP: colorScheme push isDark=$isDark source=$source — ${e.message}"
                Log.w(TAG, "🌓 $msg")
                PersistentLog.warn("THEME", msg)
            }
        }
    }
}
