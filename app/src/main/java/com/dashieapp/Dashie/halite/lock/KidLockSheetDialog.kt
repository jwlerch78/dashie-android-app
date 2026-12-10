package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.lock.KidLockSheet.Mode
import com.dashieapp.Dashie.halite.settings.permissions.PermissionsCatalog
import java.time.ZonedDateTime

/**
 * The kid lock's UNLOCK screen (`dialog_kid_lock_sheet.xml`; John 10-15: "the unlock screen comes up when the user clicks
 * the lock"): draws [KidLockSheet.sheet] and carries out each tap. Every unlock asks the household PIN; Lock again now
 * does not. Every write goes through [KidLockController.userWrite]. It closes after a write: the lock is a toggle, and the
 * page behind it (the Parents tile, the chip) shows what is true now.
 *
 * A4 (KS 10-11): with the lock in use and "Display over other apps" off ([KidLockOverlayNeed]), the sheet says so and
 * offers Allow, Advanced › Permissions' own fix ([PermissionsCatalog.fix], "overlay").
 */
class KidLockSheetDialog(
    private val activity: Activity,
    private val prefs: HalitePreferences,
    private val onDone: () -> Unit,
) {
    private val view: View = LayoutInflater.from(activity).inflate(R.layout.dialog_kid_lock_sheet, null)
    private val dialog: AlertDialog = AlertDialog.Builder(activity).setView(view).create()
    private var shown: KidLockSheet.Sheet? = null

    fun show() {
        view.findViewById<View>(R.id.kidlockClose).setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.kidlockAllow).setOnClickListener {
            PersistentLog.info(TAG, "KIDLOCK: overlay allow tapped")
            dialog.dismiss()
            PermissionsCatalog.fix(activity, "overlay")
        }
        view.findViewById<View>(R.id.kidlockUnlockNow).setOnClickListener { unlockNow() }
        view.findViewById<View>(R.id.kidlockLockAgain).setOnClickListener { lockAgainNow() }
        render()
        dialog.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.show()
        // The mock-up's 600 px sheet, never wider than the screen.
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout(minOf((620 * dm.density).toInt(), dm.widthPixels - (32 * dm.density).toInt()), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun render() {
        val k = prefs.kidLock
        val now = ZonedDateTime.now()
        val v = KidLockController.verdict()
        val s = KidLockSheet.sheet(v, k.mode, k.lockAt, k.unlockAt, k.days, now, prefs.display.use24HourClock)
        shown = s

        view.findViewById<TextView>(R.id.kidlockStatus).text = s.status
        val needsOverlay = KidLockOverlayNeed.needsOverlay(v?.reason, BackgroundLaunchExemption.canDrawOverlays(activity))
        if (needsOverlay) PersistentLog.info(TAG, "KIDLOCK: overlay needed (reason=${v?.reason})")
        view.findViewById<View>(R.id.kidlockOverlay).visibility = if (needsOverlay) View.VISIBLE else View.GONE
        view.findViewById<TextView>(R.id.kidlockOverlayText).text = KidLockOverlayNeed.SHEET_LINE

        val hasUnlock = s.unlockNow != null || s.durations.isNotEmpty() || s.lockAgainNow
        view.findViewById<View>(R.id.kidlockUnlockSection).visibility = if (hasUnlock) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.kidlockUnlockNow).visibility = if (s.unlockNow != null) View.VISIBLE else View.GONE
        view.findViewById<TextView>(R.id.kidlockUnlockNowDetail).text = s.unlockNow?.detail.orEmpty()
        view.findViewById<View>(R.id.kidlockLockAgain).visibility = if (s.lockAgainNow) View.VISIBLE else View.GONE
        val pills = view.findViewById<LinearLayout>(R.id.kidlockDurations)
        pills.removeAllViews()
        s.durations.forEachIndexed { i, c ->
            pills.addView(pill(c.label) { unlockFor(c) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }

        view.findViewById<TextView>(R.id.kidlockClose).text = "Cancel"
    }

    // ── Taps ─────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun unlockNow() {
        val u = shown?.unlockNow ?: return
        withPin {
            if (u.until != null) {
                KidLockController.userWrite("unlock") { it.unlockedUntil = u.until.toString() }
            } else {
                // Always has no next lock time: "until you lock it again" is the lock Off; "Lock Dashie" turns it on.
                KidLockController.userWrite("unlock") { it.mode = Mode.OFF.wire; it.unlockedUntil = "" }
            }
            PersistentLog.info(TAG, "KIDLOCK: unlock until=${u.until ?: "off"} (pin ok)")
            written()
        }
    }

    private fun unlockFor(c: KidLockSheet.Choice) = withPin {
        // From the tap, not from when the screen was drawn (vc400 on the Fire: a 5 min unlock ended 24 s early).
        val until = c.until(java.time.Instant.now())
        KidLockController.userWrite("unlock-for") { it.unlockedUntil = until.toString() }
        PersistentLog.info(TAG, "KIDLOCK: unlock-for ${c.label} until=$until (pin ok)")
        written()
    }

    private fun lockAgainNow() {
        KidLockController.userWrite("lock-again-now") { it.unlockedUntil = "" }
        PersistentLog.info(TAG, "KIDLOCK: lock-again-now")
        written()
    }

    private fun withPin(then: () -> Unit) {
        KidPinGate.forActivity(activity, prefs).ask("unlock") { granted -> if (granted) then() }
    }

    private fun written() {
        dialog.dismiss()
        onDone()
    }

    // ── Views made here ──────────────────────────────────────────────────────────────────────────────────────────

    private fun pill(text: String, onTap: () -> Unit) = TextView(activity).apply {
        this.text = text
        gravity = android.view.Gravity.CENTER
        setPadding(0, dp(8), 0, dp(8))
        textSize = 15f
        typeface = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.fredoka_bold)
        setTextColor(color(R.color.kidparent_text))
        setBackgroundResource(R.drawable.kidlock_pill)
        isClickable = true
        isFocusable = true
        contentDescription = "Unlock for $text"
        setOnClickListener { onTap() }
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(activity, id)

    private companion object { const val TAG = "KidLock" }
}
