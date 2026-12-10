package com.dashieapp.Dashie.webview.delegates

import android.app.Activity
import android.content.Context
import com.dashieapp.Dashie.devicecontrols.DeviceControlsCoordinator
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.kidcontrols.KidDeviceControlsSheet

/**
 * `DashieNative.openKidControls()` (contracts row 217): the My stuff tile's "Brightness & volume" (John 10-15). Opens
 * [KidDeviceControlsSheet] over the dashboard, on the same [DeviceControlsCoordinator] the sidebar's sliders drive.
 */
class JsBridgeKidControlsDelegate(private val context: Context, private val deviceControls: DeviceControlsCoordinator) {

    fun openKidControls() {
        val activity = context as? Activity ?: run {
            PersistentLog.warn(TAG, "DROP: KIDCONTROLS open - the bridge has no activity")
            return
        }
        activity.runOnUiThread { KidDeviceControlsSheet(activity, controls()).show() }
    }

    private fun controls() = object : KidDeviceControlsSheet.Controls {
        override fun brightnessPercent() = deviceControls.getBrightnessPercent()
        override fun setBrightnessPercent(percent: Int) = deviceControls.brightnessManager.setBrightnessPercent(percent)
        override fun canWriteBrightness() = deviceControls.brightnessManager.canWriteSettings()
        override fun volume() = deviceControls.getVolume()
        override fun setVolume(level: Int) = deviceControls.setVolume(level)
    }

    private companion object { const val TAG = "KidControls" }
}
