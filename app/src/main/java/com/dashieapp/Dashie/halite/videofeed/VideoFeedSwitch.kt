package com.dashieapp.Dashie.halite.videofeed

import android.content.Context
import android.content.Intent
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences

/**
 * The one "cameras on/off" switch (`videoFeed.enabled`). It gates the sidebar camera button, so a change must be
 * broadcast: `ACTION_VIDEO_FEED_CONFIG_CHANGED` is what the sidebar and the webapp listen for (the same broadcast the
 * Video Feeds page's `notifyVideoFeedEnabledChanged` sends). Used by Smart Home → Cameras (John, 09-30: the switch
 * belongs at the top of the Cameras page, and adding a camera turns cameras on).
 */
object VideoFeedSwitch {

    fun isOn(context: Context): Boolean = VideoFeedPreferences(context).enabled

    fun set(context: Context, on: Boolean) {
        val prefs = VideoFeedPreferences(context)
        if (prefs.enabled == on) return
        prefs.enabled = on
        if (on) prefs.pullFeeds()   // HA's feeds with HA, the account's Smart Home feeds without
        notifyChanged(context)
    }

    /** Tell the sidebar and the webapp the feed config changed (they re-read it; the webapp uploads it, stripped). */
    fun notifyChanged(context: Context) =
        context.sendBroadcast(Intent("com.dashieapp.Dashie.ACTION_VIDEO_FEED_CONFIG_CHANGED").setPackage(context.packageName))
}
