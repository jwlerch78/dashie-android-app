package com.dashieapp.Dashie.halite.settings.adapters

import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.items.SettingsItem

/**
 * SettingsItem.Choice: a label (and sub line) with a 2-3 segment control on the right (KIDCAL3, KS 2026-11-18, O ruling
 * (b)). Its own file so SettingsAdapter (already past its size target) only gains one branch per dispatch.
 *
 * Layouts only differ per appearance (item_settings_choice / item_kids_settings_choice): both carry tvLabel, tvSublabel and
 * the segments choice0..choice2, whose selected look is a state_selected selector in the layout. This holder sets text,
 * visibility and isSelected, and nothing about colors, so the appearance rule ("layouts only") holds.
 */
class ChoiceRowViewHolder(
    view: View,
    private val style: (View, SettingsAdapter.SectionPosition) -> Unit,
    private val onChange: (SettingsItem.Choice, String) -> Unit,
) : RecyclerView.ViewHolder(view) {

    private val tvLabel: TextView = view.findViewById(R.id.tvLabel)
    private val tvSublabel: TextView = view.findViewById(R.id.tvSublabel)
    private val segments: List<TextView> = SEGMENT_IDS.map { view.findViewById(it) }

    fun bind(item: SettingsItem.Choice, sectionPosition: SettingsAdapter.SectionPosition) {
        style(itemView, sectionPosition)
        tvLabel.text = item.label
        tvSublabel.text = item.sublabel
        tvSublabel.visibility = if (item.sublabel != null) View.VISIBLE else View.GONE
        itemView.alpha = if (item.isEnabled) 1.0f else 0.5f
        segments.forEachIndexed { i, seg ->
            val option = item.options.getOrNull(i)
            seg.visibility = if (option != null) View.VISIBLE else View.GONE
            if (option == null) { seg.setOnClickListener(null); return@forEachIndexed }
            val (value, text) = option
            seg.text = text
            seg.isSelected = value == item.selected
            seg.contentDescription = "${item.label}: $text"
            seg.isEnabled = item.isEnabled
            seg.setOnClickListener { if (item.isEnabled && value != item.selected) onChange(item, value) }
        }
    }

    companion object {
        /** One per possible option; SchemaItem.Choice.MAX_OPTIONS must not exceed this. */
        val SEGMENT_IDS = listOf(R.id.choice0, R.id.choice1, R.id.choice2)
    }
}
