package com.dashieapp.Dashie.halite.settings.fragments

import android.content.Context
import com.dashieapp.Dashie.halite.settings.items.PickerOption
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.videofeed.DirectFeed

/**
 * The Video Feed editor on a tablet with no Home Assistant, for an RTSP feed (Smart Home P4a). The feed plays straight
 * from the camera ([DirectFeed]), so the HA-only rows (source type, frame rate, resolution, triggers) would do nothing
 * and are not shown; a Tapo camera gets a Stream choice instead.
 */
internal object VideoFeedEditorDirectRows {

    /** A Tapo camera's two streams; the camera app sets what each one is. */
    val TAPO_STREAMS = listOf(
        DirectFeed.STANDARD to "Standard (sub-stream, lighter)",
        DirectFeed.HIGH to "High (full resolution)",
    )
    const val STREAM_ID = "tapo_stream"

    fun directOnly(context: Context, sourceType: String): Boolean = sourceType == "rtsp" && DirectFeed.noHa(context)

    fun MutableList<SettingsItem>.addStreamChoice(url: String) {
        val current = DirectFeed.tapoStream(url) ?: return
        add(SettingsItem.Picker(
            id = STREAM_ID,
            label = "Stream",
            selectedValue = current,
            displayValue = if (current == DirectFeed.HIGH) "High" else "Standard",
            options = TAPO_STREAMS.map { PickerOption(it.first, it.second) },
        ))
    }

    fun MutableList<SettingsItem>.addTriggerNeedsHa() {
        add(SettingsItem.SectionHeader(id = "header_trigger", title = "Trigger"))
        add(SettingsItem.Info("trigger_needs_ha",
            "Showing this camera automatically needs Home Assistant, which this tablet isn't using. It opens from the camera button."))
    }
}
