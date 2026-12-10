package com.dashieapp.Dashie.halite.kidcontrols

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The kid's Brightness & volume screen (John 10-15: "a settings screen that the kid can also access that includes a
 * brightness and volume control on the screen"; NOT on the Parents page, "we don't need the brightness and volume here
 * if we leave it open for kid"). Opened from the My stuff tile through `DashieNative.openKidControls()` (contracts row
 * 217), with no PIN: it changes only what the sidebar's own sliders change.
 *
 * Both sliders drive the SAME calls as the sidebar popouts (BrightnessPopout / VolumePopout through
 * SidebarDeviceControlCallbacks → DeviceControlsCoordinator), on the same 0-10 scale, through [Controls]; nothing about
 * brightness or volume is decided here. Without "Modify system settings" the brightness row says a grown-up must allow
 * it (a kid cannot grant it), and logs a DROP once.
 *
 * Markers: `KIDCONTROLS: opened brightness=<0-10>|blocked volume=<0-10>`, `KIDCONTROLS: brightness -> n`,
 * `KIDCONTROLS: volume -> n`, `DROP: KIDCONTROLS brightness not writable …`.
 */
class KidDeviceControlsSheet(private val activity: Activity, private val controls: Controls) {

    /** The device's own controls (DeviceControlsCoordinator), on the sidebar popouts' scales. */
    interface Controls {
        /** 0-100. */
        fun brightnessPercent(): Int
        fun setBrightnessPercent(percent: Int)
        fun canWriteBrightness(): Boolean
        /** 0-10. */
        fun volume(): Int
        fun setVolume(level: Int)
    }

    fun show() {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_kid_device_controls, null)
        val dialog = AlertDialog.Builder(activity).setView(view).create()
        val canBright = controls.canWriteBrightness()
        val bright = step(controls.brightnessPercent())
        val volume = controls.volume().coerceIn(0, MAX)
        PersistentLog.info(TAG, "KIDCONTROLS: opened brightness=${if (canBright) bright else "blocked"} volume=$volume")

        bind(view, R.id.kidctlBrightSlider, R.id.kidctlBrightMinus, R.id.kidctlBrightPlus, R.id.kidctlBrightValue, bright, canBright) {
            controls.setBrightnessPercent(it * 10)
            PersistentLog.info(TAG, "KIDCONTROLS: brightness -> $it")
        }
        if (!canBright) {
            PersistentLog.warn(TAG, "DROP: KIDCONTROLS brightness not writable (no Modify system settings) - the row is shown off")
            view.findViewById<TextView>(R.id.kidctlBrightNote).apply { text = BLOCKED_NOTE; visibility = View.VISIBLE }
        }
        bind(view, R.id.kidctlVolumeSlider, R.id.kidctlVolumeMinus, R.id.kidctlVolumePlus, R.id.kidctlVolumeValue, volume, true) {
            controls.setVolume(it)
            PersistentLog.info(TAG, "KIDCONTROLS: volume -> $it")
        }
        view.findViewById<View>(R.id.kidctlDone).setOnClickListener { dialog.dismiss() }
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout(minOf((560 * dm.density).toInt(), dm.widthPixels - (32 * dm.density).toInt()), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun bind(view: View, sliderId: Int, minusId: Int, plusId: Int, valueId: Int, start: Int, enabled: Boolean, apply: (Int) -> Unit) {
        val slider = view.findViewById<SeekBar>(sliderId)
        val value = view.findViewById<TextView>(valueId)
        val minus = view.findViewById<View>(minusId)
        val plus = view.findViewById<View>(plusId)
        slider.progress = start
        value.text = start.toString()
        listOf(slider, minus, plus).forEach { it.isEnabled = enabled; it.alpha = if (enabled) 1f else 0.4f }
        if (!enabled) return
        fun set(n: Int) { val v = n.coerceIn(0, MAX); slider.progress = v; value.text = v.toString(); apply(v) }
        // Like the popouts: the value follows the finger, the device changes when the finger lifts.
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) value.text = p.toString() }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { s?.let { apply(it.progress) } }
        })
        minus.setOnClickListener { set(slider.progress - 1) }
        plus.setOnClickListener { set(slider.progress + 1) }
    }

    companion object {
        private const val TAG = "KidControls"
        const val MAX = 10
        const val BLOCKED_NOTE = "A grown-up needs to allow Dashie to change brightness in the Control Center first."

        /** 0-100 percent → the popouts' 0-10 step (BrightnessPopout.bindTablet's own conversion). */
        fun step(percent: Int): Int = (percent / 10).coerceIn(0, MAX)
    }
}
