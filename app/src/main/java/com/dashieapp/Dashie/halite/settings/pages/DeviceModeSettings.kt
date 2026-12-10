package com.dashieapp.Dashie.halite.settings.pages

import com.dashieapp.Dashie.halite.settings.settingsDataDelegateOrDrop

import android.util.Log
import com.dashieapp.Dashie.halite.settings.DeviceModeView
import com.dashieapp.Dashie.halite.settings.SettingsActivity

/**
 * The native Account page's "This Device" control — family dashboard vs kid tablet.
 *
 * 🔴 **Kotlin writes nothing.** The two keys behind this (`display.kidsMode`,
 * `display.kidsModeSelection`) have a single writer in JS and are deliberately DUMP_EXEMPT
 * with no Kotlin counterpart. This file reads through `window.dashieDeviceMode.read()` and
 * writes through `.set()`; there is no pref, no `native:` map entry, and no fallback that
 * writes one. Contract row 99; U's kid-tablet spec §5 for why.
 *
 * ⚠️ If the global is missing — an older webapp, or a WebView that has not booted the
 * dashboard — the row DEGRADES to unavailable and logs a DROP. The tempting shortcut at that
 * moment is to have Kotlin write the pref itself; that is the second writer the spec forbids,
 * and it would silently invalidate two gates. Degrade, never fall back.
 */
internal object DeviceModeState {
    private const val TAG = "DeviceModeSettings"

    /** Last payload from JS. In memory for the life of the Settings screen — never persisted,
     *  because persisting it would make Kotlin a second holder of a web-owned value. */
    @Volatile
    var current: DeviceModeView = DeviceModeView.UNAVAILABLE
        private set

    /**
     * No WebView to ask. Distinct from an answer of "not eligible" and from a JS error,
     * because the three want different fixes and collapsing them into one message is how a
     * diagnosis goes to the wrong place — which it did once today already, on a count in this
     * same feature.
     */
    fun noWebView() {
        current = DeviceModeView.UNAVAILABLE
        Log.w(TAG, "DROP: device-mode row unavailable — no WebView to ask (webViewProvider null). Nothing written.")
    }

    fun accept(json: String?) {
        current = DeviceModeView.parse(json)
        if (!current.eligible) {
            // Loud: "no row" and "row hidden because JS never answered" look identical on
            // screen, and only this line tells them apart. The empty payload is the JS
            // catch-branch (no global / read() threw); a populated one means JS answered and
            // said this device may not be a kid tablet.
            Log.w(
                TAG,
                if (json.isNullOrBlank())
                    "DROP: device-mode row unavailable — JS answered nothing (no window.dashieDeviceMode, or read() threw). Kotlin does NOT write the pref."
                else
                    "device-mode row hidden — JS says this device is not eligible (deviceType=${current.deviceType}). Not an error."
            )
        } else {
            Log.i(TAG, "device mode: ${current.mode} / ${current.selection} (${current.kids.size} kid(s))")
        }
        releaseContinuation()
    }

    fun reset() {
        current = DeviceModeView.UNAVAILABLE
    }

    /**
     * One-shot continuation for the NEXT read-back, used by the Display layout dialog to run its
     * step ② only after step ① (`setDeviceMode`) reads back as written. Consumed by [accept].
     */
    @Volatile
    private var afterNextLoad: ((DeviceModeView) -> Unit)? = null

    fun expectNextLoad(continuation: (DeviceModeView) -> Unit) {
        afterNextLoad = continuation
    }

    /** Hand the current state to a waiting continuation, if any (exactly once). */
    internal fun releaseContinuation() {
        val c = afterNextLoad ?: return
        afterNextLoad = null
        c(current)
    }
}

/**
 * Ask JS for the current device mode. Answers land in `onDeviceModeLoaded`, which
 * [wireDeviceModeBridgeCallback] routes into [DeviceModeState].
 */
