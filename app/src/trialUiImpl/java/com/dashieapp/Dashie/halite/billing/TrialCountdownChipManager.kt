package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import com.dashieapp.Dashie.halite.theming.NativeThemeManager
import com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate

/**
 * Bottom-left "Trial: N days left" chip. Visible when:
 *  - subscription_status == 'trialing'
 *  - daysRemaining is in (0..5]
 * Otherwise hidden. Tapping fires the same SUBSCRIBE broadcast as the
 * trial-expired overlay so the same QR purchase flow opens.
 *
 * Registered with the visibility gate as OVERLAY_FULL_ONLY so the gate
 * force-hides it on page reload / OFF mode (splash, login, settings).
 *
 * Follows the theme's light/dark (John, 2026-10-06: "Yes, fix it"). The XML draws dark glass with
 * #FFA800, which is right on a dark page and unreadable on every light one — amber on translucent grey
 * over near-white. Dark mode keeps the XML exactly; light mode repaints the pill in the theme's own
 * widget colour (NativeThemeManager.bgPrimary) with a deep amber, #8A5A00, ~5.5:1 on white.
 */
class TrialCountdownChipManager(
    private val activity: Activity,
    private val visibilityGate: NativeWidgetVisibilityGate? = null
) {
    companion object {
        private const val TAG = "TrialCountdownChip"
        private const val DAYS_THRESHOLD = 3
        private val AMBER = Color.parseColor("#FFA800")
        private val AMBER_DEEP = Color.parseColor("#8A5A00")
    }

    private var chipView: View? = null

    /** NativeThemeManager calls this off the UI thread (from the JS bridge) on every theme change. */
    private val themeListener: () -> Unit = { activity.runOnUiThread { chipView?.let { paint(it) } } }
    private val subPrefs = SubscriptionPreferences(activity)

    fun refresh() {
        if (com.dashieapp.Dashie.BuildConfig.KIDS_APP) return   // D-516 KIDSGUARD: always false here - Kids compiles src/trialUiStub since ruling (d); kept to avoid churn before submission, cleanup under D-526
        activity.runOnUiThread {
            // Amazon Appstore IAP compliance: tapping the chip fires the
            // Subscribe broadcast (historically routed to the in-app QR
            // purchase). Even though the trial-expired modal is itself
            // scrubbed of payment paths on amazon, the chip is still a
            // "Subscribe" surface in the user's mind — and Amazon's policy
            // bars *any* in-app surface that hints at external payment.
            // Drop the chip entirely on amazon.
            if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon") {
                hide()
                return@runOnUiThread
            }
            // Brand-split T4: the chip fires ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE, so
            // it is a subscribe surface. shouldShowFull() already excludes KIOSK, which
            // should make this redundant — but that gate answers "is the dashboard
            // painted right now?", not "is this device the free HA edition?", and the
            // two drift (e.g. forceKioskMode set while the gate still reads FULL).
            // Gate on the mode itself rather than relying on a proxy.
            if (com.dashieapp.Dashie.halite.HaEditionGate.isHaMode(activity)) {
                hide()
                return@runOnUiThread
            }
            val status = subPrefs.subscriptionStatus
            val days = subPrefs.daysRemaining
            // Don't show outside FULL mode — splash / login / kiosk have
            // no trial concept. shouldShowFull() returns false on KIOSK.
            val gateAllows = visibilityGate?.shouldShowFull() ?: true
            if (status == SubscriptionPreferences.STATUS_TRIALING
                && days in 1..DAYS_THRESHOLD
                && gateAllows
            ) {
                show(days)
            } else {
                hide()
            }
        }
    }

    private fun show(days: Int) {
        if (com.dashieapp.Dashie.BuildConfig.KIDS_APP) return   // D-516 KIDSGUARD: always false here - Kids compiles src/trialUiStub since ruling (d); kept to avoid churn before submission, cleanup under D-526
        try {
            val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            val view = chipView ?: LayoutInflater.from(activity)
                .inflate(R.layout.view_trial_countdown_chip, root, false)
                .also { v ->
                    val body = v.findViewById<LinearLayout>(R.id.trialChipBody)
                    body.setOnClickListener {
                        if (com.dashieapp.Dashie.BuildConfig.KIDS_APP) return@setOnClickListener   // D-516 KIDSGUARD: always false here - Kids compiles src/trialUiStub since ruling (d); kept to avoid churn before submission, cleanup under D-526
                        Log.i(TAG, "Trial chip tapped — opening subscribe flow")
                        activity.sendBroadcast(
                            Intent("com.dashieapp.Dashie.ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE")
                                .apply { setPackage(activity.packageName) }
                        )
                    }
                }
            // Update label every refresh in case days have decremented.
            val label = view.findViewById<TextView>(R.id.textTrialChipDays)
            label.text = if (days == 1) "Trial: 1 day left" else "Trial: $days days left"

            paint(view)
            if (chipView == null) {
                root.addView(view)
                NativeThemeManager.addListener(themeListener)
                visibilityGate?.register(view, NativeWidgetVisibilityGate.WidgetKind.OVERLAY_FULL_ONLY)
                chipView = view
                Log.i(TAG, "Trial countdown chip shown ($days days)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show chip: ${e.message}", e)
        }
    }

    /** Dark page: the XML as drawn. Light page: the theme's widget colour + deep amber. */
    private fun paint(view: View) {
        val dark = NativeThemeManager.getIsDarkOr(
            com.dashieapp.Dashie.devicecontrols.DarkModeManager.getStoredPreference(activity) ?: true)
        val body = view.findViewById<LinearLayout>(R.id.trialChipBody)
        val label = view.findViewById<TextView>(R.id.textTrialChipDays)
        val icon = (body.getChildAt(0) as? ImageView)
        if (dark) {
            body.setBackgroundResource(R.drawable.bg_trial_chip)
            label.setTextColor(AMBER)
            icon?.imageTintList = ColorStateList.valueOf(AMBER)
            return
        }
        val fill = NativeThemeManager.getBgPrimaryOr(Color.WHITE)
        val r = 20f * activity.resources.displayMetrics.density
        val px = { dp: Float -> (dp * activity.resources.displayMetrics.density).toInt() }
        fun pill(stroke: Int, strokeColor: Int) = GradientDrawable().apply {
            setColor(fill); cornerRadius = r; setStroke(stroke, strokeColor)
        }
        body.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), pill(px(2f), AMBER_DEEP))
            addState(intArrayOf(), pill(px(1f), AMBER_DEEP))
        }
        label.setTextColor(AMBER_DEEP)
        icon?.imageTintList = ColorStateList.valueOf(AMBER_DEEP)
    }

    private fun hide() {
        if (com.dashieapp.Dashie.BuildConfig.KIDS_APP) return   // D-516 KIDSGUARD: always false here - Kids compiles src/trialUiStub since ruling (d); kept to avoid churn before submission, cleanup under D-526
        val view = chipView ?: return
        try {
            NativeThemeManager.removeListener(themeListener)
            visibilityGate?.unregister(view)
            (view.parent as? ViewGroup)?.removeView(view)
            chipView = null
            Log.i(TAG, "Trial countdown chip hidden")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to hide chip: ${e.message}")
        }
    }
}
