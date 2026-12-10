package com.dashieapp.Dashie.halite.settings

import android.util.Log
import android.webkit.WebView
import java.lang.ref.WeakReference

/**
 * Answers the ONE question the Debbie Elmer sitting exists to answer:
 * **on this hardware, in this session, would the OLD stored `WeakReference` have been null at the
 * moment the user tapped a toggle?**
 *
 * ## 🔴 Why an instrument and not just "try it and see"
 * The fix (resolve live through a provider) *prevents* the failure, so on a fixed build a working
 * toggle proves nothing on its own — it is equally consistent with *"the fix worked"* and with
 * *"the WebView was never collected, so nothing was being tested."* Those need different next
 * steps: the first closes the case, the second says the null-ref hypothesis is **not** Debbie's
 * cause and the JS no-op path is what to chase. **A run that cannot distinguish them is an empty
 * run**, and an instrument with no prediction is just a number to rationalize afterwards (T).
 *
 * So this holds a **canary** `WeakReference` captured at exactly the moment and from exactly the
 * object the pre-fix code captured — `MainControlCenterFactory`, Control-Center open — and reports
 * whether it has been collected. It is **observation only**: nothing branches on it, so it cannot
 * change the behaviour it is measuring.
 *
 * ## Reading the result (this is the discriminator, and it is decisive)
 * | canary at toggle time | meaning |
 * |---|---|
 * | **CLEARED** | Debbie's precondition reproduces on this hardware. The pre-fix build WOULD have dropped the toggle silently. The null-ref path is live and the fix is the right fix. |
 * | **ALIVE** through repeated toggles under pressure | the precondition did **not** occur — a passing toggle here says nothing about the fix, and the JS no-op becomes the leading candidate. |
 *
 * ⚠️ **CLEARED is the informative outcome; ALIVE is the honest null result, not a pass.** Do not
 * report a green run as "fixed" if the canary never cleared — that is the component/outcome trap
 * with a device attached.
 *
 * 📌 A cleared canary is not proof the referent was collected *because of memory pressure* — it
 * proves only that nothing strongly held it. That is exactly the pre-fix condition, which is what
 * we are testing, so the distinction does not weaken the read.
 */
object SettingsWebViewCanary {

    private const val TAG = "WebViewCanary"

    @Volatile private var canary: WeakReference<WebView>? = null
    @Volatile private var armedAtMs: Long = 0L
    @Volatile private var everCleared: Boolean = false

    /**
     * Capture the canary at the pre-fix capture point. Called from the SAME site that used to do
     * `webViewRef = WeakReference(webViewProvider())`, so the canary's lifetime is the lifetime the
     * old stored ref would have had.
     */
    fun arm(wv: WebView?, nowMs: Long) {
        canary = wv?.let { WeakReference(it) }
        armedAtMs = nowMs
        everCleared = false
        Log.i(TAG, "CANARY armed (webView=${if (wv != null) "present" else "NULL at capture"})")
    }

    /**
     * Report the canary's state. Call at every interesting moment (a toggle, a settings open) so
     * the log carries the answer next to the action it explains.
     *
     * @return true when the canary is CLEARED, i.e. the pre-fix code would have failed here.
     */
    fun checkAndLog(where: String, nowMs: Long): Boolean {
        val ref = canary
        if (ref == null) {
            Log.w(TAG, "CANARY $where: never armed — Control Center was not the entry path")
            return false
        }
        val alive = ref.get() != null
        val ageMs = nowMs - armedAtMs
        if (!alive) {
            everCleared = true
            // Distinctive and grep-able. THIS LINE IS THE FINDING: it says the pre-fix build would
            // have silently dropped whatever the user just did.
            Log.w(TAG, "CANARY CLEARED at $where after ${ageMs}ms — the pre-fix stored ref " +
                "WOULD HAVE BEEN NULL here, so a pre-fix build drops this action silently")
        } else {
            Log.i(TAG, "CANARY alive at $where after ${ageMs}ms — pre-fix build would have worked " +
                "too; this action does NOT exercise the null-ref hypothesis")
        }
        return !alive
    }

    /** For a end-of-sitting summary line. */
    fun everCleared(): Boolean = everCleared
}
