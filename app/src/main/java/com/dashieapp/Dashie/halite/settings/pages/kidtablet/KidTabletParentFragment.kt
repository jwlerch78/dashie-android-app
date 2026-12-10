package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.Action

/**
 * The Parents page's VIEW: draws [KidTabletParentSchema.Page] into `fragment_kid_tablet_parent.xml` and hands every
 * tap to [onKidParentAction] (KidTabletParentSettings.kt), which owns where it goes. No decisions here.
 *
 * Re-drawn on every resume, so coming back from the Display page, the Layout page, the lock sheet or Android's
 * "Display over other apps" list shows what is true now (the alert goes once the permission is on).
 *
 * Each tile's words, tone and tap all come from the SAME [Action], so the tiles can be reordered without one ever doing
 * what another says. The tiles are inflated per render into two rows from [KidTabletParentSchema.Page.rows] (family app:
 * 3 + 2 with the lock, 2 + 2 without it, John 10-15; Dashie Kids: 2 + 3, 1 + 3 without it, John 10-26), so a tile that is
 * not on the page has no view at all.
 */
class KidTabletParentFragment : Fragment(R.layout.fragment_kid_tablet_parent) {

    /** What the page logged last, so it logs on a change, not on every resume. */
    private var lastLogged: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val host = activity as? SettingsActivity ?: return
        view.findViewById<View>(R.id.kidparentBack).setOnClickListener { host.finishWithReopenCC() }
        view.findViewById<View>(R.id.kidparentDone).setOnClickListener { host.finishWithReopenCC() }
        view.findViewById<View>(R.id.kidparentChange).setOnClickListener { host.onKidParentAction(Action.CHANGE_WHO) }
        view.findViewById<View>(R.id.kidparentPinChange).setOnClickListener { host.onKidParentAction(Action.CHANGE_PIN) }
        view.findViewById<View>(R.id.kidparentFix).setOnClickListener { host.onKidParentAction(Action.FIX_OVERLAY) }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    fun render() {
        val view = view ?: return
        val host = activity as? SettingsActivity ?: return
        val inputs = host.kidParentInputs()
        val page = KidTabletParentSchema.build(inputs)

        view.findViewById<TextView>(R.id.kidparentChip).apply {
            visibility = if (page.chip != null) View.VISIBLE else View.GONE
            text = page.chip.orEmpty()
        }
        view.findViewById<TextView>(R.id.kidparentAvatar).apply {
            visibility = if (page.stripInitial != null) View.VISIBLE else View.GONE
            text = page.stripInitial.orEmpty()
        }
        view.findViewById<TextView>(R.id.kidparentWho).text = SpannableStringBuilder(page.stripWho).apply {
            if (page.stripDetail.isNotBlank()) {
                val start = length
                append(" · ").append(page.stripDetail)
                setSpan(ForegroundColorSpan(color(R.color.kidparent_on_navy_muted)), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        view.findViewById<View>(R.id.kidparentAlert).visibility = if (page.alert != null) View.VISIBLE else View.GONE
        page.alert?.let { (bold, rest) ->
            view.findViewById<TextView>(R.id.kidparentAlertText).text = SpannableStringBuilder(bold).apply {
                setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(color(R.color.kidparent_text)), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(" ").append(rest)
            }
        }
        view.findViewById<TextView>(R.id.kidparentPinChange).text = page.pinLink
        val rows = listOf(view.findViewById<LinearLayout>(R.id.kidparentRowTop), view.findViewById<LinearLayout>(R.id.kidparentRowBottom))
        page.rows.forEachIndexed { r, tiles ->
            val row = rows.getOrNull(r) ?: run {
                PersistentLog.warn(TAG, "DROP: KIDPARENT no row ${r + 1} for ${tiles.map { it.action }} - not on the page")
                return@forEachIndexed
            }
            fillRow(row, tiles, host)
        }
        view.findViewById<TextView>(R.id.kidparentFooter).apply {
            visibility = if (page.footer != null) View.VISIBLE else View.GONE
            text = page.footer.orEmpty()
        }

        view.findViewById<LinearLayout>(R.id.kidparentLegal).apply {
            visibility = if (page.legal.isNotEmpty()) View.VISIBLE else View.GONE
            fillLegal(this, page.legal, host)
        }

        val line = page.logLine(inputs)
        if (line != lastLogged) {
            lastLogged = line
            PersistentLog.info(TAG, "KIDPARENT: shown $line")
        }
    }

    private fun fillRow(row: LinearLayout, tiles: List<KidTabletParentSchema.Tile>, host: SettingsActivity) {
        row.removeAllViews()
        tiles.forEachIndexed { i, tile ->
            val v = LayoutInflater.from(row.context).inflate(R.layout.item_kid_parent_tile, row, false)
            if (i > 0) (v.layoutParams as LinearLayout.LayoutParams).marginStart = (12 * resources.displayMetrics.density).toInt()
            bindTile(v, tile, host)
            row.addView(v)
        }
    }

    /** D-492: the legal pages as underlined links separated by " · " (a line, not tiles). Title only; the same tap path. */
    private fun fillLegal(row: LinearLayout, links: List<KidTabletParentSchema.Tile>, host: SettingsActivity) {
        row.removeAllViews()
        links.forEachIndexed { i, link ->
            if (i > 0) row.addView(legalText(row, " · ").apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            row.addView(legalText(row, link.title).apply {
                paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                contentDescription = "${link.title}. ${link.subtitle}"
                minHeight = (44 * resources.displayMetrics.density).toInt()
                setOnClickListener { host.onKidParentAction(link.action) }
            })
        }
    }

    private fun legalText(row: LinearLayout, text: String) = TextView(row.context).apply {
        this.text = text
        gravity = android.view.Gravity.CENTER_VERTICAL
        textSize = 15f
        setTextColor(color(R.color.kidparent_on_navy_muted))
        typeface = androidx.core.content.res.ResourcesCompat.getFont(row.context, R.font.fredoka_bold)
    }

    private fun bindTile(v: View, tile: KidTabletParentSchema.Tile, host: SettingsActivity) {
        val (icon, tint) = ICONS.getValue(tile.action)
        v.findViewById<ImageView>(R.id.kidparentTileIcon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(color(tint))
        }
        v.findViewById<TextView>(R.id.kidparentTileTitle).text = tile.title
        v.findViewById<TextView>(R.id.kidparentTileSubtitle).apply {
            text = tile.subtitle
            visibility = if (tile.subtitle.isBlank()) View.GONE else View.VISIBLE   // Exit in Dashie Kids (John 11-19)
            setTextColor(color(when (tile.tone) {
                KidTabletParentSchema.Tone.PLAIN -> R.color.kidparent_subtext
                KidTabletParentSchema.Tone.LOCKED -> R.color.kidparent_locked
                KidTabletParentSchema.Tone.UPDATE -> R.color.kidparent_update
            }))
        }
        v.setBackgroundResource(when (tile.tone) {
            KidTabletParentSchema.Tone.PLAIN -> R.drawable.kidparent_tile_plain
            KidTabletParentSchema.Tone.LOCKED -> R.drawable.kidparent_tile_locked
            KidTabletParentSchema.Tone.UPDATE -> R.drawable.kidparent_tile_update
        })
        v.findViewById<TextView>(R.id.kidparentTileDetail).apply {
            visibility = if (tile.detail != null) View.VISIBLE else View.GONE
            text = tile.detail.orEmpty()
        }
        v.findViewById<View>(R.id.kidparentTileDot).visibility = if (tile.dot) View.VISIBLE else View.GONE
        v.contentDescription = listOfNotNull(tile.title, tile.subtitle.ifBlank { null }, tile.detail).joinToString(". ")
        v.setOnClickListener { host.onKidParentAction(tile.action) }
    }

    private fun color(id: Int) = ContextCompat.getColor(requireContext(), id)

    companion object {
        private const val TAG = "KidTabletParent"

        /** Each tile's icon and its tint (the mock-up's). */
        private val ICONS = mapOf(
            Action.LOCK to (R.drawable.ic_kidparent_lock to R.color.kidparent_locked),
            Action.RELOAD to (R.drawable.ic_kidparent_reload to R.color.kidparent_icon_reload),
            Action.UPDATE to (R.drawable.ic_kidparent_update to R.color.kidparent_update),
            Action.ALL_SETTINGS to (R.drawable.ic_kidparent_gear to R.color.kidparent_icon_gear),
            Action.EXIT to (R.drawable.ic_kidparent_exit to R.color.kidparent_icon_exit),
            Action.TASKS_REWARDS to (R.drawable.ic_kidparent_tasks to R.color.kidparent_icon_tasks),
            Action.CALENDARS to (R.drawable.ic_kidparent_calendar to R.color.kidparent_update),
            Action.DELETE_ACCOUNT to (R.drawable.ic_kidparent_delete to R.color.kidparent_icon_delete),
        )
    }
}
