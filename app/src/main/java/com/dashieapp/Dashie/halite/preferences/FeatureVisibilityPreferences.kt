package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Per-user feature visibility preferences.
 *
 * Mirror of the JS featureAccessService.getHiddenFeatures() decision —
 * JS is authoritative, this cache reflects what was synced. Used by the
 * Control Center and Settings to hide alpha-rollout features from default
 * beta users (and any other rollout/access gate JS evaluates).
 *
 * Populated by JsBridgeFeatureVisibilityDelegate when JS calls
 * DashieNative.syncFeatureVisibility(json) on init/refresh.
 *
 * Plan: dashieapp_staging .reference/build-plans/20260508_DASHIE_CLOUD_BETA_READINESS.md §1.6
 */
class FeatureVisibilityPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_feature_visibility_prefs"

        private const val KEY_HIDDEN = "hidden_features"
        private const val KEY_ACCESS_LEVEL = "access_level"
        private const val KEY_TIER = "tier"
        private const val KEY_SYNCED_AT = "synced_at"

        /**
         * Row 180 (JS_KOTLIN_CONTRACTS) — what the household's PLAN blocks, and which features are paid at
         * all, computed by the webapp from the live `feature_access` rows (`js/data/services/feature-plan-gate.js`).
         * The wire names are a contract: gated by `npm run lint:plan-gate-keys`, anchored on the reads below.
         */
        const val JSON_PLAN_BLOCKED = "plan_blocked"
        const val JSON_PLAN_PAID = "plan_paid"
        private const val KEY_PLAN_BLOCKED = "plan_blocked"
        private const val KEY_PLAN_PAID = "plan_paid"

        const val ACCESS_LEVEL_ALPHA = "alpha"
        const val ACCESS_LEVEL_BETA = "beta"
        const val ACCESS_LEVEL_STANDARD = "standard"  // new default (2026-07-03 access-tier restructure)

        /**
         * The access ladder, as PURE functions — `standard < beta < alpha`.
         *
         * These carry the decision so it is testable without a Context (see
         * `FeatureVisibilityAlphaGateTest`, a plain JVM test — no Robolectric); the instance
         * methods below delegate to them. Both take the raw stored string, which is `""` from
         * process start until JS calls `syncFeatureVisibility()`, and both are therefore CLOSED
         * on `""` — that empty window happens on every cold boot, and it is the whole reason
         * these gates are positive rather than `!isHidden(id)`.
         */
        fun grantsBetaAccess(accessLevel: String): Boolean =
            accessLevel == ACCESS_LEVEL_BETA || accessLevel == ACCESS_LEVEL_ALPHA

        /** Strictly alpha. NOT inclusive downward — the DEFAULT beta cohort must not pass. */
        fun grantsAlphaAccess(accessLevel: String): Boolean =
            accessLevel == ACCESS_LEVEL_ALPHA
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Set of feature IDs the user should NOT see. */
    var hiddenFeatures: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_HIDDEN, value).commit() }

    /** 'standard' | 'beta' | 'alpha', or empty string. Mirrors user_profiles.special_access.
     *  Ladder: standard < beta < alpha (2026-07-03 access-tier restructure). */
    var accessLevel: String
        get() = prefs.getString(KEY_ACCESS_LEVEL, "") ?: ""
        set(value) { prefs.edit().putString(KEY_ACCESS_LEVEL, value).commit() }

    /** True when access is beta OR alpha (the ladder is inclusive upward). Gates the cloud
     *  Voice/AI surfaces, which moved alpha→beta in the 2026-07-03 access-tier restructure. */
    fun hasBetaAccess(): Boolean = grantsBetaAccess(accessLevel)

    /**
     * True ONLY for admin-promoted alpha accounts — the gate for alpha-rollout native surfaces
     * (today: the Sports Control Center card).
     *
     * 🔴 Use THIS, not `!isHidden(id)`, for an alpha feature. [isHidden] fails open by design, so
     * it admits everyone until JS syncs — on a cold boot that means the card flashes visible in
     * every non-alpha household. The two are not redundant and they are not interchangeable: this
     * closes the pre-sync window, while the `feature_access` row registers the feature and hides
     * it from non-alpha cohorts on every OTHER surface.
     *
     * ⚠️ Not a live kill switch. `feature-access-service.js` short-circuits an alpha account to
     * `{allowed:true}` BEFORE `rollout_status` is read, so flipping that row cannot revoke a
     * feature from an alpha account — relaxing this gate at graduation needs an APK.
     */
    fun hasAlphaAccess(): Boolean = grantsAlphaAccess(accessLevel)

    /** Account tier ('basic', 'core', 'plus', 'vip'). Mirrors user_profiles.tier. */
    var tier: String
        get() = prefs.getString(KEY_TIER, "") ?: ""
        set(value) { prefs.edit().putString(KEY_TIER, value).commit() }

    /** Epoch millis of last sync from JS. Useful for staleness detection. */
    var syncedAt: Long
        get() = prefs.getLong(KEY_SYNCED_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_SYNCED_AT, value).commit() }

    /**
     * The primary gate: should this feature be hidden from the user?
     *
     * Returns true ONLY when JS has explicitly told us to hide this feature.
     * If JS hasn't synced yet (empty set, syncedAt=0), returns false — fail
     * open during the brief startup window. The JS layer remains the
     * authoritative gate; this cache is for native UI rendering speed.
     */
    fun isHidden(featureId: String): Boolean = hiddenFeatures.contains(featureId)

    /** Convenience inverse for call sites that read more naturally as positive. */
    fun isVisible(featureId: String): Boolean = !isHidden(featureId)

    /**
     * Features the household's plan is too low for (row 180). Empty until a webapp that sends the key has
     * synced — fail open: nothing is shown as plan-blocked, and the dashboard's own trial gate still applies.
     */
    val planBlocked: Set<String>
        get() = prefs.getStringSet(KEY_PLAN_BLOCKED, emptySet()) ?: emptySet()

    /** Features whose row needs more than the free plan (row 180) — the trial warning shows on these. */
    val planPaid: Set<String>
        get() = prefs.getStringSet(KEY_PLAN_PAID, emptySet()) ?: emptySet()

    /**
     * Bulk import from a JS-originated JSON payload of shape:
     * {
     *   "hidden_features": ["gps", "ai_chat"],
     *   "access_level": "beta",
     *   "tier": "core",
     *   "synced_at": 1234567890
     * }
     */
    fun importFromJson(json: String) {
        val obj = org.json.JSONObject(json)

        val hiddenArr = obj.optJSONArray("hidden_features")
        val hiddenSet = mutableSetOf<String>()
        if (hiddenArr != null) {
            for (i in 0 until hiddenArr.length()) {
                hiddenSet.add(hiddenArr.getString(i))
            }
        }

        // Row 180. An older webapp does not send these keys ⇒ empty sets ⇒ nothing plan-blocked (fail open).
        val planBlockedSet = stringSet(obj.optJSONArray(JSON_PLAN_BLOCKED))
        val planPaidSet = stringSet(obj.optJSONArray(JSON_PLAN_PAID))

        prefs.edit()
            .putStringSet(KEY_PLAN_BLOCKED, planBlockedSet)
            .putStringSet(KEY_PLAN_PAID, planPaidSet)
            .putStringSet(KEY_HIDDEN, hiddenSet)
            .putString(KEY_ACCESS_LEVEL, obj.optString("access_level", ""))
            .putString(KEY_TIER, obj.optString("tier", ""))
            .putLong(KEY_SYNCED_AT, obj.optLong("synced_at", System.currentTimeMillis()))
            .commit()
    }

    private fun stringSet(arr: org.json.JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        return (0 until arr.length()).map { arr.getString(it) }.toSet()
    }

    /** Clear all visibility state (called on sign-out). */
    fun clear() {
        prefs.edit().clear().commit()
    }
}
