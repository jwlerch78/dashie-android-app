package com.dashieapp.Dashie.halite.smarthome.household

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.videofeed.FeedStore
import com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets
import com.dashieapp.Dashie.util.StableDeviceId
import org.json.JSONArray
import org.json.JSONObject

/**
 * Smart Home camera feeds on the Dashie server, for tablets with no Home Assistant (build plan D6, John 2026-10-01:
 * "save these on the server in this instance instead of HA"). The twin of [com.dashieapp.Dashie.halite.videofeed.HaFeedStore]:
 * save, delete, this tablet's mode, and a pull every tablet on the account merges in ([merge]).
 *
 * 🔴 The camera login never leaves this tablet: [toServerRule] strips it, and the server refuses a rule that still
 * carries one. A tablet that pulls a feed it has no login for shows it as needing one, until logins are shared over
 * the home network (plan P2/P3). Contract row 173; the shared fixture is checked by HomeFeedStoreTest.
 */
object HomeFeedStore {

    private const val TAG = "SmartHomeScan"
    /** This tablet's own state for a feed: never in the shared rule (the server refuses the first three). */
    private val PER_TABLET = listOf("subscriptionMode", "enabled", "available", ON_SERVER)
    /** Set on a feed that came from the server, so one missing from it later was deleted elsewhere, not unsent. */
    const val ON_SERVER = "onServer"

    fun toServerRule(rule: JSONObject): JSONObject = JSONObject(rule.toString()).apply {
        PER_TABLET.forEach { remove(it) }
        keys().asSequence().toList().forEach { k ->
            val v = opt(k)
            if (v is String && StreamUrlSecrets.hasUserInfo(v)) put(k, StreamUrlSecrets.strip(v))
        }
    }

    fun save(context: Context, rule: JSONObject) {
        val id = rule.optString("id")
        val serverRule = toServerRule(rule)
        val mode = rule.optString("subscriptionMode", "subscribed")
        background(context, "save") { app ->
            val device = StableDeviceId.read(app)
            HouseholdSync.call(app, "upsert_home_feed", JSONObject().put("feed_id", id).put("rule", serverRule).put("device_id", device))
                ?: return@background noAccount("save $id")
            HouseholdSync.call(app, "set_home_feed_mode", JSONObject().put("feed_id", id).put("device_id", device).put("mode", mode))
            Log.i(TAG, "SMARTHOME_FEED_SAVED target=server id=$id mode=$mode")
        }
    }

    fun setMode(context: Context, feedId: String, mode: String) = background(context, "mode") { app ->
        HouseholdSync.call(app, "set_home_feed_mode",
            JSONObject().put("feed_id", feedId).put("device_id", StableDeviceId.read(app)).put("mode", mode))
            ?: return@background noAccount("mode $feedId")
        Log.i(TAG, "SMARTHOME_FEED_MODE target=server id=$feedId mode=$mode")
    }

    fun delete(context: Context, feedId: String) = background(context, "delete") { app ->
        HouseholdSync.call(app, "delete_home_feed", JSONObject().put("feed_id", feedId)) ?: return@background noAccount("delete $feedId")
        Log.i(TAG, "SMARTHOME_FEED_DELETED target=server id=$feedId")
    }

    /** The account's feeds (`[{feed_id, rule, device_modes}]`), or null with no account. Blocking. */
    fun fetch(context: Context): JSONArray? =
        HouseholdSync.call(context.applicationContext, "list_home_feeds", JSONObject())?.let { it.optJSONArray("feeds") ?: JSONArray() }

    class Merged(val rules: List<JSONObject>, val unsent: List<JSONObject>)

    /**
     * [local] rules with the server's feeds merged in. HA feeds are left as they are. For each Smart Home feed:
     * - on the server: the server's rule, with this tablet's login put back and this tablet's mode
     *   (`device_modes[deviceId]`, else the local mode, else On-demand);
     * - saved here in the last moments ([recentlySaved]): the local copy wins;
     * - missing from the server after having been on it: deleted on another tablet, so removed here;
     * - never on the server (saved while offline or signed out): kept, and returned in [Merged.unsent] to send.
     */
    fun merge(local: List<JSONObject>, server: JSONArray, deviceId: String, recentlySaved: (String) -> Boolean): Merged {
        val rows = (0 until server.length()).map { server.getJSONObject(it) }.associateBy { it.optString("feed_id") }
        val localById = local.associateBy { it.optString("id") }
        val out = mutableListOf<JSONObject>()
        val unsent = mutableListOf<JSONObject>()
        for (r in local) {
            val id = r.optString("id")
            when {
                !FeedStore.isHome(r) -> out += r
                recentlySaved(id) -> out += r
                id in rows -> {}
                r.optBoolean(ON_SERVER) -> Log.i(TAG, "SMARTHOME_FEED_REMOVED id=$id reason=deleted-on-another-tablet")
                else -> { out += r; unsent += r }
            }
        }
        for ((id, row) in rows) {
            if (recentlySaved(id) && id in localById) continue
            val rule = JSONObject(row.getJSONObject("rule").toString()).put(FeedStore.KEY, FeedStore.HOME)
            val withLogin = StreamUrlSecrets.keepLocalSecrets(JSONArray().put(rule), local).getJSONObject(0)
            val mode = row.optJSONObject("device_modes")?.optString(deviceId)?.takeIf { it.isNotEmpty() }
                ?: localById[id]?.optString("subscriptionMode")?.takeIf { it.isNotEmpty() }
                ?: "subscribed"
            out += withLogin.put("subscriptionMode", mode).put("enabled", mode != "ignored").put(ON_SERVER, true)
        }
        return Merged(out, unsent)
    }

    private fun noAccount(what: String) { Log.w(TAG, "DROP: home feed $what not sent: no Dashie account on this tablet") }

    private fun background(context: Context, name: String, block: (Context) -> Unit) {
        val app = context.applicationContext
        Thread({ runCatching { block(app) }.onFailure { Log.w(TAG, "DROP: home feed $name failed: ${it.message}") } }, "HomeFeed-$name").start()
    }
}
