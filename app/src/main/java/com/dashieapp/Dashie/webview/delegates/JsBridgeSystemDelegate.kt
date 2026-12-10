package com.dashieapp.Dashie.webview.delegates

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.DashieDeviceAdminReceiver
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.edition.brandName

/**
 * JS bridge delegate for device administration, boot settings, Locations/Chores/
 * Calendar JSON settings passthrough, and Dashie account linking.
 *
 * Extracted from JsBridgeSettingsDelegate in Phase 7 (structural split).
 */
class JsBridgeSystemDelegate(
    private val context: Context,
    private val webView: WebView,
    private val halitePrefs: () -> HalitePreferences?,
    /**
     * True while a cloud→Kotlin settings apply is running (board D-017). A provider, not a
     * captured value, for the same reason the WebView is one: the notifier outlives and is
     * replaced independently of this delegate. Defaults to "not applying" so a caller that has
     * not wired it keeps the old behaviour rather than silently refusing writes.
     */
    private val settingsApplyInFlight: () -> Boolean = { false },
    /** Whether THIS DEVICE is a kid tablet (KidTabletDeviceGate; a device fact, not a role). Defaults
     *  to false so an unwired caller keeps today's behaviour. */
    private val isKidTabletDevice: () -> Boolean = { false },
    /** SignOutUiReset.resetKidState on the registry's holders. Defaults to a no-op so an unwired caller
     *  keeps today's behaviour; [clearAccountDataLocal] logs when it runs. */
    private val resetKidState: () -> Unit = {}
) {
    companion object {
        private const val TAG = "JsBridgeSystem"

        /**
         * Kid-tablet plan §3 (1.4b, part 1): refuse a cloud replay of `setLayoutMode` while a local
         * layout choice is still pending upload. Pure, for unit tests. Not D-017 residue ① (see setLayoutMode).
         */
        internal fun shouldRefusePendingUploadReplay(applyInFlight: Boolean, pendingUpload: Boolean): Boolean =
            applyInFlight && pendingUpload
    }

    // Callbacks
    var onRequestDeviceAdmin: (() -> Unit)? = null
    var onReturnHomeTimeoutChanged: ((Int) -> Unit)? = null

    // ============================================
    // Advanced Settings
    // ============================================

    fun isDeviceAdminActive(): Boolean =
        com.dashieapp.Dashie.halite.DeviceAdminHelper.isActive(context)

    fun requestDeviceAdmin() {
        Log.i(TAG, "🔧 requestDeviceAdmin()")
        webView.post { onRequestDeviceAdmin?.invoke() }
    }

    fun setReturnHomeTimeout(seconds: Int) {
        halitePrefs()?.performance?.returnHomeTimeout = seconds
        Log.i(TAG, "Return to home timeout set to ${seconds}s")
        onReturnHomeTimeoutChanged?.invoke(seconds)
    }

    fun setMemoryRecoveryEnabled(enabled: Boolean) {
        halitePrefs()?.performance?.memoryRecoveryEnabled = enabled
        Log.i(TAG, "Memory recovery ${if (enabled) "enabled" else "disabled"}")
    }

    // ============================================
    // Boot Settings
    // ============================================

    fun getBootSettings(): String {
        val prefs = halitePrefs() ?: HalitePreferences(context)
        return org.json.JSONObject(mapOf(
            "startOnBoot" to prefs.sleep.startOnBoot,
            "launchOnWake" to prefs.sleep.launchOnWake,
            "useExactAlarms" to prefs.performance.useExactAlarms,
            "autoReloadOnCrash" to prefs.performance.autoReloadOnCrash,
            "pinAppWhenLocked" to prefs.lock.pinAppWhenLocked,
            "isDeviceOwner" to isDeviceOwnerApp()
        )).toString()
    }

    fun setStartOnBoot(enabled: Boolean) {
        Log.i(TAG, "📱 setStartOnBoot($enabled)")
        val prefs = halitePrefs() ?: HalitePreferences(context)
        prefs.sleep.startOnBoot = enabled
    }

    fun setAutoReloadOnCrash(enabled: Boolean) {
        Log.i(TAG, "📱 setAutoReloadOnCrash($enabled)")
        halitePrefs()?.performance?.autoReloadOnCrash = enabled
    }

    fun setPinAppWhenLocked(enabled: Boolean) {
        Log.i(TAG, "📱 setPinAppWhenLocked($enabled)")
        val prefs = halitePrefs() ?: HalitePreferences(context)
        prefs.lock.pinAppWhenLocked = enabled
    }

    /**
     * Check if this app is set as the device owner.
     * Device owner enables silent lock task mode (no toast, blocks notification shade).
     * Set via ADB: adb shell dpm set-device-owner <package>/<receiver>
     */
    fun isDeviceOwnerApp(): Boolean =
        com.dashieapp.Dashie.halite.DeviceAdminHelper.isDeviceOwnerApp(context)

    /**
     * Relinquish device owner privileges.
     * After this, screen pinning reverts to standard behavior (shows toast).
     * Re-enabling requires ADB access.
     * @return true if successfully relinquished, false on error or not device owner
     */
    fun relinquishDeviceOwner(): Boolean {
        val dpm = com.dashieapp.Dashie.halite.DeviceAdminHelper.dpm(context) ?: return false
        if (!com.dashieapp.Dashie.halite.DeviceAdminHelper.isDeviceOwnerApp(context)) return false
        try {
            dpm.clearDeviceOwnerApp(context.packageName)
            Log.i(TAG, "📱 Device owner relinquished successfully")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "📱 Failed to relinquish device owner: ${e.message}")
            return false
        }
    }

    /**
     * Show native confirmation dialog for relinquishing device owner.
     * On confirm, calls relinquishDeviceOwner() and notifies JS of result.
     */
    fun showRelinquishDeviceOwnerConfirmation() {
        val activity = context as? Activity ?: return
        activity.runOnUiThread {
            val dialogView = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)

            dialogView.findViewById<TextView>(R.id.dialogTitle).text = "Relinquish Device Owner"
            dialogView.findViewById<TextView>(R.id.dialogMessage).text =
                "This will remove Device Owner privileges from ${activity.brandName()}. Screen pinning will revert to showing the \"app is pinned\" notification.\n\nTo re-enable, you will need ADB access."

            val dialog = AlertDialog.Builder(activity)
                .setView(dialogView)
                .setCancelable(true)
                .create()

            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialogView.findViewById<Button>(R.id.buttonNegative).setOnClickListener {
                dialog.dismiss()
            }

            dialogView.findViewById<Button>(R.id.buttonPositive).text = "Relinquish"
            dialogView.findViewById<Button>(R.id.buttonPositive).setOnClickListener {
                dialog.dismiss()
                val success = relinquishDeviceOwner()
                webView.post {
                    webView.evaluateJavascript(
                        // BUNDLE-EXEMPT: _onDeviceOwnerRelinquished — response callback — only evaluated in reply to a webapp bridge call
                        "window._onDeviceOwnerRelinquished && window._onDeviceOwnerRelinquished($success)",
                        null
                    )
                }
            }

            dialog.show()
        }
    }

    // ============================================
    // Locations Settings
    // ============================================

    fun getLocationsSettings(): String {
        val prefs = halitePrefs()?.locations ?: return "{}"
        return org.json.JSONObject().apply {
            put("trackingEnabled", prefs.trackingEnabled)
            put("travelTimeEnabled", prefs.travelTimeEnabled)
            put("earlyArrivalGames", prefs.earlyArrivalGames)
            put("earlyArrivalPractices", prefs.earlyArrivalPractices)
            put("earlyArrivalOther", prefs.earlyArrivalOther)
            put("trafficModel", prefs.trafficModel)
            put("showRadiusCircles", prefs.showRadiusCircles)
            put("notificationSounds", prefs.notificationSounds)
        }.toString()
    }

    fun setLocationsSettings(json: String) {
        Log.i(TAG, "📍 setLocationsSettings")
        val prefs = halitePrefs()?.locations ?: return
        try {
            val obj = org.json.JSONObject(json)
            if (obj.has("trackingEnabled")) prefs.trackingEnabled = obj.getBoolean("trackingEnabled")
            if (obj.has("travelTimeEnabled")) prefs.travelTimeEnabled = obj.getBoolean("travelTimeEnabled")
            if (obj.has("earlyArrivalGames")) prefs.earlyArrivalGames = obj.getInt("earlyArrivalGames")
            if (obj.has("earlyArrivalPractices")) prefs.earlyArrivalPractices = obj.getInt("earlyArrivalPractices")
            if (obj.has("earlyArrivalOther")) prefs.earlyArrivalOther = obj.getInt("earlyArrivalOther")
            if (obj.has("trafficModel")) prefs.trafficModel = obj.getString("trafficModel")
            if (obj.has("showRadiusCircles")) prefs.showRadiusCircles = obj.getBoolean("showRadiusCircles")
            // Device-scoped: getLocationsSettings already emits it; without this
            // branch a cloud/restore value never reached the pref (get/set asymmetry).
            if (obj.has("notificationSounds")) prefs.notificationSounds = obj.getBoolean("notificationSounds")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse locations settings JSON", e)
        }
    }

    // ============================================
    // Chores & Rewards Settings
    // ============================================

    fun getChoresRewardsSettings(): String {
        val prefs = halitePrefs()?.choresRewards ?: return "{}"
        return org.json.JSONObject().apply {
            put("choresEnabled", prefs.choresEnabled)
            put("anyoneEnabled", prefs.anyoneEnabled)
            val participants = prefs.getParticipants()
            put("participants", if (participants != null) org.json.JSONArray(participants) else org.json.JSONObject.NULL)
            put("upcomingDays", prefs.upcomingDays)
            put("rewardsEnabled", prefs.rewardsEnabled)
        }.toString()
    }

    fun setChoresRewardsSettings(json: String) {
        Log.i(TAG, "✅ setChoresRewardsSettings")
        val prefs = halitePrefs()?.choresRewards ?: return
        try {
            val obj = org.json.JSONObject(json)
            if (obj.has("choresEnabled")) prefs.choresEnabled = obj.getBoolean("choresEnabled")
            if (obj.has("anyoneEnabled")) prefs.anyoneEnabled = obj.getBoolean("anyoneEnabled")
            if (obj.has("participants")) {
                if (obj.isNull("participants")) {
                    prefs.setParticipants(null)
                } else {
                    val arr = obj.getJSONArray("participants")
                    prefs.setParticipants((0 until arr.length()).map { arr.getString(it) })
                }
            }
            if (obj.has("upcomingDays")) prefs.upcomingDays = obj.getInt("upcomingDays")
            if (obj.has("rewardsEnabled")) prefs.rewardsEnabled = obj.getBoolean("rewardsEnabled")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse chores/rewards settings JSON", e)
        }
    }

    // ============================================
    // Calendar Settings
    // ============================================

    // Week-start vocabulary bridge. start_week_on is persisted full-word
    // ("sunday"/"monday"/"saturday") so the native picker (CalendarPageSchema)
    // and value provider stay consistent, but the JS widget + settingsStore +
    // web all speak the abbreviated form ("sun"/"mon"/"sat"). Translate at this
    // JS-bridge boundary so the SYNCED value matches the widget; a full word
    // reaching settingsStore.calendar.startWeekOn fails the widget's `=== 'mon'`
    // check and silently falls back to Sunday.
    private fun abbrevWeekStart(full: String?): String = when (full) {
        "monday", "mon" -> "mon"
        "saturday", "sat" -> "sat"
        else -> "sun"
    }
    private fun fullWeekStart(abbrev: String?): String = when (abbrev) {
        "mon", "monday" -> "monday"
        "sat", "saturday" -> "saturday"
        else -> "sunday"
    }

    /**
     * The device-class default for `hours_to_show`, as a string. One call site's worth of indirection
     * so the four readers of this pref cannot drift apart again (they were four hard-coded "auto"s).
     */
    private fun hoursToShowDefault(): String =
        com.dashieapp.Dashie.halite.preferences.CalendarHoursDefault.defaultFor(context)

    /**
     * Scalar readback for SETTINGS_KEY_MAP's per-key `nativeGet`. Deliberately NOT the category blob
     * (`_nativeGet`): a category-wide readback would make every calendar key Kotlin-canonical in the
     * upload snapshot, which is a much larger behavioural change than this one default needs.
     */
    fun getCalendarHoursToShow(): String {
        val prefs = context.getSharedPreferences("dashie_calendar_prefs", Context.MODE_PRIVATE)
        return prefs.getString("hours_to_show", hoursToShowDefault()) ?: hoursToShowDefault()
    }

    fun getCalendarSettings(): String {
        val prefs = context.getSharedPreferences("dashie_calendar_prefs", Context.MODE_PRIVATE)
        // scroll_time is persisted as a string for legacy reasons — emit it as
        // an int to JS so Supabase / localStorage / settingsStore all agree on
        // type. Without this coerce, user_devices.calendar.scrollTime lands as
        // "6" (string) while the JS Settings UI writes 6 (int), and the four
        // storage layers drift on every diff.
        val scrollTimeStr = prefs.getString("scroll_time", "8") ?: "8"
        val scrollTime = scrollTimeStr.toIntOrNull() ?: 8
        return org.json.JSONObject().apply {
            put("enabled", prefs.getBoolean("calendar_enabled", true))
            put("scrollTime", scrollTime)
            put("startWeekOn", abbrevWeekStart(prefs.getString("start_week_on", "sunday")))
            // Vertical density preset, per-device. The DEFAULT is derived from the device class
            // (CalendarHoursDefault) rather than hard-coded "auto", so a device that never set it
            // reports the value it should actually use. Explicit prefs win — getString only falls
            // back when the key is absent, so this is a default argument, not a migration.
            put("hoursToShow", prefs.getString("hours_to_show", hoursToShowDefault()) ?: hoursToShowDefault())
            // NEEDS-DEVICE-VERIFICATION (calendar.writeAccess native UI, 2026-07-15) — built while owner away from devices
            // writeAccess is ACCOUNT-level like startWeekOn; no vocabulary bridge
            // needed (values none|touch|voice|both match web/cloud verbatim).
            put("writeAccess", prefs.getString("write_access", "touch"))
        }.toString()
    }

    fun setCalendarSettings(json: String) {
        Log.i(TAG, "📅 setCalendarSettings")
        val prefs = context.getSharedPreferences("dashie_calendar_prefs", Context.MODE_PRIVATE)
        try {
            val obj = org.json.JSONObject(json)
            val edit = prefs.edit()
            if (obj.has("enabled")) edit.putBoolean("calendar_enabled", obj.getBoolean("enabled"))
            if (obj.has("scrollTime")) {
                // Accept either int (new path) or string (legacy JS caller) —
                // JSONObject.optInt coerces numeric strings so "6" and 6 both work.
                edit.putString("scroll_time", obj.optInt("scrollTime", 8).toString())
            }
            // Accept abbreviated (web/widget/cloud) or full-word (legacy) and
            // persist full-word so the native picker's option match still works.
            if (obj.has("startWeekOn")) edit.putString("start_week_on", fullWeekStart(obj.getString("startWeekOn")))
            // NEEDS-DEVICE-VERIFICATION (calendar.writeAccess native UI, 2026-07-15) — built while owner away from devices
            // writeAccess (account-level) round-trips verbatim — persist as-is.
            if (obj.has("writeAccess")) edit.putString("write_access", obj.getString("writeAccess"))
            // 🔴 ADDED 2026-09-30. This branch DID NOT EXIST, and SETTINGS_KEY_MAP's comment for
            // `hoursToShow` asserted that it "Reaches Kotlin via the setCalendarSettings JSON blob"
            // — a mechanism that had never been built. The blob push sent the key and this method
            // dropped it silently, so a web/Console hours change rendered correctly in the widget
            // while the native picker kept showing a stale value. The false comment is why it
            // survived: readers trusted the sentence instead of checking for the branch.
            if (obj.has("hoursToShow")) edit.putString("hours_to_show", obj.getString("hoursToShow"))
            edit.commit()
            // CLAUDE.md rule 2 (no silent drops): the defect above was a key this blob accepted from
            // JS and then discarded without a sound. Anything unhandled now says so by name, so the
            // next key added to the JS side cannot repeat it.
            val handled = setOf("enabled", "scrollTime", "startWeekOn", "writeAccess", "hoursToShow")
            obj.keys().forEach { k ->
                if (k !in handled) Log.w(TAG, "DROP: setCalendarSettings ignored unmapped key '$k' — add a branch or remove it from SETTINGS_KEY_MAP.calendar")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse calendar settings JSON", e)
        }
    }

    // ============================================
    // Dashie Account
    // ============================================

    fun onDashieAuthComplete(email: String) {
        Log.i(TAG, "🔐 Dashie auth complete: $email")
        val prefs = halitePrefs() ?: com.dashieapp.Dashie.halite.HalitePreferences(context)
        // IDENTITY-SET marker. This links the device off a JS-side assertion alone — the
        // webapp calls it whenever IT considers itself authenticated (auth-initializer.js)
        // — with no check that a credential actually landed natively. That is how a revoked
        // tablet ends up announcing an account it cannot authenticate as; KioskJwtRefresher's
        // reconcileStaleIdentity now cleans it up, and this line says who caused it.
        if (prefs.connection.supabaseJwt.isEmpty()) {
            Log.w(TAG, "IDENTITY-SET: onDashieAuthComplete('$email') linking with NO native credential")
        }
        // Read BEFORE the kioskProvisionedSession write below clears it — the row-182 belt
        // needs the value as it was on entry.
        val wasKioskProvisioned = prefs.account.kioskProvisionedSession
        prefs.account.isLinked = true
        prefs.account.email = email
        // Dashie Kids: the first sign-in happens on /login/; go to the kid page (no-op in every other flavor).
        webView.post { com.dashieapp.Dashie.halite.kidboot.KidsAppBoot.afterSignIn(webView.url)?.let { webView.loadUrl(it) } }
        // 🔴 THE FIX (Thread M, 2026-08-01): a login the user performed on this device is by
        // definition NOT kiosk-provisioned. Nothing used to clear this, so an HA-displaying
        // tablet that signed in normally kept the kiosk Account section forever — asserting a
        // false origin and withholding Sign Out on a rationale that did not apply to the
        // session, which left no working on-device control at all.
        prefs.account.kioskProvisionedSession = false
        // 🔴 Row 182 (2026-09-06) — the site John's Samsung actually walked through, and the
        // reason the two layout-mode sites are not enough on their own. This is the
        // full-dashboard link (the web /login calls EITHER this OR returnToKioskAfterSignIn,
        // never both), so a device that arrives here is a dashboard device — but the wizard's
        // layout picker usually does NOT fire a layout change, because "widgets" is already
        // the default. See the D.52 comment below, which exists for exactly that reason: the
        // auto-pin needed a site here because SettingsCallbackWiring's kiosk→widgets branch
        // never ran. haOnlyDisplay had the identical hole and no site here at all.
        //
        // ⚠️ BELT on a household-provisioned kiosk. auth-initializer.js calls this whenever the
        // WEBAPP considers itself authenticated (see the IDENTITY-SET marker above), so this is
        // not a layout event and must not be treated as one on a device whose HA display is a
        // product decision rather than a user's. Such a device should never load the webapp at
        // all — determineInitialUrl() hands it the HA shell while showsDashboard is false — so
        // this is defence against a path we do not expect, and NOT the mechanism of row 182:
        // the Samsung was a D2 voice-only sign-in, where kioskProvisionedSession is false.
        if (wasKioskProvisioned) {
            Log.w(TAG, "DROP: not clearing haOnlyDisplay — onDashieAuthComplete on a " +
                "kiosk-PROVISIONED session; its HA display is not this login's to revoke")
        } else {
            prefs.account.clearHaOnlyDisplay("onDashieAuthComplete('$email') — full-dashboard sign-in")
            // John's Samsung, 2026-09-11: this cleared haOnlyDisplay and left forceKioskMode
            // set, so signing in — and even signing out and back in — rendered the full
            // dashboard while the Control Center kept hiding every Dashie Features card.
            // A full-dashboard sign-in is by definition a device that is not showing HA.
            // Same `wasKioskProvisioned` guard as above: a provisioned kiosk's HA display is
            // not this login's to revoke.
            if (prefs.account.clearForcedKiosk("onDashieAuthComplete('$email') — full-dashboard sign-in")) {
                // 🔴 CLEARING THE FLAG ALONE IS HALF A FIX, and half-fixing this exact pair is
                // what row 182 was. John's Samsung, 2026-09-11: kiosk device, signed into an
                // account that already held a JWT, webapp auto-authenticated and rendered the
                // full calendar with all his events — while the device still stored
                // `layout_mode = "kiosk"` AND `force_kiosk_mode = true`. Both agreed with each
                // other and both disagreed with what was on the screen.
                //
                // So the flag was never the whole story: the rendered view had already moved to
                // the dashboard and the STORED MODE had not. Clearing forceKioskMode here would
                // restore the Control Center's Dashie Features section and leave layout_mode
                // lying — trading one silent contradiction for another.
                //
                // "widgets" rather than a remembered previous value on purpose: nothing records
                // what the device showed before kiosk, and maybeRestoreFromHaOnly already picks
                // exactly this when it restores a full-Dashie layout. One destination, one
                // precedent.
                if (prefs.display.layoutMode == "kiosk") {
                    prefs.display.layoutMode = "widgets"
                    Log.i(TAG, "FORCEKIOSK: layout_mode kiosk → widgets — a full-dashboard " +
                        "sign-in is showing the dashboard, so the stored mode must say so")
                }
            }
        }
        // Force-pin the sidebar for users without an HA setup + no advanced
        // controls. Triggered on every sign-in (sign-up flow OR existing
        // sign-in via the "Sign in with Google" button), since neither path
        // is guaranteed to call setHaEnabled. We key off isSetupComplete
        // (false for non-HA users) rather than haEnabled (which only flips
        // false post-setHaEnabled). Idempotent.
        if (!prefs.connection.isSetupComplete && !prefs.connection.advancedTabletControlsEnabled
            && !prefs.display.dashMenuPinned) {
            prefs.display.dashMenuPinned = true
            Log.i(TAG, "🏠 Force-pinning sidebar from onDashieAuthComplete (no HA setup, no advanced)")
            context.sendBroadcast(
                android.content.Intent("com.dashieapp.Dashie.ACTION_REFRESH_SIDEBAR_PIN").apply {
                    setPackage(context.packageName)
                }
            )
        } else if (prefs.connection.isSetupComplete
            && !prefs.account.firstKioskToWidgetsAutoPinDone) {
            // D.52 follow-up — fresh signup from HA-kiosk state. The
            // welcome wizard's layout-mode picker often doesn't fire a
            // real layout change (default is already "widgets"), so
            // the SettingsCallbackWiring kiosk → widgets check never
            // triggers. Pin here instead, gated on the one-shot
            // firstKioskToWidgetsAutoPinDone flag so we only do this
            // for the user's very first account on this device.
            prefs.display.dashMenuPinned = true
            prefs.account.firstKioskToWidgetsAutoPinDone = true
            Log.i(TAG, "🏠 Force-pinning sidebar from onDashieAuthComplete (first signin after HA-kiosk)")
            context.sendBroadcast(
                android.content.Intent("com.dashieapp.Dashie.ACTION_REFRESH_SIDEBAR_PIN").apply {
                    setPackage(context.packageName)
                }
            )
        }
    }

    /**
     * Voice-only kiosk sign-in complete (kiosk cloud/voice onboarding). The user
     * added a Dashie account from the Voice & AI cloud-activation dialog (flow=voice)
     * to enable cloud voice — they are NOT trialing the full dashboard. Link the
     * account but keep the device in KIOSK mode: set haOnlyDisplay=true so
     * showsDashboard stays false (AccountPreferences), then switch the WebView back
     * to the HA kiosk shell (ACTION_SWITCH_TO_KIOSK → determineInitialUrl(), which
     * returns the shell once showsDashboard is false). No dashboard, no setup wizard,
     * no 30-day trial (the account is created ha_only via device_type='ha_app').
     *
     * Distinct from onDashieAuthComplete (the full-dashboard link, which also
     * auto-pins the widgets sidebar) — the web /login calls exactly one of the two.
     */
    fun returnToKioskAfterSignIn(email: String) {
        Log.i(TAG, "🔐 Voice-only kiosk sign-in complete: $email — caching session, staying in kiosk")
        val prefs = halitePrefs() ?: com.dashieapp.Dashie.halite.HalitePreferences(context)
        // The device-flow JWT lives in THIS WebView's localStorage (still on the
        // Dashie /login origin). Scrape it into native prefs BEFORE navigating to
        // the HA kiosk shell — once the WebView loads HA, the Dashie-origin JWT is
        // unreachable (SupabaseTokenExtractor's canonical constraint; the same
        // reason KioskSessionProvisioner exists). Without this the device is
        // "linked" with NO credential and Settings shows it signed out. Mirrors the
        // provisioner's post-JWT block: cache credential → set identity → push
        // session to the WebView stack → hand back to the shell.
        // @JavascriptInterface runs off the UI thread → post to the WebView.
        webView.post {
            com.dashieapp.Dashie.halite.SupabaseTokenExtractor.extractAndCache(webView, prefs.connection) { cached ->
                val account = prefs.account
                account.email = email
                account.authUserId = prefs.connection.supabaseUserId
                account.haOnlyDisplay = true   // D2: logged in, but keep displaying HA
                // Direct voice-only account (NOT a household-shared kiosk): Sign Out
                // sticks here, so Account should offer it. Marks this apart from a
                // KioskSessionProvisioner session (which re-provisions on boot).
                account.haOnlyVoiceSignup = true
                account.isLinked = true
                if (cached) {
                    com.dashieapp.Dashie.halite.auth.KioskSessionInjector.push(prefs)
                    Log.i(TAG, "🔐 Voice-only kiosk session cached (hasJwt) — logged in, staying on HA")
                } else {
                    Log.w(TAG, "IDENTITY-SET: voice-only sign-in linked '$email' with NO credential " +
                        "(no JWT found in WebView) — KioskJwtRefresher will reconcile this away")
                }
                context.sendBroadcast(
                    android.content.Intent("com.dashieapp.Dashie.ACTION_SWITCH_TO_KIOSK").apply {
                        setPackage(context.packageName)
                    }
                )
            }
        }
    }

    /**
     * Called from the Dashie login page when the user clicks
     * "Connect to Home Assistant". Sets a one-shot pref flag, then triggers
     * the existing sign-out flow (which clears Dashie auth and reloads the
     * kiosk shell). The kiosk-overlay onboarding controller reads + clears
     * the flag on init and jumps straight to the HA config screen.
     */
    fun requestHaSetup() {
        Log.i(TAG, "🏠 HA setup requested from login page")
        com.dashieapp.Dashie.halite.HalitePreferences(context).connection.pendingHaSetup = true
        onDashieSignOut()
    }

    /** Read the pendingHaSetup flag — called by JS on onboarding init. */
    fun getPendingHaSetup(): Boolean {
        return com.dashieapp.Dashie.halite.HalitePreferences(context).connection.pendingHaSetup
    }

    /** Clear the pendingHaSetup flag once consumed. */
    fun clearPendingHaSetup() {
        com.dashieapp.Dashie.halite.HalitePreferences(context).connection.pendingHaSetup = false
    }

    /**
     * Set the per-device home_assistant.enabled flag. Used by the JS auth
     * flow when the user creates a Dashie account (mode=create) — the
     * fresh-install default is true, but a user explicitly creating a
     * Dashie account is on the non-HA path.
     */
    fun setHaEnabled(enabled: Boolean) {
        Log.i(TAG, "🏠 setHaEnabled($enabled) from JS")
        val prefs = com.dashieapp.Dashie.halite.HalitePreferences(context)
        prefs.connection.haEnabled = enabled
        // Force-pin the sidebar for non-HA / no-advanced users at the moment
        // their non-HA path is committed. The initial force-pin in
        // NativeSidebarController.initialize() runs before this JS bridge
        // call (haEnabled still at the fresh-install default of true), so
        // it skips. Updating the pref here matches the controller's "fresh
        // non-HA user" intent (no recovery path in the hamburger popout
        // for them, so we keep the sidebar pinned). MainBroadcastManager
        // listens for ACTION_REFRESH_SIDEBAR_PIN and re-applies live.
        if (!enabled && !prefs.connection.advancedTabletControlsEnabled
            && !prefs.connection.isCustomUrlKiosk) {
            prefs.display.dashMenuPinned = true
            Log.i(TAG, "🏠 Force-pinning sidebar (non-HA, no advanced controls)")
            context.sendBroadcast(
                android.content.Intent("com.dashieapp.Dashie.ACTION_REFRESH_SIDEBAR_PIN").apply {
                    setPackage(context.packageName)
                }
            )
        }
    }

    /**
     * Set display.layoutMode from JS — used by the welcome wizard's
     * Display Mode picker so users can choose "widgets" vs "single_panel"
     * during onboarding without going through native Settings.
     *
     * Mirrors the SettingsCallbackWiring "notifyLayoutModeChanged"
     * callback the schema-driven settings UI uses, but we don't run
     * the kiosk-switch path here because the wizard only offers
     * non-kiosk modes (kiosk is reserved for HA-only).
     */
    /**
     * D.70 — set `display.permissionPromptDeclined` from JS. Called from
     * the welcome wizard's "Skip for Now" button on the device-
     * permissions step. Without this, MainServiceManager
     * .validateApiPermissionsOnResume → MainPermissionDelegate
     * .checkAndRequestApiPermissions re-prompts on the very next resume
     * (HA-enabled-tablet branch), ignoring the user's "later" choice.
     * The flag is honored by checkAndRequestApiPermissions's existing
     * `permissionPromptDeclined` guard. User can re-enable from API
     * settings (clears the flag), per the pref's documented contract.
     */
    fun setPermissionPromptDeclined(declined: Boolean) {
        Log.i(TAG, "🔐 setPermissionPromptDeclined($declined) from JS")
        val prefs = com.dashieapp.Dashie.halite.HalitePreferences(context)
        prefs.display.permissionPromptDeclined = declined
    }

    /**
     * D-017 (C): the webapp finished uploading [category] to the cloud. Lets a Kotlin caller that
     * is about to destroy the webapp's document — the kiosk switch — wait for the upload first.
     * Additive `@JavascriptInterface`, so an older webapp that never calls it simply times out.
     */
    fun onSettingsUploaded(category: String) {
        // Kid-tablet plan §3 (1.4b, part 3): a confirmed `display` upload means the local layoutMode
        // choice has reached the cloud, so the pending flag clears here, INCLUDING a LATE ack that
        // arrives after SettingsUploadAck's waiter timed out and was removed (which it would drop).
        // Without this, part 1's reader (below, in setLayoutMode) would refuse cloud layout changes
        // forever after one timeout (SettingsCallbackWiring.kt's own "a stuck one" warning).
        if (category == "display") {
            val display = halitePrefs()?.display
            if (display?.layoutModePendingUpload == true) {
                display.layoutModePendingUpload = false
                Log.i(TAG, "📐 display upload confirmed — layoutModePendingUpload cleared")
            }
        }
        com.dashieapp.Dashie.halite.preferences.SettingsUploadAck.notifyUploaded(category)
    }

    fun setLayoutMode(mode: String) {
        Log.i(TAG, "📐 setLayoutMode($mode) from JS")
        if (mode != "widgets" && mode != "single_panel") {
            Log.w(TAG, "📐 setLayoutMode: ignoring unsupported mode '$mode'")
            return
        }
        val prefs = com.dashieapp.Dashie.halite.HalitePreferences(context)
        if (prefs.display.layoutMode == mode) {
            Log.d(TAG, "📐 setLayoutMode: already at '$mode', skipping")
            return
        }
        // ── D-017 (B): a CLOUD APPLY may not take a device out of kiosk ──────────────────
        // Measured on John's Fire TV, 2026-09-17: he chose kiosk in Settings → Display, and the
        // device came back on the dashboard after every relaunch. The choice never reached the
        // cloud (the handler navigates to the kiosk shell before the webapp can upload it), so
        // the stale cloud `layoutMode="widgets"` was replayed into THIS method seconds into each
        // launch and evicted him — twice in one capture, via `KIOSK_CLEARED_BY_JS_LAYOUT` below.
        //
        // At this setter a stale cloud replay and a user picking a dashboard are identical. The
        // only thing that distinguishes them is whether an apply is in flight, which the notifier
        // already tracks for its own echo-suppression — so that fact is read, not re-invented.
        //
        // ⚠️ BROAD form, John's explicit call (2026-09-17, verbatim: "broad") over the narrower
        // "only while an upload is pending". The cost, stated because it is a real behaviour
        // change: a DELIBERATE remote un-kiosk — from the console or another device — arrives the
        // same way and is refused too. A local choice always works.
        if (com.dashieapp.Dashie.halite.preferences.KioskModeWriter.shouldRefuseCloudKioskClear(
                settingsApplyInFlight(), prefs.display.layoutMode, mode)) {
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("KIOSK",
                "KIOSK_CLEAR_REFUSED: cloud apply tried setLayoutMode('$mode') on a kiosk device — " +
                    "refused, local choice wins (D-017)")
            return
        }
        // ── Kid tablet (plan §3, task 1.4): a CLOUD apply may not move a kid tablet off single panel.
        // Beside D-017's guard and in its shape. JS also forces single panel in the resolver; this
        // keeps KOTLIN's stored copy from drifting, so native chrome (orientation row, bottom bar)
        // stays consistent with what JS renders.
        if (com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate.shouldRefuseCloudLayoutChange(
                settingsApplyInFlight(), isKidTabletDevice(), mode)) {
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("KIDTABLET",
                "KIDTABLET_LAYOUT_REFUSED: cloud apply tried setLayoutMode('$mode') on a kid tablet — " +
                    "refused, kid tablets are forced to single_panel")
            return
        }
        // ── Kid-tablet plan §3 (1.4b, part 1): a local layout choice whose upload is still
        // UNCONFIRMED is not overwritten by a cloud replay. The layout dialog applies on a timeout
        // (never strand the exit), so without this the boot apply could replay the OLD cloud layout
        // over it. Refuses only during a cloud→Kotlin apply; a local write never reaches this setter.
        // ⚠️ This reader is for the kid-tablet dialog's path and does NOT discharge D-017 residue ①
        // (DisplayPreferences.layoutModePendingUpload KDoc): the kiosk refusal still keys on
        // applyInFlight alone, John's "broad" rule. On the kiosk path this adds nothing, since D-017
        // already refuses every cloud clear of a kiosk device during an apply.
        if (shouldRefusePendingUploadReplay(settingsApplyInFlight(), prefs.display.layoutModePendingUpload)) {
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("KIDTABLET",
                "LAYOUT_PENDING_UPLOAD_REFUSED: cloud apply tried setLayoutMode('$mode') while a local " +
                    "layout choice ('${prefs.display.layoutMode}') is not yet uploaded — refused, local choice wins")
            return
        }
        prefs.display.layoutMode = mode
        // Row 182 — both modes this method accepts are DASHBOARD modes (kiosk is rejected
        // above), so the device has just stopped displaying Home Assistant. Nothing used to
        // say so, and showsDashboard kept answering false with the dashboard on screen.
        prefs.account.clearHaOnlyDisplay("setLayoutMode('$mode') from JS")
        // …and the other term. The comment above says "the device has just stopped displaying
        // Home Assistant", which is equally true of forceKioskMode — but only haOnlyDisplay
        // was cleared here, so a device that reached a dashboard this way kept answering
        // showsDashboard=false. The native Settings twin of this path
        // (SettingsCallbackWiring) already cleared both; this one did not.
        if (prefs.account.clearForcedKiosk("setLayoutMode('$mode') from JS")) {
            // D-017: a cloud apply of a stale layoutMode lands here too, and can evict a device
            // from kiosk the user just chose. Loud so a proof run (or a report) can tell.
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("KIOSK",
                "KIOSK_CLEARED_BY_JS_LAYOUT: setLayoutMode('$mode') took this device out of kiosk")
        }
        // ACTION_LAYOUT_MODE_CHANGED is what the layout-service listens
        // for to swap the canvas in place — same broadcast the schema
        // UI fires.
        context.sendBroadcast(
            android.content.Intent("com.dashieapp.Dashie.ACTION_LAYOUT_MODE_CHANGED").apply {
                setPackage(context.packageName)
            }
        )
    }

    /**
     * Wipe the deleted account's Kotlin state after the JS delete-account flow has confirmed the
     * server-side delete.
     *
     * Thread SO (2026-09-17): the same declared sweep as sign-out and revocation
     * (halite/preferences/scope/SignOutScopeManifest.kt). It REPLACES a ~110-key keep-list
     * (`clearMainPrefsKeepingHa`) that had drifted from any ruling — it kept `layout_mode` and
     * `dashboard_zoom` but WIPED the kiosk lock (`kiosk_locked`, `lock_pin`), so deleting an account
     * unlocked a locked kiosk, along with start-on-boot and every Performance key. Behaviour change on
     * this path, named on purpose: account delete now clears exactly what John ruled belongs to the
     * account and keeps the panel and the house (HA, MQTT, cameras, the kiosk lock, the 1.0 voice licence
     * binding, onboarding flags).
     *
     * Cookies stay conditional on HA: an HA kiosk keeps its HA iframe session across the delete.
     */
    fun clearAccountDataLocal() {
        Log.i(TAG, "🗑️ clearAccountDataLocal() from JS — sweeping the deleted account's Kotlin state")
        try {
            val mainPrefs = context.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)
            val haConfigured = mainPrefs.getBoolean("setup_complete", false) &&
                (mainPrefs.getString("ha_url", "") ?: "").isNotEmpty()

            com.dashieapp.Dashie.halite.preferences.scope.SignOutSweeper.sweep(context, "account_deleted")
            // The deleted account's kid-tablet bit + kid role are in memory, not prefs, so the sweep
            // cannot reach them (the 2026-10-06 stuck-kid-sidebar defect, on this path too).
            resetKidState()

            if (!haConfigured) {
                try {
                    android.webkit.CookieManager.getInstance().removeAllCookies(null)
                    android.webkit.CookieManager.getInstance().flush()
                } catch (e: Exception) {
                    Log.w(TAG, "🗑️ Could not clear WebView cookies: ${e.message}")
                }
            }
            Log.i(TAG, "🗑️ ✅ Kotlin account state swept (haConfigured=$haConfigured)")
        } catch (e: Exception) {
            Log.e(TAG, "🗑️ ❌ clearAccountDataLocal failed: ${e.message}", e)
        }
    }

    // ============================================
    // Account-delete progress + result dialogs (native)
    // ============================================
    // Why native: web modals (DashieModal) render in the WebView DOM,
    // which on Android sits BELOW the native Control Center overlay
    // (added directly to WindowManager). Users running delete from the
    // CC's Account row couldn't see the progress spinner or error toast
    // until they dismissed CC. AlertDialogs share window-level z-order
    // with CC and render above it.

    private var accountDeleteProgressDialog: AlertDialog? = null

    /**
     * Show a non-cancellable "Deleting account…" progress dialog.
     * Caller must invoke dismissAccountDeleteProgress() OR
     * showAccountDeleteResult() to clear it.
     */
    fun showAccountDeleteProgress() {
        val activity = context as? Activity ?: run {
            Log.w(TAG, "🗑️ showAccountDeleteProgress: no activity context, skipping")
            return
        }
        activity.runOnUiThread {
            try {
                accountDeleteProgressDialog?.dismiss()
                val view = activity.layoutInflater.inflate(R.layout.dialog_account_delete_progress, null)
                val dialog = AlertDialog.Builder(activity)
                    .setView(view)
                    .setCancelable(false)
                    .create()
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
                accountDeleteProgressDialog = dialog
                dialog.show()
                Log.i(TAG, "🗑️ Account delete progress shown")
            } catch (e: Exception) {
                Log.e(TAG, "🗑️ ❌ showAccountDeleteProgress failed: ${e.message}", e)
            }
        }
    }

    fun dismissAccountDeleteProgress() {
        val activity = context as? Activity ?: return
        activity.runOnUiThread {
            try {
                accountDeleteProgressDialog?.dismiss()
                accountDeleteProgressDialog = null
            } catch (e: Exception) {
                Log.w(TAG, "🗑️ dismissAccountDeleteProgress threw: ${e.message}")
            }
        }
    }

    /**
     * Show the result dialog after account-delete completes. Must dismiss
     * the progress dialog first so it doesn't visually layer behind. On
     * success, `onAccountDeleted()` should be called separately by JS to
     * trigger the broadcast → MainActivity reload chain.
     */
    fun showAccountDeleteResult(success: Boolean, message: String) {
        val activity = context as? Activity ?: run {
            Log.w(TAG, "🗑️ showAccountDeleteResult: no activity context")
            return
        }
        activity.runOnUiThread {
            try {
                accountDeleteProgressDialog?.dismiss()
                accountDeleteProgressDialog = null
                val title = if (success) "Account Deleted" else "Couldn't delete account"
                AlertDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message.ifBlank {
                        if (success) "Your account has been deleted."
                        else "Something went wrong. Please try again or contact support."
                    })
                    .setPositiveButton(if (success) "OK" else "Close") { d, _ -> d.dismiss() }
                    .setCancelable(true)
                    .show()
                Log.i(TAG, "🗑️ Account delete result shown (success=$success)")
            } catch (e: Exception) {
                Log.e(TAG, "🗑️ ❌ showAccountDeleteResult failed: ${e.message}", e)
            }
        }
    }

    /**
     * Called from JS once handleDeleteAccount has finished its server-side
     * delete + clearAccountDataLocal step. Fires a broadcast so MainActivity
     * can dismiss native overlays / sidebar, show a Kotlin AlertDialog
     * confirmation, and reload to the kiosk shell. JS doesn't show its own
     * success modal or reload in this path — Kotlin owns both.
     */
    fun onAccountDeleted() {
        Log.i(TAG, "🗑️ onAccountDeleted() from JS — broadcasting completion")
        context.sendBroadcast(
            android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_ACCOUNT_DELETED_COMPLETE").apply {
                setPackage(context.packageName)
            }
        )
    }

    fun onDashieSignIn(mode: String = "") {
        Log.i(TAG, "🔐 Dashie sign in from webapp settings (mode=$mode)")
        // The kiosk-overlay onboarding calls this with mode="signin" or
        // "create" when the user takes the non-HA Dashie account path
        // (either no HA was detected on the network, or they explicitly
        // chose "Use Dashie without HA" / "Sign up for Dashie"). Flip
        // home_assistant.enabled to false on this device — the user can
        // re-enable HA later via the Advanced page or by tapping Connect
        // to Home Assistant. The legacy parameterless signIn() (from
        // Settings → Sign In to Dashie) is an existing-user flow and
        // shouldn't change haEnabled.
        if (mode.isNotEmpty()) {
            com.dashieapp.Dashie.halite.HalitePreferences(context).connection.haEnabled = false
            Log.i(TAG, "🏠 home_assistant.enabled flipped false (non-HA sign-in path)")
        }
        context.sendBroadcast(
            android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_SIGN_IN").apply {
                setPackage(context.packageName)
                if (mode.isNotEmpty()) putExtra("mode", mode)
            }
        )
    }

    fun onDashieSignOut() {
        Log.i(TAG, "🔐 Dashie sign out from webapp")
        // Send broadcast to trigger full sign-out flow (clears account, switches viewport, reloads)
        context.sendBroadcast(
            android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_SIGN_OUT").apply {
                setPackage(context.packageName)
            }
        )
    }

    fun isDashieAccountLinked(): Boolean {
        return halitePrefs()?.account?.isLinked ?: false
    }

    fun getDashieAccountEmail(): String {
        return halitePrefs()?.account?.email ?: ""
    }

    // ============================================
    // Diagnostic: Kotlin-side view of device settings
    //
    // Returns a JSON blob in the shape of user_devices.settings.{category}.{key}
    // so the JS settings-snapshot tool can diff it against localStorage /
    // settingsStore / Supabase. Only includes fields for which Kotlin has a
    // SharedPrefs mirror — unknown/non-tracked keys are omitted entirely so
    // the snapshot treats them as "not tracked by Kotlin" rather than as a
    // disagreement.
    // ============================================

    /**
     * Called from JS when a settings dump is ready. evaluateJavascript
     * cannot await a Promise, so the ACTION_DUMP_SETTINGS broadcast kicks
     * off window.dumpSettings() and lets the Promise resolve back here
     * for logging.
     */
    fun onSettingsDump(json: String) {
        Log.i("DashieSettingsDump", "=== SETTINGS DUMP ===")
        json.chunked(3500).forEachIndexed { idx, chunk ->
            Log.i("DashieSettingsDump", "[$idx] $chunk")
        }
        Log.i("DashieSettingsDump", "=== END SETTINGS DUMP ===")
    }

    fun getAllDeviceSettings(): String {
        val prefs = halitePrefs() ?: return "{}"
        val themePrefs = context.getSharedPreferences("dashie_theme_prefs", Context.MODE_PRIVATE)
        val calendarPrefs = context.getSharedPreferences("dashie_calendar_prefs", Context.MODE_PRIVATE)
        val darkMode = com.dashieapp.Dashie.devicecontrols.DarkModeManager.getStoredPreference(context)
        val voicePrefs = com.dashieapp.Dashie.halite.preferences.VoicePreferences(context)
        val aiPrefs = com.dashieapp.Dashie.halite.preferences.AiPreferences(context)
        val locationsPrefs = com.dashieapp.Dashie.halite.preferences.LocationsPreferences(context)

        val display = org.json.JSONObject().apply {
            if (darkMode != null) put("darkMode", darkMode)
            put("themeFamily", themePrefs.getString("theme_family", "default") ?: "default")
            put("animationsEnabled", themePrefs.getBoolean("animations_enabled", false))
            put("animationLevel", themePrefs.getString("animation_level", "high") ?: "high")
            put("weatherOverlayEnabled", prefs.screensaver.weatherOverlayEnabled)
            put("weatherEntityId", prefs.screensaver.weatherEntityId)
            // Full-coverage extension (Phase 3 check G): every Kotlin-mirrored
            // manifest key must appear here so the reboot canary / household-sim
            // can diff the Kotlin layer without reading pref files directly.
            put("widgetFontSize", prefs.display.widgetFontSize)
            put("displaySize", prefs.display.displaySize)
            put("weatherCardStyle", prefs.display.weatherCardStyle)
            // Header text (John, 2026-10-01). 🔴 REQUIRED, not optional: check G3 of
            // lint:settings fails the APK build if a SETTINGS_KEY_MAP key has no put() here,
            // because without it the settings dump and the reboot canary cannot SEE the Kotlin
            // layer for this key — the value could diverge from the cloud and no instrument
            // would show it. This is the FOURTH place a synced setting touches; SETTINGS.md's
            // "3 places" does not count it, and the gate is what caught the omission.
            put("headerTextMode", prefs.display.headerTextMode)
            put("headerTextCustom", prefs.display.headerTextCustom)
            put("dashboardZoom", prefs.display.dashboardZoom)
            put("widgetZoom", prefs.display.widgetZoom)
            put("sidebarIconSize", prefs.display.sidebarIconSize)
            put("layoutMode", prefs.display.layoutMode)
            put("orientationLock", prefs.display.orientationLock)
            put("dashboardLocked", prefs.lock.dashboardLocked)
            // Kid tablet lock (B2). kidLockDays only when stored (absent = every day, and a null here would be
            // read back up as a value); kidUnlockedUntil null = none ("Lock again now").
            put("kidLockMode", prefs.kidLock.mode)
            put("kidLockAt", prefs.kidLock.lockAt)
            put("kidUnlockAt", prefs.kidLock.unlockAt)
            prefs.kidLock.days?.let { put("kidLockDays", org.json.JSONArray(it)) }
            put("kidLockTakeBack", prefs.kidLock.takeBack)
            put("kidUnlockedUntil", prefs.kidLock.unlockedUntil.ifEmpty { null } ?: org.json.JSONObject.NULL)
            // Light/Dark Mode (A, 11-18): the synced schedule (DarkModeSchedulePreferences), for the dump / reboot canary.
            com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences(context).let { ds ->
                put("darkScheduleEnabled", ds.enabled)
                put("darkScheduleDarkAt", ds.darkAt)
                put("darkScheduleLightAt", ds.lightAt)
            }
            put("autoBrightnessEnabled", prefs.display.autoBrightnessEnabled)
            // same derivation as JsBridgeSleepDelegate.getScreenOffBehavior
            put("screenOffBehavior", if (prefs.sleep.hardwareScreenOff) "power_off" else "black_overlay")
            put("motionWakeMode", prefs.screensaver.motionWakeMode)
        }

        val screensaver = org.json.JSONObject().apply {
            put("timeout", prefs.screensaver.screensaverTimeout)
            put("mode", prefs.screensaver.screensaverMode)
            put("showClock", prefs.screensaver.showClock)
            put("showDate", prefs.screensaver.showDate)
            put("dimBrightness", prefs.screensaver.dimBrightness)
        }

        val photos = org.json.JSONObject().apply {
            put("sourceType", prefs.screensaver.photoSourceType)
            put("haMediaFolder", prefs.screensaver.haMediaFolder)
            put("unsplashQuery", prefs.screensaver.unsplashQuery)
            put("slideshowInterval", prefs.screensaver.slideshowInterval)
            put("slideshowTransition", prefs.screensaver.slideshowTransition)
            put("slideshowShuffle", prefs.screensaver.slideshowShuffle)
            put("photoFit", prefs.screensaver.photoFit)
            put("showMetadata", prefs.screensaver.showMetadata)
            put("unsplashArtistHyperlinks", prefs.screensaver.unsplashArtistHyperlinks)
        }

        val sleep = org.json.JSONObject().apply {
            put("enabled", prefs.sleep.sleepEnabled)
            put("sleepTime", prefs.sleep.sleepTime)
            put("wakeTime", prefs.sleep.wakeTime)
            put("sleepMethod", prefs.sleep.sleepMethod)
            put("resleepTimeout", prefs.sleep.resleepTimeout)
            put("inactivityTimeout", prefs.sleep.inactivityTimeout)
            put("motionWakeForSleep", prefs.sleep.motionWakeForSleep)
            put("sleepShowClock", prefs.sleep.sleepShowClock)
            put("reduceBrightnessOnSleep", prefs.sleep.reduceBrightnessOnSleep)
        }

        val aiVoice = org.json.JSONObject().apply {
            put("personalityId", aiPrefs.personalityId)
            put("voiceKey", voicePrefs.voiceKey)
            put("voiceId", voicePrefs.voiceId)
        }

        val voice = org.json.JSONObject().apply {
            put("enabled", voicePrefs.voiceEnabled)
            put("controlMethod", voicePrefs.voiceControlMethod)
            put("customizePipeline", voicePrefs.customizePipeline)
            put("sttProvider", voicePrefs.sttProvider)
            put("ttsProvider", voicePrefs.ttsProvider)
            put("responseHandling", voicePrefs.responseHandling)
            put("displayFormat", voicePrefs.displayFormat)
            put("confirmationToneType", voicePrefs.confirmationToneType)
            put("confirmationToneVolume", voicePrefs.confirmationToneVolume.toDouble())
            // D-274 wake beep. The settings dump is the FOURTH place a synced key has to
            // appear — CLAUDE.md's "3 places" rule does not name it, and checkSettingsWiring
            // [G3] is what caught the omission: without this put() the reboot canary cannot
            // see the Kotlin side of the key and a drift would read as "no mirror exists".
            put("wakeBeepEnabled", voicePrefs.wakeBeepEnabled)
            // "Simple Cloud" (John 11-16). Its own prefs class (SimpleCloudPreferences), same file.
            put("simpleCloud", com.dashieapp.Dashie.halite.preferences.SimpleCloudPreferences(context).enabled)
            // CONTRACTS #148. Its own prefs class, not voicePrefs — see VoiceProfilePreferences
            // on why (VoicePreferences.kt sits exactly on its size budget).
            put("profileId", com.dashieapp.Dashie.halite.preferences.VoiceProfilePreferences(context).profileId)
        }

        val calendar = org.json.JSONObject().apply {
            put("enabled", calendarPrefs.getBoolean("calendar_enabled", true))
            // Coerce to Int — matches what getCalendarSettings() emits after the
            // scrollTime type-drift fix (previously Supabase landed "6" string).
            put("scrollTime", (calendarPrefs.getString("scroll_time", "8") ?: "8").toIntOrNull() ?: 8)
            put("startWeekOn", abbrevWeekStart(calendarPrefs.getString("start_week_on", "sunday")))
            // Vertical density preset (per-device): 'auto' or a number-of-hours
            // string. Emit in the dump so the drift canary sees the Kotlin layer.
            put("hoursToShow", calendarPrefs.getString("hours_to_show", hoursToShowDefault()) ?: hoursToShowDefault())
            // NEEDS-DEVICE-VERIFICATION (calendar.writeAccess native UI, 2026-07-15) — built while owner away from devices
            // Emit account-level writeAccess in the settings dump so the drift
            // canary can see the Kotlin layer (mirrors startWeekOn above).
            put("writeAccess", calendarPrefs.getString("write_access", "touch"))
        }

        // Locations SharedPrefs are currently dead writes from the Kotlin runtime
        // (Kotlin settings UI writes + reads them, but no Kotlin runtime consumer
        // acts on the values — see LocationsPreferences.kt). Still emit them so
        // the dump can detect drift against Supabase/localStorage.
        val locations = org.json.JSONObject().apply {
            put("trackingEnabled", locationsPrefs.trackingEnabled)
            put("showRadiusCircles", locationsPrefs.showRadiusCircles)
            put("travelTimeEnabled", locationsPrefs.travelTimeEnabled)
            put("earlyArrivalGames", locationsPrefs.earlyArrivalGames)
            put("earlyArrivalPractices", locationsPrefs.earlyArrivalPractices)
            put("earlyArrivalOther", locationsPrefs.earlyArrivalOther)
            put("trafficModel", locationsPrefs.trafficModel)
            put("notificationSounds", locationsPrefs.notificationSounds)
        }

        val developer = org.json.JSONObject().apply {
            put("liveSampleCollection", voicePrefs.sampleCollectionEnabled)
        }

        val choresRewards = org.json.JSONObject().apply {
            val cr = prefs.choresRewards
            put("choresEnabled", cr.choresEnabled)
            put("anyoneEnabled", cr.anyoneEnabled)
            val participants = cr.getParticipants()
            put("participants", if (participants != null) org.json.JSONArray(participants) else org.json.JSONObject.NULL)
            put("upcomingDays", cr.upcomingDays)
            put("rewardsEnabled", cr.rewardsEnabled)
        }

        val root = org.json.JSONObject().apply {
            put("display", display)
            put("screensaver", screensaver)
            put("photos", photos)
            put("sleep", sleep)
            put("aiVoice", aiVoice)
            put("voice", voice)
            put("developer", developer)
            put("calendar", calendar)
            put("locations", locations)
            put("choresRewards", choresRewards)
        }

        return root.toString()
    }
}