internal fun SettingsActivity.loadDeviceModeFromJs() {
    // webViewProvider, not the deprecated webViewRef: resolve live, never hold (memory
    // `stale_webview_refs`; the accessor's own deprecation says the same).
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        // Distinct from "JS answered nothing" — see DeviceModeState.noWebView().
        DeviceModeState.noWebView()
        return
    }
    wv.post {
        // BUNDLE-EXEMPT: dashieDeviceMode — this row lives in AccountPageSchema's modeSection,
        // which is gated `visibleWhen = isLinked`. A linked device is by definition running the
        // WEBAPP (the kiosk shell is what an UNlinked device loads), so the global cannot be
        // absent where the row is reachable. The kiosk bundle never boots the dashboard and
        // legitimately has no copy — and adding one would be worse than the gap: it would put a
        // kid-tablet writer into the shell that a signed-out device runs.
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    const api = window.dashieDeviceMode;
                    if (!api) throw new Error('device-mode bridge not installed');
                    const view = await api.read();
                    window.DashieNative.onDeviceModeLoaded(JSON.stringify(view));
                } catch (e) {
                    // Empty payload => DeviceModeView.UNAVAILABLE, i.e. a disabled row.
                    window.DashieNative.onDeviceModeLoaded('');
                }
            })()
            """.trimIndent(),
            null
        )
    }
}

/** Route `onDeviceModeLoaded` into the in-memory state, then re-render. */
internal fun SettingsActivity.wireDeviceModeBridgeCallback(onRefresh: () -> Unit) {
    // ⚠️ This was a bare `?: return` and it cost a diagnosis cycle on a rig: with no bridge the
    // JS answer lands nowhere, so the row was absent and NOTHING was logged — the page looked as
    // if it had never asked. That is the silent-drop class this repo keeps paying for, written by
    // me on the same day I fixed three of them elsewhere. It now goes through the SHARED resolver
    // with the other 15 sites (need 139) rather than carrying its own copy of the message.
    val delegate = settingsDataDelegateOrDrop(
        "DeviceModeSettings.wireDeviceModeBridgeCallback",
        "the device-mode row wiring (the row stays unavailable)"
    ) ?: run {
        DeviceModeState.noWebView()
        return
    }
    delegate.onDeviceModeLoaded = { json ->
        DeviceModeState.accept(json)
        runOnUiThread { onRefresh() }
    }
}

/**
 * Apply a choice through the single JS writer.
 *
 * The result is read back rather than assumed: `set()` returns false for a refused mode or a
 * failed local write, and a row that re-rendered as if the change had landed would be a lie
 * the user could not see through.
 */
internal fun SettingsActivity.setDeviceModeViaJs(
    mode: String,
    selection: String?,
    /** Runs once with the READ-BACK after the write (Display layout dialog, plan §3 step ①). */
    onReadBack: ((DeviceModeView) -> Unit)? = null
) {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        Log.w(TAG_DM, "DROP: cannot set device mode — no WebView. Nothing written.")
        onReadBack?.invoke(DeviceModeView.UNAVAILABLE)
        return
    }
    if (onReadBack != null) DeviceModeState.expectNextLoad(onReadBack)
    val selectionJs = selection?.let { "'${it.replace("'", "\\'")}'" } ?: "null"
    wv.post {
        wv.evaluateJavascript(
            """
            (async () => {
                try {
                    const api = window.dashieDeviceMode;
                    if (!api) throw new Error('device-mode bridge not installed');
                    await api.set('$mode', $selectionJs);
                } catch (e) {
                    console.warn('[DeviceMode] native set failed', e);
                }
                try {
                    const view = await window.dashieDeviceMode.read();
                    window.DashieNative.onDeviceModeLoaded(JSON.stringify(view));
                } catch (e) {
                    window.DashieNative.onDeviceModeLoaded('');
                }
            })()
            """.trimIndent(),
            null
        )
    }
}

private const val TAG_DM = "DeviceModeSettings"

/**
 * Make a just-written device mode take effect: `window.dashieDeviceMode.apply()` (a reload), called
 * LAST by the Display layout dialog (plan §5). Feature-detected: an old webapp without `apply` keeps
 * the change stored-but-unapplied (today's behaviour), and that is logged, not silent.
 */
internal fun SettingsActivity.applyDeviceModeViaJs() {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        Log.w(TAG_DM, "DROP: KIDTABLET cannot apply device mode — no WebView; takes effect on next launch")
        return
    }
    wv.post {
        // BUNDLE-EXEMPT: dashieDeviceMode — the Display layout dialog only offers a kid-tablet change
        // when JS answered the eligibility read, i.e. the webapp (not the kiosk shell) is loaded.
        wv.evaluateJavascript(
            "(function(){ var a = window.dashieDeviceMode; " +
                "if (a && typeof a.apply === 'function') { a.apply(); return 'applied'; } return 'missing'; })()"
        ) { result ->
            if (result?.contains("missing") == true) {
                Log.w(TAG_DM, "DROP: KIDTABLET webapp has no dashieDeviceMode.apply (old webapp) — stored, not applied until next launch")
            } else {
                Log.i(TAG_DM, "KIDTABLET: device mode apply requested ($result)")
            }
        }
    }
}
