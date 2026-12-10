package com.dashieapp.Dashie.halite.videofeed

import android.content.Context
import com.dashieapp.Dashie.halite.smarthome.household.HomeFeedStore
import org.json.JSONObject

/**
 * Where a camera feed is saved (Smart Home build plan D6, John 2026-10-01): a tablet with no Home Assistant saves
 * it on the Dashie server ([HomeFeedStore]); a tablet with HA keeps it in HA's feed list ([HaFeedStore]), the
 * standard approach. A feed saved with no HA is tagged `store: "home"` and belongs to the server from then on.
 *
 * Each tablet shows only its own side: Smart Home feeds with no HA, HA feeds with HA. The other side's feeds are
 * hidden, never deleted, so switching HA on or off loses nothing (moving them across is a later phase).
 */
object FeedStore {

    const val KEY = "store"
    const val HOME = "home"

    fun isHome(rule: JSONObject): Boolean = rule.optString(KEY) == HOME

    /** Whether this tablet shows [rule]; [noHa] is [DirectFeed.noHa]. */
    fun visible(rule: JSONObject, noHa: Boolean): Boolean = isHome(rule) == noHa

    /** A rule saved on a tablet with no HA is a Smart Home feed: tag it so it goes to the server, never to HA. */
    fun tag(context: Context, rule: JSONObject): JSONObject = if (DirectFeed.noHa(context)) rule.put(KEY, HOME) else rule

    fun save(context: Context, rule: JSONObject) =
        if (isHome(rule)) HomeFeedStore.save(context, rule) else HaFeedStore.save(context, rule)

    fun delete(context: Context, rule: JSONObject) {
        val id = rule.optString("id")
        if (isHome(rule)) HomeFeedStore.delete(context, id) else HaFeedStore.delete(context, id)
    }

    fun setMode(context: Context, rule: JSONObject, mode: String) {
        val id = rule.optString("id", rule.optString("ruleId", ""))
        if (isHome(rule)) HomeFeedStore.setMode(context, id, mode) else HaFeedStore.setMode(context, id, mode)
    }
}
