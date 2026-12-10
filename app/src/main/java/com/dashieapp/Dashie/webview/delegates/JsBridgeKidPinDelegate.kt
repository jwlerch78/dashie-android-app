package com.dashieapp.Dashie.webview.delegates

// BRIDGE-DYNAMIC: window.$KID_PARENT_LEGAL_READY (showKidParentLegal) - the name is the const below,
// "__dashieKidParentLegal", the same literal js/kid-app/kid-parent-legal.js exports as KID_PARENT_LEGAL_READY
// (contract "KIDS OUTBOUND ACCOUNT + LEGAL LINKS"); KidTabletParentSchemaTest pins this interpolation's text.

import android.app.Activity
import com.dashieapp.Dashie.halite.kidboot.KidsBrowserPick
import com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy
import android.widget.Toast
import android.net.Uri
import android.content.Intent
import android.content.Context
import android.webkit.WebView
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.diagnostics.ProvenanceReporter
import com.dashieapp.Dashie.halite.lock.HouseholdPinProtocol
import com.dashieapp.Dashie.halite.lock.HouseholdPinStore
import com.dashieapp.Dashie.halite.lock.KidPinGate
import com.dashieapp.Dashie.halite.lock.KidsParentsLinkPass
import org.json.JSONObject

/**
 * The household PIN's bridge (kid tablet MVP B1, KS). Two calls from the page:
 *  - `setHouseholdPin(json)`: the settings sync pushes `family.householdPin` here (SETTINGS_KEY_MAP, both account
 *    push sites); "" = no PIN;
 *  - `householdPinProtocol(version)`: the page speaks the PIN tri-state (D-307), so NOT_RECEIVED may deny;
 *  - `requestKidPin(requestId, reason)`: asks the grown-up gate ([KidPinGate]). The answer reaches the page as the
 *    window event 'kid-pin-result' detail { requestId, granted } (js/shared/kid-tablet/kid-pin.js), the same
 *    CustomEvent pattern as the kid-friend bridge.
 */
