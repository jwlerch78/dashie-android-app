package com.dashieapp.Dashie.halite.voice.tts

import android.content.Context

/**
 * Native Gemini TTS on Dashie credits. Thin vendor binding over [CloudTtsClient], like
 * [InworldTtsClient]: the gemini-tts edge fn speaks the inworld-tts streaming contract
 * (raw pcm_24000), so all playback/AEC/402/generation logic is shared. Selected by
 * `voice.ttsProvider = gemini` ([com.dashieapp.Dashie.halite.voice.TtsRoutePlan.Engine.GEMINI]).
 */
class GeminiTtsClient(context: Context) : CloudTtsClient(context, TtsVendor.GEMINI)
