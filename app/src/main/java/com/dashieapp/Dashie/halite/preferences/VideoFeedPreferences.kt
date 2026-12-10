package com.dashieapp.Dashie.halite.preferences

import com.dashieapp.Dashie.halite.audio.AlertLevel
import com.dashieapp.Dashie.halite.videofeed.DirectFeed
import com.dashieapp.Dashie.halite.videofeed.FeedStore
import com.dashieapp.Dashie.halite.videofeed.HaFeedStore
import com.dashieapp.Dashie.halite.smarthome.household.HomeFeedStore

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Video Feed PiP overlay preferences.
 *
 * Manages:
 * - Feature enabled state
 * - Rules JSON (array of trigger → camera mappings with display settings)
 * - Saved PiP positions per rule (for drag-to-reposition persistence)
 *
 * Uses the same SharedPreferences file as other Dashie preferences.
 */
class VideoFeedPreferences(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"

        private const val KEY_ENABLED = "video_feed_enabled"
        private const val KEY_CONFIG_JSON = "video_feed_config_json"
        private const val KEY_POSITION_PREFIX = "video_feed_pos_"

        // Display settings stored as top-level prefs (not in JSON blob)
        private const val KEY_FEED_SIZE = "video_feed_size"
        private const val KEY_FEED_LOCATION = "video_feed_location"
        private const val KEY_FEED_LAYOUT = "video_feed_layout"
        // Persistent pause flag — when true, new trigger-based pop-ups are
        // suppressed. Survives app restart (was previously in-memory only
        // on VideoFeedOverlayManager.isPaused and reset to false each launch).
        private const val KEY_POPUPS_PAUSED = "video_feed_popups_paused"
        // Persistent alerts-mute flag — when true, the chime that plays on
        // a trigger-based video feed alert is suppressed. Backs the bell
        // toggle in the sidebar volume popout. Survives app restart.
        // Retained ONLY so an existing install's muted state migrates; nothing writes it now.
        private const val KEY_ALERTS_MUTED = "video_feed_alerts_muted"
        private const val KEY_ALERT_LEVEL = "video_feed_alert_level"
        private const val KEY_ALERT_LEVEL_LAST_ON = "video_feed_alert_level_last_on"
        // Open a focal camera with its audio playing instead of silent (HA user
        // request, 2026-09-20). Default false = the long-standing silent behavior.
        // Governs LIVE only; see LiveAudioPolicy.
        private const val KEY_AUDIO_ON_OPEN = "video_feed_audio_on_open"
        private const val KEY_STREAM_TRANSPORT = "video_feed_stream_transport"
        // Cached availability from the most recent strip scan — ruleId → true
        // (online) / false (offline). Used at strip-open time so cards that
        // were offline on the last scan start hidden instead of flashing the
        // loading state before the background scan catches up. Stored as a
        // JSON object.
        private const val KEY_LAST_AVAILABILITY = "video_feed_last_availability"

        // Rules saved locally within this window are not overwritten by HA pulls
        private const val LOCAL_SAVE_PROTECT_MS = 30_000L
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Guards all read-modify-write operations on configJson */
    private val configLock = Any()

    /** Tracks the last time each rule was saved locally (by rule ID) */
    private val localSaveTimes = mutableMapOf<String, Long>()

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).commit() }

    /**
     * Full config JSON (mirrored from JS localStorage via bridge).
     * Format: { "enabled": true, "rules": [...] }
     */
    var configJson: String
        get() = prefs.getString(KEY_CONFIG_JSON, """{"enabled":false,"rules":[]}""") ?: """{"enabled":false,"rules":[]}"""
        set(value) {
            prefs.edit().putString(KEY_CONFIG_JSON, value).commit()
            // Sync enabled flag from config
            try {
                val json = JSONObject(value)
                val enabledFromJson = json.optBoolean("enabled", false)
                val enabledBefore = prefs.getBoolean(KEY_ENABLED, false)
                prefs.edit().putBoolean(KEY_ENABLED, enabledFromJson).commit()
                if (enabledBefore != enabledFromJson) {
                    android.util.Log.w("VF_DEBUG", "configJson setter CHANGED enabled: $enabledBefore → $enabledFromJson")
                    // D-475: counts only. configJson keeps camera logins locally (HomeFeedStore keepLocalSecrets), and a bare
                    // Log bypasses PersistentLog's redaction entirely; a take(300) could also cut a login mid-way.
                    android.util.Log.w("VF_DEBUG", "  rules=${json.optJSONArray("rules")?.length() ?: 0}")
                }
            } catch (_: Exception) {}
            // Every rule change re-seeds the camera logins P3 shares (FeedCredentialSeeder; off-thread, a no-op with
            // Smart Home off) and re-decides whether this tablet is a holder.
            com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.syncAsync(context, "rule_write")
        }

    /**
     * Get all configured rules from the stored config.
     */
    fun getRules(): List<JSONObject> {
        return try {
            val config = JSONObject(configJson)
            val rulesArray = config.optJSONArray("rules") ?: JSONArray()
            (0 until rulesArray.length()).map { rulesArray.getJSONObject(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * The rules this tablet shows: Smart Home feeds with no HA, HA feeds with HA ([FeedStore.visible]; the other
     * side's are hidden, not deleted). Every display surface reads this, through [getEnabledRules].
     */
    fun getVisibleRules(): List<JSONObject> {
        val noHa = DirectFeed.noHa(context)
        return getRules().filter { FeedStore.visible(it, noHa) }
    }

    /**
     * Get enabled rules only.
     */
    /**
     * Cameras are on AND this tablet has at least one enabled feed it can show ([getEnabledRules] = visible + enabled:
     * HA feeds with HA, Smart Home feeds with none). The ONE definition of "the camera button has something to open",
     * shared by the sidebar button (A2, HC 10-18) and the bridge's hasEnabledVideoFeeds.
     */
    fun hasShowableFeeds(): Boolean = enabled && getEnabledRules().isNotEmpty()

    fun getEnabledRules(): List<JSONObject> {
        return getVisibleRules().filter { it.optBoolean("enabled", true) }
    }

    /**
     * Find a rule by its trigger entity ID.
     */
    fun findRuleByTrigger(triggerEntityId: String, triggerState: String): JSONObject? {
        return getEnabledRules().find {
            val mode = it.optString("subscriptionMode", "trigger")
            val isTriggerMode = mode == "trigger" || mode == "trigger_alert"
            isTriggerMode &&
                it.optString("triggerEntityId") == triggerEntityId &&
                it.optString("triggerState", "on") == triggerState
        }
    }

    /**
     * Get global cooldown seconds from the config JSON.
     * Returns 0 (no cooldown) if not set.
     */
    fun getCooldownSeconds(): Int {
        return try {
            JSONObject(configJson).optInt("cooldownSeconds", 0)
        } catch (_: Exception) {
            0
        }
    }

    fun getStreamResolution(): Int {
        return try {
            JSONObject(configJson).optInt("streamResolution", 640)
        } catch (_: Exception) {
            640
        }
    }

    fun getStreamFps(): Int {
        return try {
            JSONObject(configJson).optInt("streamFps", 15)
        } catch (_: Exception) {
            15
        }
    }

    fun getFeedLocation(): String =
        prefs.getString(KEY_FEED_LOCATION, "sidebar") ?: "sidebar"

    fun getFeedLayout(): String =
        prefs.getString(KEY_FEED_LAYOUT, "grid") ?: "grid"

    fun getFeedSize(): String =
        prefs.getString(KEY_FEED_SIZE, "medium") ?: "medium"

    // ── Individual Config Field Setters ──────────────────────────────
    // Update a single field in the config JSON without replacing the whole blob.

    /**
     * Write [config] from one of this class's own rule/field writers, carrying the CURRENT "cameras on" pref into it.
     * A3 (HC 10-18): the [configJson] setter copies the JSON's `enabled` over the pref on every write (that is how the
     * web Settings page's saveVideoFeedConfig turns cameras on/off), but [VideoFeedSwitch] and the settings toggle
     * write the pref ALONE, so a later rule save copied a stale `false` back and hid the camera button.
     */
    private fun writeOwn(config: JSONObject) { configJson = config.put("enabled", enabled).toString() }

    private fun updateConfigField(key: String, value: Any?) {
        synchronized(configLock) {
            try {
                val config = JSONObject(configJson)
                when (value) {
                    null -> config.remove(key)
                    is Boolean -> config.put(key, value)
                    is Int -> config.put(key, value)
                    is String -> config.put(key, value)
                    else -> config.put(key, value.toString())
                }
                writeOwn(config)
            } catch (_: Exception) {}
        }
    }

    fun setFeedLocation(value: String) { prefs.edit().putString(KEY_FEED_LOCATION, value).commit() }
    fun setFeedSize(value: String) { prefs.edit().putString(KEY_FEED_SIZE, value).commit() }
    fun setFeedLayout(value: String) { prefs.edit().putString(KEY_FEED_LAYOUT, value).commit() }

    fun getPopupsPaused(): Boolean = prefs.getBoolean(KEY_POPUPS_PAUSED, false)
    fun setPopupsPaused(value: Boolean) {
        prefs.edit().putBoolean(KEY_POPUPS_PAUSED, value).commit()
    }

    /** Whether a focal camera opens with audio. See [com.dashieapp.Dashie.halite.videofeed.LiveAudioPolicy]. */
    fun getAudioOnOpen(): Boolean = prefs.getBoolean(KEY_AUDIO_ON_OPEN, false)
    fun setAudioOnOpen(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUDIO_ON_OPEN, value).commit()
    }

    // ── Video format (transport) ── BUGS D-195 ────────────────────────────────────────
    // Transport used to be decided by [getAudioOnOpen], so wanting quiet silently meant 480p MJPEG.
    // "auto" prefers RTSP and falls back to MJPEG; "rtsp" behaves the same today because the card
    // always falls back after MAX_RTSP_RECONNECTS — making it strict is a follow-up, not an oversight.
    fun getStreamTransport(): String = prefs.getString(KEY_STREAM_TRANSPORT, "auto") ?: "auto"
    fun setStreamTransport(value: String) {
        prefs.edit().putString(KEY_STREAM_TRANSPORT, value).commit()
    }

    /** The one predicate the pop-up path asks. MJPEG wins over a stale audio toggle (John, 09-29). */
    fun wantsRtspForPopups(): Boolean = getStreamTransport() != "mjpeg"

    /** Prefer this to [getAudioOnOpen]: MJPEG carries no audio, and the UI only disables the toggle. */
    fun effectiveAudioOnOpen(): Boolean = getAudioOnOpen() && wantsRtspForPopups()

    // ── Alert level ───────────────────────────────────────────────────────────────────────────
    //
    // 🔴 [AlertLevel] IS THE STORED TRUTH; the muted BOOLEAN below is derived from it
    // (John, 2026-09-23). There used to be two pieces of state for one idea - this boolean, and a
    // separate `alert_volume` float with no control pointing at it. The sidebar bell now cycles a
    // single four-way level instead.
    //
    // ⚠️ THE BOOLEAN CANNOT SIMPLY GO. `isAlertsMuted` is an @JavascriptInterface contract
    // (JsBridgeVideoFeedCallbacks get/set) and the webapp/native compat rules forbid changing the
    // accepted values of an existing bridge method - old JS will keep sending true/false forever.
    // So it stays, as a VIEW of the level rather than a second writer. One stored value, two
    // readers; see .reference/JS_KOTLIN_CONTRACTS.md.

    fun getAlertLevel(): AlertLevel {
        prefs.getString(KEY_ALERT_LEVEL, null)?.let { return AlertLevel.fromStorage(it) }
        // MIGRATION, and it is not optional: an install that had alerts muted under the old
        // boolean must not come back from an upgrade with them audible. No level stored yet means
        // this device predates the control, so the boolean is the only statement of intent there
        // is. Written once on the next set; until then this read keeps honoring it.
        return if (prefs.getBoolean(KEY_ALERTS_MUTED, false)) AlertLevel.OFF else AlertLevel.DEFAULT
    }

    fun setAlertLevel(value: AlertLevel) {
        prefs.edit().apply {
            putString(KEY_ALERT_LEVEL, value.name)
            // Remember the last AUDIBLE level so an unmute can return to it (see setAlertsMuted).
            if (value != AlertLevel.OFF) putString(KEY_ALERT_LEVEL_LAST_ON, value.name)
        }.commit()
    }

    /** Derived: muted means the level is OFF. */
    fun getAlertsMuted(): Boolean = getAlertLevel() == AlertLevel.OFF

    /**
     * Derived setter, for the JS bridge and anything else still speaking booleans.
     *
     * ⚠️ Unmuting restores the LAST AUDIBLE LEVEL, not NORMAL. John's call: a JS unmute
     * should not quietly discard a user's Loud. Falls back to the default when nothing is
     * remembered, which is the case on a device that has never moved the control.
     */
    fun setAlertsMuted(value: Boolean) {
        if (value) {
            setAlertLevel(AlertLevel.OFF)
        } else {
            setAlertLevel(AlertLevel.fromStorage(prefs.getString(KEY_ALERT_LEVEL_LAST_ON, null)))
        }
    }

    /**
     * Last-known availability of each feed ruleId. Written after every scan,
     * read at strip-open time so cards offline in the last session are
     * hidden immediately rather than shown "loading" until the scan resolves.
     */
    fun getLastAvailability(): Map<String, Boolean> {
        val raw = prefs.getString(KEY_LAST_AVAILABILITY, null) ?: return emptyMap()
        return try {
            val json = JSONObject(raw)
            val result = mutableMapOf<String, Boolean>()
            json.keys().forEach { key -> result[key] = json.optBoolean(key, true) }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun setLastAvailability(map: Map<String, Boolean>) {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        prefs.edit().putString(KEY_LAST_AVAILABILITY, json.toString()).commit()
    }
    fun setCooldownSeconds(value: Int) = updateConfigField("cooldownSeconds", value)
    fun setStreamResolution(value: Int) = updateConfigField("streamResolution", value)
    fun setStreamFps(value: Int) = updateConfigField("streamFps", value)
    fun setAutoDismissSeconds(value: Int) = updateConfigField("autoDismissSeconds", value)
    fun setContinueWhileActive(value: Boolean) = updateConfigField("continueWhileActive", value)
    /** D-240: hold the screensaver off (and wake a dimmed screen) while any feed is on screen. */
    fun setKeepScreenOn(value: Boolean) = updateConfigField("keepScreenOn", value)
    fun setAlertsEnabled(value: Boolean) = updateConfigField("alertsEnabled", value)

    fun getContinueWhileActive(): Boolean {
        return try {
            JSONObject(configJson).optBoolean("continueWhileActive", true)
        } catch (_: Exception) { true }
    }

    /**
     * D-240 (GitHub #17, `rikman122`). Defaults TRUE: the request is that a feed you are looking
     * at — above all one a trigger just put on screen — does not get dimmed out from under you.
     *
     * ⚠️ This governs ANY feed on screen, not just a triggered pop-up (John, 2026-10-07:
     * *"i think it needs to be any feed. Especially a pop-up that shows on a trigger"*). So a
     * dashboard holding a PERSISTENT feed card never reaches the screensaver while that card is
     * up — which is the setting doing exactly what it says, and the reason it is a setting rather
     * than unconditional behavior.
     */
    fun getKeepScreenOn(): Boolean {
        return try {
            JSONObject(configJson).optBoolean("keepScreenOn", true)
        } catch (_: Exception) { true }
    }

    fun getAlertsEnabled(): Boolean {
        return try {
            JSONObject(configJson).optBoolean("alertsEnabled", true)
        } catch (_: Exception) { true }
    }

    fun getAutoDismissSeconds(): Int {
        return try {
            JSONObject(configJson).optInt("autoDismissSeconds", 30)
        } catch (_: Exception) { 30 }
    }

    /**
     * Get the subscription mode for a specific feed, read directly from the rule.
     */
    fun getFeedMode(feedId: String): String {
        return getRules().find {
            it.optString("id", it.optString("ruleId", "")) == feedId
        }?.optString("subscriptionMode", "subscribed") ?: "subscribed"
    }

    fun setFeedMode(feedId: String, mode: String) {
        synchronized(configLock) {
            try {
                val config = JSONObject(configJson)
                val rules = config.optJSONArray("rules") ?: JSONArray()
                for (i in 0 until rules.length()) {
                    val rule = rules.getJSONObject(i)
                    if (rule.optString("id", rule.optString("ruleId", "")) == feedId) {
                        rule.put("subscriptionMode", mode)
                        rule.put("enabled", mode != "ignored")
                        rules.put(i, rule)
                        break
                    }
                }
                config.put("rules", rules)
                writeOwn(config)
                localSaveTimes[feedId] = System.currentTimeMillis()
            } catch (_: Exception) {}
        }
        // Push the new mode to the feed's store (HA's feed_modes, or the server's device_modes) — otherwise the
        // HA coordinator keeps the previous mode and never pushes triggers back to this tablet.
        getRules().find { it.optString("id", it.optString("ruleId", "")) == feedId }?.let { FeedStore.setMode(context, it, mode) }
    }

    /**
     * Add or update a rule in the config JSON.
     */
    fun saveRule(rule: JSONObject) {
        FeedStore.tag(context, rule)
        val ruleId = rule.optString("id")
        synchronized(configLock) {
            try {
                val config = JSONObject(configJson)
                val rules = config.optJSONArray("rules") ?: JSONArray()

                // Find existing rule index
                var existingIdx = -1
                for (i in 0 until rules.length()) {
                    if (rules.getJSONObject(i).optString("id") == ruleId) {
                        existingIdx = i
                        break
                    }
                }

                if (existingIdx >= 0) {
                    rules.put(existingIdx, rule)
                } else {
                    rules.put(rule)
                }
                config.put("rules", rules)
                writeOwn(config)
                // Record save time so concurrent HA pulls don't overwrite this rule
                if (ruleId.isNotEmpty()) localSaveTimes[ruleId] = System.currentTimeMillis()
            } catch (_: Exception) {}
        }

        // Save to the feed's store: the server with no HA, HA's feed registry with HA (background thread)
        FeedStore.save(context, rule)
    }

    /**
     * Delete a rule by ID from the config JSON and from the HA feed registry.
     */
    fun deleteRule(ruleId: String) {
        val rule = getRules().find { it.optString("id") == ruleId }
        // Remove from local config
        try {
            val config = JSONObject(configJson)
            val rules = config.optJSONArray("rules") ?: return
            val newRules = JSONArray()
            for (i in 0 until rules.length()) {
                val r = rules.getJSONObject(i)
                if (r.optString("id") != ruleId) newRules.put(r)
            }
            config.put("rules", newRules)
            writeOwn(config)
        } catch (_: Exception) {}

        // Delete from the feed's store (background thread); a rule unknown here is asked of HA, as before
        if (rule != null) FeedStore.delete(context, rule) else HaFeedStore.delete(context, ruleId)
    }

    /**
     * Refresh the local rules from this tablet's feed store ([FeedStore]): with HA, HA's feed registry
     * (GET /api/dashie/feeds, the Kotlin twin of the JS _loadHaFeeds() + _syncHaFeedsToLocal()); with no HA, the
     * account's Smart Home feeds on the server (build plan D6).
     *
     * @param onComplete optional callback (on background thread) after sync finishes
     */
    fun pullFeeds(onComplete: ((success: Boolean) -> Unit)? = null) {
        if (DirectFeed.noHa(context)) { pullHomeFeeds(onComplete); return }
        Thread {
            try {
                val fetched = HaFeedStore.fetch(context)
                if (fetched == null) { onComplete?.invoke(false); return@Thread }
                // HA has 0 feeds — leave local rules untouched. Orphan cleanup in syncHaFeedsToLocal handles the
                // general case when HA has some feeds but not others.
                if (fetched.feeds.length() > 0) {
                    syncHaFeedsToLocal(fetched.feeds, fetched.modes)
                    android.util.Log.i("VideoFeedPreferences", "Pulled ${fetched.feeds.length()} feeds from HA")
                }
                onComplete?.invoke(true)
            } catch (e: Exception) {
                android.util.Log.w("VideoFeedPreferences", "Failed to pull feeds from HA", e)
                onComplete?.invoke(false)
            }
        }.start()
    }

    /** No HA: merge the account's Smart Home feeds from the server ([HomeFeedStore.merge]), then send any unsent. */
    private fun pullHomeFeeds(onComplete: ((success: Boolean) -> Unit)?) {
        Thread {
            try {
                val rows = HomeFeedStore.fetch(context)
                if (rows == null) { onComplete?.invoke(false); return@Thread }
                val deviceId = com.dashieapp.Dashie.util.StableDeviceId.read(context)
                val merged = synchronized(configLock) {
                    val now = System.currentTimeMillis()
                    val m = HomeFeedStore.merge(getRules(), rows, deviceId) { id ->
                        localSaveTimes[id]?.let { now - it < LOCAL_SAVE_PROTECT_MS } == true
                    }
                    val config = JSONObject(configJson).put("enabled", enabled).put("rules", JSONArray(m.rules))
                    if (config.toString() != configJson) configJson = config.toString()
                    m
                }
                merged.unsent.forEach { HomeFeedStore.save(context, it) }
                android.util.Log.i("SmartHomeScan", "SMARTHOME_FEEDS_PULLED n=${rows.length()} unsent=${merged.unsent.size} source=cloud")
                onComplete?.invoke(true)
            } catch (e: Exception) {
                android.util.Log.w("SmartHomeScan", "DROP: Smart Home feed pull failed: ${e.message}")
                onComplete?.invoke(false)
            }
        }.start()
    }

    /**
     * Merge HA feeds into local config rules (upsert by ID, dedup by camera entity).
     * Mirrors the JS _syncHaFeedsToLocal() logic.
     *
     * @param haSubscriptionModes Optional map of feedId → mode from HA's subscription registry.
     *        Used as fallback when no local mode exists (e.g., fresh install).
     */
    private fun syncHaFeedsToLocal(feedsObj: JSONObject, haSubscriptionModes: Map<String, String> = emptyMap()) {
        synchronized(configLock) { try {
            val config = JSONObject(configJson)
            // Preserve the current enabled state (may have been set by the toggle
            // before the JSON blob was updated)
            config.put("enabled", enabled)
            val existingRules = config.optJSONArray("rules") ?: JSONArray()
            val now = System.currentTimeMillis()

            // Collect HA feed IDs and camera entities for dedup
            val haFeedIds = mutableSetOf<String>()
            val haCameraEntities = mutableSetOf<String>()
            val feedKeys = feedsObj.keys()
            while (feedKeys.hasNext()) {
                val feedId = feedKeys.next()
                haFeedIds.add(feedId)
                val feed = feedsObj.optJSONObject(feedId) ?: continue
                val camEntity = feed.optString("camera_entity_id", "")
                if (camEntity.isNotEmpty()) haCameraEntities.add(camEntity)
            }

            // Collect existing subscription modes before removing rules, so we can
            // preserve them when re-adding from HA (the user's per-device choice).
            val existingModes = mutableMapOf<String, String>()
            for (i in 0 until existingRules.length()) {
                val r = existingRules.getJSONObject(i)
                val ruleId = r.optString("id", "")
                val mode = r.optString("subscriptionMode", "")
                if (ruleId.isNotEmpty() && mode.isNotEmpty()) existingModes[ruleId] = mode
            }

            // Remove local rules that duplicate an HA feed (by ID or camera entity),
            // OR that are orphans (no longer in HA = deleted from another device).
            // UNLESS the rule was saved locally within the protection window — in that
            // case keep the local version so a slow HaFeedStore.save() doesn't get clobbered.
            val filteredRules = JSONArray()
            for (i in 0 until existingRules.length()) {
                val r = existingRules.getJSONObject(i)
                // A Smart Home feed is not HA's: hidden while HA is on, never an orphan of HA (build plan D6).
                if (FeedStore.isHome(r)) { filteredRules.put(r); continue }
                val ruleId = r.optString("id", "")
                val camId = r.optString("cameraEntityId", "")
                val savedAt = localSaveTimes[ruleId]
                val recentlySaved = savedAt != null && (now - savedAt) < LOCAL_SAVE_PROTECT_MS
                if (haFeedIds.contains(ruleId)) {
                    if (recentlySaved) {
                        // Keep the locally-saved version; HA data may be stale
                        filteredRules.put(r)
                        android.util.Log.d("VideoFeedPreferences",
                            "Protecting recently-saved rule $ruleId from HA overwrite")
                    }
                    continue
                }
                if (camId.isNotEmpty() && haCameraEntities.contains(camId)) continue
                // Orphan: local rule whose ID doesn't exist in HA (deleted from another device).
                // Remove it unless it was just saved locally (protection window).
                if (ruleId.isNotEmpty() && !recentlySaved) {
                    android.util.Log.i("VideoFeedPreferences",
                        "Removing orphan rule $ruleId (not in HA, not recently saved)")
                    continue
                }
                filteredRules.put(r)
            }

            // Build set of remaining IDs to avoid re-adding
            val remainingIds = mutableSetOf<String>()
            for (i in 0 until filteredRules.length()) {
                remainingIds.add(filteredRules.getJSONObject(i).optString("id", ""))
            }

            // Add all HA feeds as local rules
            var added = 0
            val haKeys = feedsObj.keys()
            while (haKeys.hasNext()) {
                val feedId = haKeys.next()
                if (remainingIds.contains(feedId)) continue
                val feed = feedsObj.optJSONObject(feedId) ?: continue

                val triggers = feed.optJSONArray("triggers")
                val trigger = triggers?.optJSONObject(0)
                val alertSound = feed.optString("alert_sound", "")
                // Prefer the locally stored mode, then HA's subscription mode, then HA's default_mode
                // so the user's per-device subscription choice survives an HA sync.
                val feedMode = existingModes[feedId]
                    ?: haSubscriptionModes[feedId]
                    ?: feed.optString("default_mode", "subscribed")
                val isTriggerMode = feedMode == "trigger" || feedMode == "trigger_alert"

                val localRule = JSONObject().apply {
                    put("id", feedId)
                    put("name", feed.optString("label", feedId))
                    put("cameraEntityId", feed.optString("camera_entity_id", ""))
                    put("cameraName", feed.optString("label", ""))
                    put("triggerEntityId", trigger?.optString("entity_id", "") ?: "")
                    put("triggerState", trigger?.optString("state", "on") ?: "on")
                    put("autoDismissSeconds", feed.optInt("auto_dismiss_seconds", 30))
                    put("continueWhileActive", feed.optBoolean("continue_while_active", true))
                    put("streamSourceType", feed.optString("stream_source_type", "entity"))
                    put("streamSourceUrl", feed.optString("stream_source_url", ""))
                    put("playSoundOnTrigger", feedMode == "trigger_alert" && alertSound.isNotEmpty())
                    put("triggerSound", if (alertSound.isNotEmpty()) alertSound else "extra_wood_knock")
                    put("enabled", feedMode != "ignored")
                    put("subscriptionMode", feedMode)
                    put("available", feed.optBoolean("available", true))
                    put("fps", feed.optInt("fps", 10))
                    put("quality", feed.optInt("quality", 8))
                    put("resolution", feed.optInt("resolution", 480))
                    val isFrigate = feed.optBoolean("is_frigate_camera", false)
                    val frigateName = feed.optString("frigate_camera_name", "")
                    put("isFrigateCamera", isFrigate)
                    put("frigateCameraName", frigateName)
                    put("frigateCameraOverride", feed.optString("frigate_camera_override", ""))
                    if (isFrigate) {
                        android.util.Log.i("VideoFeedPreferences",
                            "Feed $feedId is Frigate camera: $frigateName")
                    }
                }
                // Log the raw HA feed keys for debugging
                android.util.Log.d("VideoFeedPreferences",
                    "HA feed $feedId keys: ${feed.keys().asSequence().toList()}")
                // Also log the fields most likely to be wrong (empty/missing)
                android.util.Log.i("VideoFeedPreferences",
                    "HA feed $feedId: camera_entity_id='${feed.optString("camera_entity_id", "")}' " +
                        "label='${feed.optString("label", "")}' " +
                        "stream_source_type='${feed.optString("stream_source_type", "")}' " +
                        "is_frigate_camera=${feed.optBoolean("is_frigate_camera", false)} " +
                        "available=${feed.optBoolean("available", true)}")
                filteredRules.put(localRule)
                added++
            }

            if (added > 0 || filteredRules.length() != existingRules.length()) {
                config.put("rules", filteredRules)
                val enabledInConfig = config.optBoolean("enabled", false)
                android.util.Log.i("VF_DEBUG", "syncHaFeedsToLocal: writing configJson, enabled=$enabledInConfig, rules=${filteredRules.length()}, existing=${existingRules.length()}, added=$added")
                writeOwn(config)
                android.util.Log.i("VF_DEBUG", "syncHaFeedsToLocal: after write, enabled pref=${enabled}")
                android.util.Log.i("VideoFeedPreferences",
                    "Feed sync: added=$added, total=${filteredRules.length()}")
            }
        } catch (e: Exception) {
            android.util.Log.w("VideoFeedPreferences", "syncHaFeedsToLocal failed", e)
        } }
    }

    /**
     * Save/restore PiP position for a specific rule (for drag persistence).
     * Format: "x,y"
     */
    fun savePosition(ruleId: String, isMinimized: Boolean, x: Int, y: Int) {
        val suffix = if (isMinimized) "_min" else "_normal"
        prefs.edit().putString("${KEY_POSITION_PREFIX}${ruleId}${suffix}", "$x,$y").commit()
    }

    fun loadPosition(ruleId: String, isMinimized: Boolean): Pair<Int, Int>? {
        val suffix = if (isMinimized) "_min" else "_normal"
        val stored = prefs.getString("${KEY_POSITION_PREFIX}${ruleId}${suffix}", null) ?: return null
        return try {
            val parts = stored.split(",")
            Pair(parts[0].toInt(), parts[1].toInt())
        } catch (_: Exception) {
            null
        }
    }
}
