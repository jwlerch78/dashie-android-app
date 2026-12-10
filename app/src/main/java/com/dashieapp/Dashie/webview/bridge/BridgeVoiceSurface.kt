package com.dashieapp.Dashie.webview.bridge

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.devicecontrols.DeviceControlsCoordinator
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.rtsp.RtspPlayerManager
import com.dashieapp.Dashie.voice.VoiceAssistantCoordinator
import com.dashieapp.Dashie.webview.delegates.JsBridgeDeviceDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeHaDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeAuthStateDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeLayoutDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeReauthDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeMusicDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgePerformanceDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeSettingsDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeSettingsDataDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeTimerDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeVoiceDelegate
import com.dashieapp.Dashie.webview.DashieJSBridge
import com.dashieapp.Dashie.webview.DashieJSBridge.*

/**
 * Voice: overlay, TTS, STT, wake word, AGC, cloud STT, wake-word samples, voice/AI settings, mic mute, MWW debug.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeVoiceSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : DashieJSBridgeBase(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // Kid tablet "Talk to a friend" — mic + one-utterance capture with NO voice pipeline
    // ============================================

    private val kidFriendDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeKidFriendDelegate(context, webView, halitePrefs)
    }

    /** "granted" | "ask" | "blocked". */
    @JavascriptInterface
    fun kidFriendMicState(): String = kidFriendDelegate.micState()

    @JavascriptInterface
    fun requestKidFriendMic() = kidFriendDelegate.requestMic()

    /** Result: window 'kid-friend-transcript' {text} or 'kid-friend-capture-error' {error}. */
    @JavascriptInterface
    fun startKidFriendCapture(maxSeconds: Int) = kidFriendDelegate.startCapture(maxSeconds)

    @JavascriptInterface
    fun cancelKidFriendCapture() = kidFriendDelegate.cancelCapture()

    // ============================================
    // Household PIN + the kid tablet's grown-up gate (B1, KS) — JsBridgeKidPinDelegate
    // ============================================

    private val kidPinDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeKidPinDelegate(context, webView, halitePrefs)
    }

    /** Kotlin-only (NOT a @JavascriptInterface): the Parents page's "Add/Edit Tasks & Rewards" asks the Kids page for its
     *  phone QR sheet (KidTabletParentSettings, TASKS_REWARDS_PHONE_QR). */
    fun showKidParentPhoneQr(target: String) = kidPinDelegate.showKidParentPhoneQr(target)

    /** Kotlin-only (NOT a @JavascriptInterface): the Parents page's Privacy policy / Terms of service (D-492) ask the Kids
     *  page to open that page (KidTabletParentSettings, PRIVACY_WEB / TERMS_WEB). A page could otherwise open it as if a parent had asked. */
    fun showKidParentLegal(doc: String, pass: String? = null) = kidPinDelegate.showKidParentLegal(doc, pass)

    /** SETTINGS_KEY_MAP.family.householdPin (JSON record, "" = no PIN). */
    @JavascriptInterface
    fun setHouseholdPin(json: String) = kidPinDelegate.setHouseholdPin(json)

    /** D-307: the page speaks the household PIN tri-state (HouseholdPinProtocol). Additive, one-way; old pages never call it. */
    @JavascriptInterface
    fun householdPinProtocol(version: Int) = kidPinDelegate.householdPinProtocol(version)

    /** Result: window 'kid-pin-result' {requestId, granted}. */
    @JavascriptInterface
    fun requestKidPin(requestId: String, reason: String) = kidPinDelegate.requestKidPin(requestId, reason)

    /** D-441 / B10: the only way out of Dashie Kids (parent PIN every time). Result: window 'kid-open-external-result'. */
    @JavascriptInterface
    fun openExternal(requestId: String, url: String) = kidPinDelegate.openExternal(requestId, url)

    /** The kid lock sheet (Unlock for… behind the PIN / Lock again now): the kid chip's tap. Same sheet as Control Center. */
    @JavascriptInterface
    fun showKidLockSheet() = kidPinDelegate.showKidLockSheet()

    // ============================================
    // Voice Overlay Bridge Methods (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun onVoiceResponse(requestId: String, jsonResponse: String) = voiceDelegate.onVoiceResponse(requestId, jsonResponse)

    @JavascriptInterface
    fun onVoiceError(requestId: String, error: String) = voiceDelegate.onVoiceError(requestId, error)

    @JavascriptInterface
    fun onVoiceProgress(status: String) = voiceDelegate.onVoiceProgress(status)

    /** Play the configured confirmation tone+volume; returns false if set to "Disabled". */
    @JavascriptInterface
    fun playConfirmationTone(): Boolean = voiceDelegate.playConfirmationTone()

    @JavascriptInterface
    fun onTtsSpeechEnd() = voiceDelegate.onTtsSpeechEnd()

    /** Device-fulfilled weather: return the latest on-device reading (honoring the
     *  HA↔Open-Meteo toggle) as normalized JSON for the JS voice weather tool. */
    @JavascriptInterface
    fun getVoiceWeather(query: String): String = voiceDelegate.getVoiceWeather(query)

    // ============================================
    // TTS Methods (delegated to voiceDelegate)
    // ============================================

    // Cascade conversation overlay (Dialog mode) — JS loop drives Live's overlay (§2).
    @JavascriptInterface
    fun startConversationOverlay() = voiceDelegate.startConversationOverlay()

    @JavascriptInterface
    fun setConversationListening(listening: Boolean) = voiceDelegate.setConversationListening(listening)

    @JavascriptInterface
    fun conversationTranscript(speaker: String, text: String) = voiceDelegate.conversationTranscript(speaker, text)

    @JavascriptInterface
    fun conversationCard(cardJson: String) = voiceDelegate.conversationCard(cardJson)

    @JavascriptInterface
    fun endConversationOverlay(leaveResponseUp: Boolean) = voiceDelegate.endConversationOverlay(leaveResponseUp)

    @JavascriptInterface
    fun speak(text: String) = voiceDelegate.speak(text)

    @JavascriptInterface
    fun speakWithParams(text: String, rate: Float, pitch: Float) = voiceDelegate.speakWithParams(text, rate, pitch)

    @JavascriptInterface
    fun stopSpeaking() = voiceDelegate.stopSpeaking()

    @JavascriptInterface
    fun isSpeaking(): Boolean = voiceDelegate.isSpeaking()

    @JavascriptInterface
    fun scheduleReminder(notifyText: String, delaySeconds: Int, vernacular: String) =
        scheduleDelegate.scheduleReminder(notifyText, delaySeconds, vernacular)

    @JavascriptInterface
    fun cancelReminder(id: String) = scheduleDelegate.cancelReminder(id)

    @JavascriptInterface
    fun updateReminder(id: String, notifyText: String, fireAtEpochMs: String, vernacular: String) =
        scheduleDelegate.updateReminder(id, notifyText, fireAtEpochMs, vernacular)

    @JavascriptInterface
    fun createConditionAlert(entityPhrase: String, op: String, value: Double) =
        scheduleDelegate.createConditionAlert(entityPhrase, op, value)

    /** A scheduled HA command (kind='command') ran directly — show its confirmation
     *  in the HA-branded scheduled-action card. Parked until the user isn't mid-conversation
     *  (the command itself already ran on time — only the card waits). */
    @JavascriptInterface
    fun showScheduledHaCard(message: String) =
        com.dashieapp.Dashie.halite.schedule.ScheduleActionDirective.showScheduledHaCard(message)

    /** A scheduled HA command FAILED — small dismissible corner card, not the success modal.
     *  New method: JS feature-detects it and falls back to showScheduledHaCard on old APKs. */
    @JavascriptInterface
    fun showScheduledHaError(message: String) =
        com.dashieapp.Dashie.halite.schedule.ScheduleActionDirective.showScheduledHaError(message)

    /** The device's scheduled-action store as a JSON array — the DEVICE's truth, read by
     *  reminder-sync's mirror repair pass so a lost upsert (network blip) can be healed.
     *  New method: JS feature-detects it, so an old APK simply skips the repair. */
    @JavascriptInterface
    fun getScheduledActions(): String =
        com.dashieapp.Dashie.halite.schedule.ScheduleActionDirective.allActionsJson()

    @JavascriptInterface
    fun startVoiceEnrollment(membersJson: String) =
        speakerIdDelegate.startVoiceEnrollment(membersJson)

    @JavascriptInterface
    fun isSpeakerIdAvailable(): Boolean = speakerIdDelegate.isSpeakerIdAvailable()

    // ============================================
    // Speech Recognition Methods (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun startListening() = voiceDelegate.startListening()

    @JavascriptInterface
    fun stopListening() = voiceDelegate.stopListening()

    @JavascriptInterface
    fun cancelListening() = voiceDelegate.cancelListening()

    @JavascriptInterface
    fun isListening(): Boolean = voiceDelegate.isListening()

    // ============================================
    // Wake Word Detection Methods (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun startWakeWordDetection() = voiceDelegate.startWakeWordDetection()

    @JavascriptInterface
    fun stopWakeWordDetection() = voiceDelegate.stopWakeWordDetection()

    @JavascriptInterface
    fun isWakeWordActive(): Boolean = voiceDelegate.isWakeWordActive()

    @JavascriptInterface
    fun setWakeWordConfig(autoRecord: Boolean, duration: Int) = voiceDelegate.setWakeWordConfig(autoRecord, duration)

    @JavascriptInterface
    fun getWakeWordConfig(): String = voiceDelegate.getWakeWordConfig()

    // D5: the device's actual wake-word model id (WakeWordModelManager). JS reports it
    // up in getCurrentDeviceSettings so the console reflects the real per-device value.
    @JavascriptInterface
    fun getActiveWakeWord(): String = voiceDelegate.getActiveWakeWord()

    // Kiosk voice-controllable entity source (dashboard | assist) → the kiosk overlay's
    // buildHaVoiceContext honors the account's pick instead of always using the exposed list
    // (webapp/kiosk divergence fix, 20260717). "" → kiosk defaults to 'assist'.
    @JavascriptInterface
    fun getVoiceEntitySource(): String = voiceDelegate.getVoiceEntitySource()

    // WS-G §13.2: JSON array of the wake-word model ids this APK bundles — JS
    // feature-detects it to gate applying the account-default wake word.
    @JavascriptInterface
    fun getAvailableWakeWords(): String = voiceDelegate.getAvailableWakeWords()

    @JavascriptInterface
    fun changeWakeWord(modelName: String, threshold: Float) = voiceDelegate.changeWakeWord(modelName, threshold)

    @JavascriptInterface
    fun setWakeWordThreshold(threshold: Float) = voiceDelegate.setWakeWordThreshold(threshold)

    @JavascriptInterface
    fun getWakeWordThreshold(): Float = voiceDelegate.getWakeWordThreshold()

    // ============================================
    // AGC (Automatic Gain Control) Methods (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun setAGCGain(gain: Float) = voiceDelegate.setAGCGain(gain)

    @JavascriptInterface
    fun getAGCGain(): Float = voiceDelegate.getAGCGain()

    @JavascriptInterface
    fun startMicrophoneCalibration(durationSeconds: Int) =
        voiceDelegate.startMicrophoneCalibrationWithCallback(durationSeconds)

    // ============================================
    // Cloud STT Methods (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun startCloudSTTCapture(durationSeconds: Int, silenceThresholdSeconds: Float) =
        voiceDelegate.startCloudSTTCapture(durationSeconds, silenceThresholdSeconds)

    @JavascriptInterface
    fun stopCloudSTTCapture() = voiceDelegate.stopCloudSTTCapture()

    @JavascriptInterface
    fun setStreamingSTT(enabled: Boolean) = voiceDelegate.setStreamingSTT(enabled)

    @JavascriptInterface
    fun isStreamingSTT(): Boolean = voiceDelegate.isStreamingSTT()

    @JavascriptInterface
    fun setSilenceThreshold(silenceMs: Int) = voiceDelegate.setSilenceThreshold(silenceMs)

    @JavascriptInterface
    fun getSilenceThreshold(): Int = voiceDelegate.getSilenceThreshold()

    @JavascriptInterface
    fun startManualRecording(maxDurationSeconds: Int, silenceThresholdSeconds: Float) =
        voiceDelegate.startManualRecording(maxDurationSeconds, silenceThresholdSeconds)

    // ============================================
    // Wake Word Sample Recording (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun recordWakeWordSample() = voiceDelegate.recordWakeWordSample()

    @JavascriptInterface
    fun getWakeWordSampleStats(): String = voiceDelegate.getWakeWordSampleStats()

    @JavascriptInterface
    fun clearWakeWordSamples(): String = voiceDelegate.clearWakeWordSamples()

    @JavascriptInterface
    fun exportWakeWordSamplesADB(): String = voiceDelegate.exportWakeWordSamplesADB()

    @JavascriptInterface
    fun getWakeWordSampleFileList(): String = voiceDelegate.getWakeWordSampleFileList()

    @JavascriptInterface
    fun getWakeWordSampleFileData(filename: String): String = voiceDelegate.getWakeWordSampleFileData(filename)

    @JavascriptInterface
    fun getDeviceId(): String = deviceDelegate.getDeviceId()

    // ============================================
    // Live Wake Word Sample Collection (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun setLiveSampleCollectionEnabled(enabled: Boolean) = voiceDelegate.setLiveSampleCollectionEnabled(enabled)

    @JavascriptInterface
    fun isLiveSampleCollectionEnabled(): Boolean = voiceDelegate.isLiveSampleCollectionEnabled()

    @JavascriptInterface
    fun getLiveSampleCollectionStats(): String = voiceDelegate.getLiveSampleCollectionStats()

    // ============================================
    // Voice & AI Settings (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun getVoiceSettings(): String = voiceDelegate.getVoiceSettings()

    // Category readbacks for the native-settings-changed listener branches
    // (Phase 4.1 unification — voice/aiVoice/developer now round-trip live).
    @JavascriptInterface
    fun getVoiceDeviceSettings(): String = voiceDelegate.getVoiceDeviceSettings()

    /** ROW 68: the three per-device override leaves for the `voice` category readback.
     *  Separate from getVoiceDeviceSettings by design — see the delegate's KDoc. */
    @JavascriptInterface
    fun getVoiceOverrideLeaves(): String = voiceDelegate.getVoiceOverrideLeaves()

    /** ROW 68: the per-device VOICE CAPABILITY record for upload to `user_devices`.
     *  `""` = no voice controller yet (ask again later; never upload it). */
    @JavascriptInterface
    fun getVoiceCapabilities(): String = voiceDelegate.getVoiceCapabilities()

    /** Unification capability flag (VH, 2026-10-03; JS_KOTLIN_CONTRACTS row 177): true = this APK's
     *  native AI lane can own an Android full-mode brain turn the JS router hands off with
     *  `ai_lane` in SINGLE agent mode (one-shot, followupOnly) — the same lane kiosk and dialog/live
     *  already use. Old APKs lack the method, so `typeof DashieNative.supportsNativeBrainLane ===
     *  'function'` is the whole feature-detect; JS keeps its own brain lane there. A separate method,
     *  not a field in getVoiceCapabilities: the bridge + dex gates see method names only. */
    @JavascriptInterface
    fun supportsNativeBrainLane(): Boolean = true

    @JavascriptInterface
    fun getAiVoiceSettings(): String = voiceDelegate.getAiVoiceSettings()

    @JavascriptInterface
    fun getDeveloperSettings(): String = voiceDelegate.getDeveloperSettings()

    /**
     * Voice pipeline cloud-restore: applyDeviceSettings on the JS side calls
     * this with the user_devices.voice blob to repopulate Kotlin VoicePreferences
     * after a storage wipe. Pair to the ACTION_VOICE_SETTINGS_CHANGED → JS
     * saveDeviceSettings('voice', ...) push that fires when Kotlin-originated
     * changes happen — closes the round-trip.
     */
    @JavascriptInterface
    fun setVoiceSettings(json: String) = voiceDelegate.setVoiceSettings(json)

    /**
     * aiVoice cloud-restore — paired with ACTION_AI_VOICE_SETTINGS_CHANGED.
     * Lets a wiped device restore personality + voiceKey from user_devices.aiVoice.
     */
    @JavascriptInterface
    fun setAiVoiceSettings(json: String) = voiceDelegate.setAiVoiceSettings(json)

    /**
     * CR2/CR4 credit state from the JS brain path — voice-command-router pushes the turn's
     * `metadata.credit` snapshot (+ degraded flag) here so the native cache/wake-time gate
     * stays fresh on logged-in tablets too. Writes the static CreditStateHolder directly
     * (recreation-safe — no per-instance callback to rewire nightly).
     */
    @JavascriptInterface
    fun onVoiceCreditState(json: String) = voiceDelegate.onVoiceCreditState(json)

    @JavascriptInterface
    fun isVoiceEnabled(): Boolean = voiceDelegate.isVoiceEnabled()

    @JavascriptInterface
    fun toggleVoiceEnabled() = voiceDelegate.toggleVoiceEnabled()

    @JavascriptInterface
    fun getActiveWakeWordModel(): String = voiceDelegate.getActiveWakeWordModel()

    @JavascriptInterface
    fun listAvailableWakeWordModels(): String = voiceDelegate.listAvailableWakeWordModels()

    @JavascriptInterface
    fun downloadWakeWordModel(version: String) = voiceDelegate.downloadWakeWordModel(version)

    // Voice License (delegated to voiceDelegate)

    @JavascriptInterface
    fun showVoicePurchaseDialog() = voiceDelegate.showVoicePurchaseDialog()


    // ============================================
    // Voice & AI Settings (Direct Setters - delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun setVoicePipelineMode(mode: String) = voiceDelegate.setVoicePipelineMode(mode)

    @JavascriptInterface
    fun setResponseHandling(mode: String) = voiceDelegate.setResponseHandling(mode)
    // ============================================
    // HA Pipeline Settings (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun getHaPipelineInfo(): String = voiceDelegate.getHaPipelineInfo()

    @JavascriptInterface
    fun showHaPipelinePicker() = voiceDelegate.showHaPipelinePicker()

    // ============================================
    // Microphone Mute (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun setMicMuted(muted: Boolean) = voiceDelegate.setMicMuted(muted)

    @JavascriptInterface
    fun isMicMuted(): Boolean = voiceDelegate.isMicMuted()

    // FB28: show a voice-feedback toast through the native card (see VoiceCallbacks).
    // detail is optional (empty string when the caller has no subline).
    @JavascriptInterface
    fun showVoiceNotice(message: String, detail: String) = voiceDelegate.showVoiceNotice(message, detail)

    /** JS HA action handler → native HA confirmation card (over the overlay). */
    @JavascriptInterface
    fun showHaCommandResult(message: String, command: String) = voiceDelegate.showHaCommandResult(message, command)

    // ============================================
    // Sample Collection (delegated to voiceDelegate)
    // ============================================

    @JavascriptInterface
    fun setSampleCollectionEnabled(enabled: Boolean) = voiceDelegate.setSampleCollectionEnabled(enabled)

    @JavascriptInterface
    fun isSampleCollectionEnabled(): Boolean = voiceDelegate.isSampleCollectionEnabled()

    // ============================================
    // Debug: MWW WAV File Test
    // ============================================

    @JavascriptInterface
    fun testMwwWav(filename: String) {
        // If filename is a full path, use as-is. Otherwise look in app's filesDir.
        val wavPath = if (filename.startsWith("/")) filename
            else java.io.File(context.filesDir, filename).absolutePath
        android.util.Log.i("DashieJSBridge", "testMwwWav: resolved=$wavPath exists=${java.io.File(wavPath).exists()}")
        Thread {
            com.dashieapp.Dashie.wakeword.microwakeword.MicroWakeWordWavTest.processWavFile(
                context, wavPath
            )
        }.start()
    }
}
