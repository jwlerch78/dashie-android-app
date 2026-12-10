package com.dashieapp.Dashie.webview.callbacks

import android.util.Log
import com.dashieapp.Dashie.halite.voice.HaliteVoiceController
import com.dashieapp.Dashie.webview.DashieJSBridge

class JsBridgeVoiceCallbacks(
    private val voiceControllerProvider: () -> HaliteVoiceController?
) : DashieJSBridge.VoiceCallbacks {

    override fun onVoicePipelineModeChanged() {
        Log.i("DashieJSBridge", "🎤 Voice pipeline mode changed - reinitializing voice")
        voiceControllerProvider()?.reinitialize()
    }

    override fun onResponseHandlingChanged(showResponses: Boolean) {
        Log.i("DashieJSBridge", "🔊 Response handling changed - showResponses=$showResponses")
        voiceControllerProvider()?.setShowResponses(showResponses)
    }

    override fun onMicMutedChanged(muted: Boolean) {
        voiceControllerProvider()?.setMicMuted(muted)
    }

    override fun onSampleCollectionChanged(enabled: Boolean) {
        voiceControllerProvider()?.setSampleCollectionEnabled(enabled)
    }

    override fun onRequestMicrophonePermission() {
        voiceControllerProvider()?.checkPermissionAndInit()
    }

    override fun onShowVoiceNotice(message: String, detail: String) {
        voiceControllerProvider()?.showVoiceNotice(message, detail)
    }

    override fun onShowHaCommandResult(message: String, command: String) {
        voiceControllerProvider()?.showHaCommandResult(message, command)
    }

    /**
     * ROW 68 — the SAME record `?cmd=voiceEngines` publishes, over the bridge, so the device's own
     * JS can write it to `user_devices`. Built by the controller and serialised by the record's own
     * `toJson()`: one producer, one wire shape. Hand-building the JSON here would be a fourth
     * representation of the device's voice capability and would drift from the endpoint's.
     */
    override fun getVoiceCapabilities(): String {
        val report = voiceControllerProvider()?.voiceCapabilityForApi() ?: return ""
        return with(com.dashieapp.Dashie.halite.voice.VoiceCapabilityReport) { report.toJson() }.toString()
    }
}
