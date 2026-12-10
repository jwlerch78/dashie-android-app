package com.dashieapp.Dashie.halite.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.util.Log
import android.os.Parcelable
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.dashieapp.Dashie.R

/**
 * D-627 (re-scoped by O, 2026-11-16): **Settings is not re-themed on a live dark flip.**
 *
 * Seen by A on the Samsung (vc489, s09-dark.png): turning dark on with Settings open left the sheet half-themed (only
 * the rows rebound after the change went dark). Y's pick (a) on 11-16 ruled OUT the shared picker.
 *
 * 🔴 THE MECHANISM, MEASURED on the Samsung (vc496, 11-17 00:37Z), and it CORRECTS Y's first reading. That reading said
 * the flip arrives as an AppCompat configuration change; the first device run showed onConfigurationChanged NEVER fires
 * for it. DarkModeManager.setDarkMode() writes `dashie_dark_mode_prefs.is_dark_mode`, then forceResourcesNightMode()
 * rewrites the shared Resources' night bits IN PLACE (`updateConfiguration`, log "before=16 after=32"). No callback
 * reaches an open Activity: every view resolved AFTER that is dark, every view already drawn stays light. In that run
 * the list rows (all rebound by the switch's own refresh) went dark; the card and the header did not.
 *
 * So the trigger is the PREFERENCE, which every dark path writes (the schedule, the sidebar toggle, the JS bridge):
 * while the sheet is alive, a change to `is_dark_mode` re-themes it on the NEXT main-thread turn (setDarkMode writes
 * the pref before it updates the resources, and apply() notifies synchronously). onConfigurationChanged is kept for a
 * genuine system night change.
 *
 * Re-theming, on a NIGHT change only (rotation and repeat writes are no-ops):
 *   1. the activity's own two colours are re-applied (backdrop, the card the sheet sits on);
 *   2. every VISIBLE sheet fragment is detached + attached: its view (header included) is rebuilt under the new
 *      resources while the fragment instance, and its lambdas, survive. NOT recreate(): the lambda-built fragments
 *      cannot be restored by it (the manifest's rotation note). Fragments further back rebuild when navigated to.
 */
object SettingsLiveTheme {
    private const val TAG = "SettingsLiveTheme"
    private const val DARK_PREFS = "dashie_dark_mode_prefs"
    private const val KEY_IS_DARK = "is_dark_mode"

    private fun night(config: Configuration) = config.uiMode and Configuration.UI_MODE_NIGHT_MASK

    /**
     * Call once after setContentView: records the night mode the sheet was inflated under, and listens for the
     * dark-mode preference for as long as the Activity lives (unregistered on destroy).
     */
    fun remember(activity: AppCompatActivity) {
        val root = activity.findViewById<View>(R.id.settingsRoot) ?: return
        root.setTag(R.id.settingsRoot, night(activity.resources.configuration))
        val prefs = activity.getSharedPreferences(DARK_PREFS, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key != KEY_IS_DARK) return@OnSharedPreferenceChangeListener
            // Decide from the PREF (the source of truth), not from whichever Configuration object this Activity holds.
            val dark = p.getBoolean(KEY_IS_DARK, false)
            root.post {
                val cfg = Configuration(activity.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                }
                retheme(activity, cfg, "dark-mode pref")
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = prefs.unregisterOnSharedPreferenceChangeListener(listener)
        })
    }

    /** A genuine configuration change (system night mode, rotation, …). @return true when the sheet was re-themed. */
    fun onConfigurationChanged(activity: AppCompatActivity, newConfig: Configuration): Boolean =
        retheme(activity, newConfig, "configuration")

    /** @return true when the night mode differed from the one the sheet shows, and the sheet was re-themed. */
    fun retheme(activity: AppCompatActivity, config: Configuration, why: String): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val root = activity.findViewById<View>(R.id.settingsRoot) ?: return false
        val now = night(config)
        val was = root.getTag(R.id.settingsRoot) as? Int
        root.setTag(R.id.settingsRoot, now)
        if (was == null) {
            Log.w(TAG, "DROP: night mode at inflate was never recorded ($why); cannot tell a dark flip from a rotation — not re-theming")
            return false
        }
        if (was == now) return false

        root.setBackgroundColor(ContextCompat.getColor(activity, R.color.settings_backdrop))
        activity.findViewById<CardView>(R.id.settingsContainer)
            ?.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.settings_container_bg))

        val fm = activity.supportFragmentManager
        val visible = fm.fragments.filter { it.id == R.id.settingsFragmentContainer && it.isAdded && it.view != null && !it.isHidden }
        if (fm.isStateSaved) {
            Log.w(TAG, "DROP: sheet re-theme ($why) skipped — fragment state already saved; ${visible.size} page(s) keep the old theme")
            return true
        }
        if (visible.isNotEmpty()) {
            // D-637: the rebuild used to drop every list back to the top (O: a scheduled flip does this twice a day,
            // so "only on a flip" is not "rarely"). Save each list's scroll state before, restore it after.
            val scroll = visible.associateWith { f -> recyclers(f.view).map { it.layoutManager?.onSaveInstanceState() } }
            fm.beginTransaction().apply { visible.forEach { detach(it) } }.commitNow()
            fm.beginTransaction().apply { visible.forEach { attach(it) } }.commitNow()
            visible.forEach { f -> restoreScroll(recyclers(f.view), scroll[f].orEmpty()) }
        }
        Log.i(TAG, "re-themed the open sheet ($why) to ${if (now == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"}: " +
            "${visible.size} visible page(s) rebuilt")
        return true
    }

    /** Every RecyclerView under [v], in tree order, so the same index finds the same list after the rebuild. */
    private fun recyclers(v: View?): List<RecyclerView> = when (v) {
        is RecyclerView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { recyclers(v.getChildAt(it)) }
        else -> emptyList()
    }

    /**
     * Put each list back where it was. A rebuilt list may not have its rows yet (the adapter is fed asynchronously),
     * and a LayoutManager state applied to an empty list is dropped: so restore NOW when rows are present, otherwise
     * on the first batch of rows to arrive. A list count that changed across the rebuild is a loud DROP, not a guess.
     */
    private fun restoreScroll(lists: List<RecyclerView>, saved: List<Parcelable?>) {
        if (lists.size != saved.size) {
            Log.w(TAG, "DROP: scroll not restored — ${saved.size} list(s) before the re-theme, ${lists.size} after")
            return
        }
        lists.zip(saved).forEach { (rv, state) ->
            state ?: return@forEach
            val adapter = rv.adapter
            if (adapter == null || adapter.itemCount > 0) {
                rv.layoutManager?.onRestoreInstanceState(state)
                return@forEach
            }
            adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                private fun once() {
                    adapter.unregisterAdapterDataObserver(this)
                    rv.layoutManager?.onRestoreInstanceState(state)
                }
                override fun onChanged() = once()
                override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = once()
            })
        }
    }
}
