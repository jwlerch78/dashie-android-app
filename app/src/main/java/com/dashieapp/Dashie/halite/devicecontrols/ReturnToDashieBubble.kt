package com.dashieapp.Dashie.halite.devicecontrols

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.dashieapp.Dashie.MainActivity
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption

/**
 * K3b — a floating "Back to Dashie" chip, shown while the user is OUTSIDE Dashie in an Android
 * settings screen. Approved by John 2026-10-16 ("Yes - we can add that there").
 *
 * 🔴 WHY IT EXISTS. `SettingsLauncher.openSystemSettings()` and its seven siblings are
 * fire-and-forget (`startActivity` + `NEW_TASK`, no return plumbing). On hardware shipped with
 * BOTH system bars disabled — the Kingtop — leaving Dashie strands an ordinary family in Android
 * Settings **until a reboot**. K3a hides those rows behind Advanced Controls, but that is a
 * MITIGATION: the row still strands anyone who turns Advanced on, which is exactly the person most
 * likely to open it. This is the way back.
 *
 * 🔑 WHY A REAL WINDOW AND NOT THE EXISTING OVERLAY. `halite/music/MusicPlayerOverlayManager`
 * states in its own header that it "uses Activity-level views (ViewGroup) instead of WindowManager
 * overlays". An Activity-level view **cannot draw over Android Settings**, because Dashie's
 * Activity is not drawing then. So the closest existing overlay is deliberately not a system
 * overlay, and this is new work rather than a second copy of it (standing rule 1 satisfied by
 * having looked, not by assuming).
 *
 * 🔑 WHY `SettingsLauncher` RAISES IT. That class is the single choke point that owns all eight
 * exits, so it already knows an exit is in flight — no second notion of "outside Dashie" is
 * needed, and a ninth exit added later gets the bubble for free. [hide] is called from Dashie's
 * existing `onResume`, which is a hide, not a decision.
 *
 * ⚠️ THE ONE RISK THIS CODE CANNOT RETIRE: some ROMs suppress overlays over their OWN Settings
 * app. That is why this is built and proven on the Kingtop BEFORE the eight exits are wired — a
 * single cheap device check can kill the approach early. Until it has been seen on that unit with
 * both system bars disabled, "it works" is unproven ([[measure_the_shipping_configuration]]).
 */
object ReturnToDashieBubble {
    private const val TAG = "ReturnBubble"

    private var view: View? = null

    /**
     * Raise the chip. Idempotent, and a no-op (loudly) without the overlay permission.
     *
     * 🔴 NOT a permission REQUEST. The user is one tap from leaving; a permission dialog is not a
     * safe place to put them. The exit rows are hidden instead when the permission is absent (the
     * same mechanism as K3a), and `PermissionsCatalog` already offers the permission on its own
     * page. A button that silently does not exist would be worse than none, because the row stops
     * looking dangerous.
     */
    fun show(context: Context, exit: String) {
        // O's condition: the hide path must be LOUD. HW measured this permission allowed on
        // exactly ONE unit's ROM, which is not the fleet — a silent absence teaches us nothing
        // about how many devices land here.
        if (!BackgroundLaunchExemption.canDrawOverlays(context)) {
            Log.w(TAG, "DROP: RETURN_BUTTON unavailable reason=no_overlay_permission exit=$exit")
            return
        }
        if (view != null) {
            Log.i(TAG, "RETURNBTN: already shown, not re-adding exit=$exit")
            return
        }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            Log.w(TAG, "DROP: RETURN_BUTTON unavailable reason=no_window_service exit=$exit")
            return
        }
        val chip = buildChip(context.applicationContext)
        try {
            wm.addView(chip, chipLayout())
            view = chip
            Log.i(TAG, "RETURNBTN: shown exit=$exit")
        } catch (e: Exception) {
            // The permission can be revoked between the check above and this call, and some ROMs
            // refuse the window outright. Either way the user is about to be outside Dashie with
            // no way back, so this must never be silent.
            Log.w(TAG, "DROP: RETURN_BUTTON addView refused exit=$exit — ${e.message}")
        }
    }

    /** Remove the chip. Safe to call when nothing is shown. */
    fun hide(context: Context) {
        val shown = view ?: return
        view = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        try {
            wm?.removeView(shown)
            Log.i(TAG, "RETURNBTN: hidden")
        } catch (e: Exception) {
            Log.w(TAG, "DROP: RETURN_BUTTON removeView failed — ${e.message}")
        }
    }

    /** Visible for the policy test: is the chip currently up? */
    internal fun isShown(): Boolean = view != null

    /** Test seam — plain-JUnit callers have no WindowManager. */
    internal fun resetForTest() { view = null }

    private fun buildChip(appContext: Context): TextView = TextView(appContext).apply {
        text = "← Dashie"
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(36, 20, 36, 20)
        background = GradientDrawable().apply {
            cornerRadius = 48f
            setColor(Color.parseColor("#CC1565C0"))
        }
        setOnClickListener {
            // 🔑 NO `FLAG_ACTIVITY_CLEAR_TASK`, deliberately — and not only to stay outside
            // AppRestarter's guard. Clearing the task would DESTROY the dashboard the user is
            // trying to get back to. This brings the existing task forward instead.
            // AppRestarter.startClearTask is the wrong tool here: it needs an Activity and
            // finishes it, and there is no Dashie Activity in the foreground at this moment.
            try {
                appContext.startActivity(
                    Intent(appContext, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    }
                )
                Log.i(TAG, "RETURNBTN: tapped → foreground")
            } catch (e: Exception) {
                Log.w(TAG, "DROP: RETURN_BUTTON tap failed to start Dashie — ${e.message}")
            }
            hide(appContext)
        }
    }

    private fun chipLayout(): WindowManager.LayoutParams {
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 24
        }
    }
}
