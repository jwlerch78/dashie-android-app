package com.dashieapp.Dashie.halite.kidboot

import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.dashieapp.Dashie.halite.kidboot.bundle.KidAppBundleHolder
import com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleResponder

/**
 * What a Dashie Kids install does that the family app does not (KS-STRUCTURE-dashie-kids-a4-start.md, O 10-16):
 *  1. [startUrl]: `<DASHIE_URL>/kid/app.html` wherever the app picks "the dashboard URL". MainUrlHandler asks this
 *     first, so start, sign-out, crash recovery and navigation all agree;
 *  2. [installKidModeSeed]: `dashie-kids-mode=true` before ANY script on the dashboard origin, on EVERY page load.
 *     kid/app.html bounces to `/` without it, and sign-out clears it (so it is re-seeded on every load). It no
 *     longer guards the dashboard trial: dashboard-trial-start.js refuses a Kids build by itself (isKidsApp(), the
 *     iOS snapshot, the package-name fallback; KS read 10-18), so a missing seed costs the bounce, not a trial.
 *     The kid SELECTION is left alone: absent reads as all kids (device-mode.js normalizeKidSelection);
 *  3. [afterSignIn]: after the one first-run sign-in on `/login/`, go to kid/app.html.
 * Every member is a no-op unless `BuildConfig.KIDS_APP` (the dashieKids* flavors).
 *
 * Markers: `KIDSAPP: start url <url>`, `KIDSAPP: kid-mode seed installed (document-start) for <origin>`,
 * `DROP: KIDSAPP document-start scripts unsupported …`, `KIDSAPP: signed in on <path> -> loading <entry>`.
 */
object KidsAppBoot {
    private const val TAG = "KidsApp"

    /** Runs before any page script; a storage failure must never break the page. */
    const val SEED_SCRIPT = "try{localStorage.setItem('dashie-kids-mode','true')}catch(e){}"

    @Volatile internal var enabled: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
    @Volatile internal var dashieUrl: () -> String = { com.dashieapp.Dashie.BuildConfig.DASHIE_URL }

    private val origin: String? get() = KidBundleResponder.originOf(Uri.parse(dashieUrl()))

    /** Null outside Dashie Kids: the caller keeps its own answer. */
    fun startUrl(): String? {
        if (!enabled()) return null
        val url = dashieUrl().trimEnd('/') + KidAppBundleHolder.ENTRY_PATH
        Log.i(TAG, "KIDSAPP: start url $url")
        return url
    }

    /** Call right after a main WebView is created, before its first load. */
    fun installKidModeSeed(webView: WebView, supported: () -> Boolean = { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }): Boolean {
        if (!enabled()) return false
        val o = origin
        if (o == null) {
            Log.w(TAG, "DROP: KIDSAPP no dashboard origin in DASHIE_URL '${dashieUrl()}' - kid mode is not seeded")
            return false
        }
        if (!supported()) {
            Log.w(TAG, "DROP: KIDSAPP document-start scripts unsupported on this WebView (${WebViewCompat.getCurrentWebViewPackage(webView.context)?.versionName ?: "?"}) - " +
                "kid mode is not seeded before /login/; kid/app.html will bounce to the family dashboard until it is")
            return false
        }
        WebViewCompat.addDocumentStartJavaScript(webView, SEED_SCRIPT, setOf(o))
        Log.i(TAG, "KIDSAPP: kid-mode seed installed (document-start) for $o")
        return true
    }

    /**
     * After the webapp says it is signed in (JsBridgeSystemDelegate.onDashieAuthComplete): the URL to load, or null
     * to stay. Pure. Already on the kid page (it authenticates too) ⇒ stay, logged at debug so a no-op and a broken
     * check do not look alike.
     */
    fun afterSignIn(currentUrl: String?): String? {
        if (!enabled()) return null
        val path = currentUrl?.let { Uri.parse(it).path }
        if (path == KidAppBundleHolder.ENTRY_PATH) {
            Log.d(TAG, "KIDSAPP: signed in on the kid page - staying")
            return null
        }
        val target = startUrl() ?: return null
        Log.i(TAG, "KIDSAPP: signed in on ${path ?: "?"} -> loading ${KidAppBundleHolder.ENTRY_PATH}")
        return target
    }

    /** Tests only. */
    internal fun resetForTest() {
        enabled = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
        dashieUrl = { com.dashieapp.Dashie.BuildConfig.DASHIE_URL }
    }
}