class JsBridgeKidPinDelegate(
    private val context: Context,
    private val webView: WebView,
    private val halitePrefs: () -> HalitePreferences?,
) {
    private val pins by lazy { HouseholdPinStore(context) }

    fun setHouseholdPin(json: String) = pins.set(json)

    /** The page speaks the PIN tri-state (D-307, HouseholdPinProtocol). Additive: old pages never call it. */
    fun householdPinProtocol(version: Int) {
        webView.post {
            notePageSource()
            HouseholdPinProtocol.announce(version)
        }
    }

    /** runtime= for the KIDPIN DROPs; WebView.url is UI-thread only. */
    private fun notePageSource() {
        HouseholdPinProtocol.lastPageSource = ProvenanceReporter.classifyJsSource(webView.url ?: "")
    }

    fun requestKidPin(requestId: String, reason: String) {
        val activity = context as? Activity
        val prefs = halitePrefs()
        if (activity == null || prefs == null) {
            PersistentLog.warn(TAG, "DROP: KIDPIN request $reason - no activity or prefs; answering no")
            answer(requestId, false)
            return
        }
        activity.runOnUiThread {
            notePageSource()
            KidPinGate.forActivity(activity, prefs).ask(reason) { granted -> answer(requestId, granted) }
        }
    }

    /**
     * D-441 / B10 (KS, O approved 10-23): the ONLY way a Dashie Kids page leaves the app. Every other route out is refused
     * natively (KidsOutboundPolicy, in both WebView hooks). The parent PIN is asked every time EXCEPT a link from a Parents
     * session entered with a verified PIN, which spends the one-shot pass native minted at the tap (C, John 11-20;
     * KidsParentsLinkPass) and logs `no second ask (parents pass)`. Every other ask logs `KIDPIN: asked reason=outbound-link`.
     * No PIN set -> refused with U's prompt (John 10-23); not received -> refused. On a grant: the system browser, outside
     * the app. Answers 'kid-open-external-result' {requestId, opened, why}.
     */
    fun openExternal(requestId: String, url: String) {
        val host = try { java.net.URI(url).host } catch (_: Exception) { null }
        fun done(opened: Boolean, why: String) {
            PersistentLog.info(TAG, "KIDSLINK: openExternal $host -> ${if (opened) "opened" else "denied($why)"}")
            answerOpen(requestId, opened, why)
        }
        if (!com.dashieapp.Dashie.BuildConfig.KIDS_APP) {
            PersistentLog.warn(TAG, "DROP: KIDSLINK openExternal outside Dashie Kids - refused")
            return done(false, "not-kids")
        }
        if (!KidsOutboundPolicy.openableExternally(url)) return done(false, "not-https")
        val activity = context as? Activity
        val prefs = halitePrefs()
        if (activity == null || prefs == null) {
            PersistentLog.warn(TAG, "DROP: KIDSLINK openExternal - no activity or prefs; refusing")
            return done(false, "no-activity")
        }
        activity.runOnUiThread {
            notePageSource()
            when (KidsOutboundPolicy.outboundFor(pins.state())) {
                KidsOutboundPolicy.Outbound.DENY_NO_PIN -> {
                    Toast.makeText(activity, KidsOutboundPolicy.NO_PIN_PROMPT, Toast.LENGTH_LONG).show()
                    done(false, "no-pin")
                }
                KidsOutboundPolicy.Outbound.DENY_NOT_RECEIVED -> {
                    Toast.makeText(activity, KidPinGate.NOT_RECEIVED_HINT, Toast.LENGTH_LONG).show()
                    done(false, "not-received")
                }
                // C (John 11-20): a link from a Parents session entered with a verified PIN carries a one-shot pass that
                // NATIVE minted at the tap (KidsParentsLinkPass); spend it instead of asking a second time.
                KidsOutboundPolicy.Outbound.ASK -> if (KidsParentsLinkPass.consume(requestId)) {
                    PersistentLog.info(TAG, "KIDSLINK: openExternal $host -> no second ask (parents pass)")
                    openInBrowser(activity, url, host, requestId)
                } else KidPinGate.forActivity(activity, prefs).ask(OUTBOUND_REASON) { granted ->
                    // "wrong-pin" is the wire value shared with iOS + the page, and it also covers Cancel / Forgot PIN.
                    // A WRONG entry is told apart only by LockDialogs' "Incorrect PIN attempt n of 5" (D-505).
                    if (!granted) {
                        PersistentLog.info(TAG, "KIDSLINK: openExternal $host -> denied(wrong-pin): the pad refused, was cancelled or Forgot PIN - nothing opens")
                        return@ask answerOpen(requestId, false, "wrong-pin")
                    }
                    openInBrowser(activity, url, host, requestId)
                }
            }
        }
    }

    /**
     * D-512 (b): a browser, never one of our apps. On vc474 a plain ACTION_VIEW raised "Open with" listing Dashie Kids
     * first, and the old marker logged "opened" for that chooser. Each outcome now names where the link went.
     */
    private fun openInBrowser(activity: Activity, url: String, host: String?, requestId: String) {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val pm = activity.packageManager
        val found = pm.queryIntentActivities(view, 0).map { it.activityInfo }
        val default = pm.resolveActivity(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val target = when (val pick = KidsBrowserPick.pick(found.map { it.packageName }, default)) {
            is KidsBrowserPick.Pick.Package -> Intent(view).setPackage(pick.pkg) to "opened in ${pick.pkg}"
            is KidsBrowserPick.Pick.Chooser -> {
                val ours = found.filter { KidsBrowserPick.isOurs(it.packageName) }
                    .map { android.content.ComponentName(it.packageName, it.name) }.toTypedArray()
                Intent.createChooser(view, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ours) to
                    "chooser of ${pick.browsers.size} browsers (${pick.browsers.joinToString()}; ${ours.size} of ours excluded)"
            }
            KidsBrowserPick.Pick.None -> {
                PersistentLog.warn(TAG, "DROP: KIDSLINK openExternal $host -> denied(no-browser): no browser outside Dashie " +
                    "(candidates: ${found.joinToString { it.packageName }.ifEmpty { "none visible" }}) - nothing opens")
                return answerOpen(requestId, false, "no-browser")
            }
        }
        try {
            activity.startActivity(target.first.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            PersistentLog.info(TAG, "KIDSLINK: openExternal $host -> ${target.second}")
            answerOpen(requestId, true, "pin")
        } catch (e: Exception) {
            PersistentLog.warn(TAG, "DROP: KIDSLINK openExternal $host -> denied(no-browser): ${target.second} failed: ${e.message}")
            answerOpen(requestId, false, "no-browser")
        }
    }

    private fun answerOpen(requestId: String, opened: Boolean, why: String) {
        val detail = JSONObject().put("requestId", requestId).put("opened", opened).put("why", why)
        val js = "window.dispatchEvent(new CustomEvent('kid-open-external-result', { detail: $detail }));"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    /** The chip's tap: the same sheet as the Control Center "Kid lock" row (KidLockSheet). */
    fun showKidLockSheet() {
        val activity = context as? Activity
        val prefs = halitePrefs()
        if (activity == null || prefs == null) {
            PersistentLog.warn(TAG, "DROP: KIDLOCK sheet - no activity or prefs")
            return
        }
        activity.runOnUiThread { com.dashieapp.Dashie.halite.lock.KidLockSheet.show(activity, prefs) }
    }

    /**
     * "Add/Edit Tasks & Rewards" (John 10-20): the native Parents page has closed Settings; the Dashie Kids page opens its
     * phone QR sheet on [KID_PARENT_PHONE_QR_EVENT] (js/shared/kid-tablet/kid-phone-qr-sheet.js, contract row "KID PARENT
     * PHONE QR", held equal by kid-parent-phone-qr.contract.test.js). No ack: the page logs KIDQRSHEET shown, or a DROP
     * for an unknown target; a page with no listener (the family app) is why the tile is Dashie Kids only.
     */
    fun showKidParentPhoneQr(target: String) {
        val detail = JSONObject().put("target", target)
        PersistentLog.info(TAG, "KIDPARENT: phone QR event dispatched target=$target (no ack - the page logs KIDQRSHEET)")
        webView.post { webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('$KID_PARENT_PHONE_QR_EVENT', { detail: $detail }));", null) }
    }

    /**
     * D-492 (KS structure, O ruled (A) 10-25): Privacy policy / Terms of service. The native Parents page has closed
     * Settings; the Dashie Kids page maps [doc] to config.js LEGAL_URLS and opens it through openExternal (the parent PIN
     * every time). Kotlin sends ONLY the name. O's condition (standing rule 2): a row that opens nothing must be LOUD - so
     * the page must have said it is listening ([KID_PARENT_LEGAL_READY], set by js/kid-app/kid-parent-legal.js), and if it
     * has not, nothing is dispatched and this logs a DROP. Contract row "KIDS OUTBOUND ACCOUNT + LEGAL LINKS".
     */
    fun showKidParentLegal(doc: String, pass: String? = null) {
        val detail = JSONObject().put("doc", doc).apply { if (pass != null) put("pass", pass) }
        val js = "(function(){if(window.$KID_PARENT_LEGAL_READY!==true)return 'no-listener';" +
            "window.dispatchEvent(new CustomEvent('$KID_PARENT_LEGAL_EVENT',{detail:$detail}));return 'sent';})()"
        webView.post {
            webView.evaluateJavascript(js) { result ->
                if (result?.contains("sent") == true) {
                    PersistentLog.info(TAG, "KIDPARENT: legal event dispatched doc=$doc (the page logs KIDLEGAL)")
                } else {
                    PersistentLog.warn(TAG, "DROP: KIDPARENT legal doc=$doc - the page is not listening (result=$result); nothing opens")
                }
            }
        }
    }

    private fun answer(requestId: String, granted: Boolean) {
        val detail = JSONObject().put("requestId", requestId).put("granted", granted)
        val js = "window.dispatchEvent(new CustomEvent('kid-pin-result', { detail: $detail }));"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private companion object {
        const val TAG = "KidPinGate"
        const val KID_PARENT_PHONE_QR_EVENT = "kid-parent-phone-qr"
        const val KID_PARENT_LEGAL_EVENT = "kid-parent-legal"
        const val KID_PARENT_LEGAL_READY = "__dashieKidParentLegal"
        /** The KIDPIN reason for every openExternal ask (O: one `KIDPIN: asked reason=outbound-link` line per open). */
        const val OUTBOUND_REASON = "outbound-link"
    }
}
