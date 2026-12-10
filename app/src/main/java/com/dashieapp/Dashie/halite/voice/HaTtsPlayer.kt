package com.dashieapp.Dashie.halite.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.dashieapp.Dashie.halite.voice.tts.AecTeedClipPlayer
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * TTS Audio Player for Home Assistant Assist Pipeline
 *
 * Plays TTS audio responses from HA's Assist pipeline.
 * Handles streaming audio from HA's TTS proxy URL.
 *
 * WS-F.0b: when [aecControllerProvider] is set and the cascade AEC wants PCM, the proxy
 * audio is fetched with OkHttp, decoded, and played via the AEC-teed clip player so the
 * canceller gets a render reference (MediaPlayer exposes no PCM — this path was echo-
 * blind). Any failure falls back to the legacy MediaPlayer route below.
 */
class HaTtsPlayer(private val context: Context) {
    companion object {
        private const val TAG = "HaTtsPlayer"
        private val http by lazy {
            LocalHostsTrustingHttpClient.builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }

    private var mediaPlayer: MediaPlayer? = null
    private var isPrepared = false
    private var clipPlayer: AecTeedClipPlayer? = null
    private var fetchCall: Call? = null
    private var generation = 0

    /** Cascade AEC render-reference hookup (WS-F.0b). Null → legacy MediaPlayer only. */
    var aecControllerProvider: (() -> com.dashieapp.Dashie.halite.voice.aec.CascadeAecController?)? = null

    // Callbacks
    var onPlaybackStarted: (() -> Unit)? = null
    var onPlaybackCompleted: (() -> Unit)? = null
    var onPlaybackError: ((error: String) -> Unit)? = null

    /**
     * Play TTS audio from HA
     *
     * @param haBaseUrl Base URL of Home Assistant (e.g., http://192.168.1.100:8123)
     * @param ttsPath TTS proxy path (e.g., /api/tts_proxy/abc123.mp3)
     * @param authToken HA access token for authentication
     */
    fun play(haBaseUrl: String, ttsPath: String, authToken: String) {
        // Build full URL
        val url = if (ttsPath.startsWith("http")) {
            ttsPath
        } else {
            haBaseUrl.trimEnd('/') + ttsPath
        }

        Log.d(TAG, "Playing TTS from: $url")

        // Release any existing player
        release()

        // AEC-teed route: fetch → decode → PcmTtsPlayer with render tee. Fetching with
        // OkHttp is also the chunked-transfer-safe route (HA's proxy sends no
        // Content-Length; see HaTtsEngineDirectClient's device-verified note).
        if (aecControllerProvider?.invoke()?.wantsPcm() == true) {
            fetchDecodePlay(++generation, url, authToken)
            return
        }

        playViaMediaPlayer(url, authToken)
    }

    /** Fetch the proxy audio and play it through the AEC-teed clip player. Any failure
     *  falls back to [playViaMediaPlayer] (today's echo-blind behavior, never silence). */
    private fun fetchDecodePlay(gen: Int, url: String, authToken: String) {
        val req = Request.Builder().url(url).addHeader("Authorization", "Bearer $authToken").get().build()
        fetchCall = http.newCall(req).also { c ->
            c.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (gen != generation) return
                    Log.w(TAG, "AEC-path fetch failed (${e.message}) — falling back to MediaPlayer")
                    playViaMediaPlayer(url, authToken)
                }

                override fun onResponse(call: Call, response: Response) {
                    val bytes = try { response.body?.bytes() } catch (_: Exception) { null }
                    val code = response.code
                    runCatching { response.close() }
                    if (gen != generation) return
                    if (code !in 200..299 || bytes == null || bytes.isEmpty()) {
                        Log.w(TAG, "AEC-path fetch HTTP $code — falling back to MediaPlayer")
                        playViaMediaPlayer(url, authToken)
                        return
                    }
                    val tmp = try {
                        File.createTempFile("dashie_ha_tts_", ".audio", context.cacheDir).apply { writeBytes(bytes) }
                    } catch (e: Exception) {
                        Log.w(TAG, "AEC-path buffer failed (${e.message}) — falling back to MediaPlayer")
                        playViaMediaPlayer(url, authToken)
                        return
                    }
                    val clip = AecTeedClipPlayer(aecControllerProvider)
                    clipPlayer = clip
                    clip.play(
                        tmp, deleteFileWhenDone = true,
                        onStart = {
                            if (gen == generation) {
                                VoiceReplyDiagnostics.haAudioStarted(context, "aec-pcm",
                                    com.dashieapp.Dashie.halite.voice.tts.TtsAudioAttributes.MEDIA_SPEECH)
                                onPlaybackStarted?.invoke()
                            }
                        },
                        onComplete = {
                            if (clipPlayer === clip) clipPlayer = null
                            if (gen == generation) onPlaybackCompleted?.invoke()
                        },
                        onUnplayable = {
                            if (clipPlayer === clip) clipPlayer = null
                            runCatching { tmp.delete() }
                            if (gen != generation) return@play
                            Log.w(TAG, "AEC-path decode failed — falling back to MediaPlayer")
                            playViaMediaPlayer(url, authToken)
                        }
                    )
                }
            })
        }
    }

    private fun playViaMediaPlayer(url: String, authToken: String) {
        try {
            mediaPlayer = MediaPlayer().apply {
                // Shared with the AEC/PCM route — see TtsAudioAttributes for why this is
                // one object and not two. The previous copy here is the one adee56c5 fixed,
                // while the reporter's device took the other route and stayed broken.
                setAudioAttributes(com.dashieapp.Dashie.halite.voice.tts.TtsAudioAttributes.MEDIA_SPEECH)

                // Set data source with auth header
                setDataSource(context, android.net.Uri.parse(url), mapOf("Authorization" to "Bearer $authToken"))

                setOnPreparedListener { mp ->
                    isPrepared = true
                    Log.d(TAG, "TTS prepared, duration=${mp.duration}ms")
                    mp.start()
                    // D-002: which player ran + the live stream state, into the exportable log.
                    VoiceReplyDiagnostics.haAudioStarted(context, "mediaplayer",
                        com.dashieapp.Dashie.halite.voice.tts.TtsAudioAttributes.MEDIA_SPEECH)
                    onPlaybackStarted?.invoke()
                }

                setOnCompletionListener {
                    Log.d(TAG, "TTS playback completed")
                    onPlaybackCompleted?.invoke()
                    release()
                }

                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "TTS playback error: what=$what, extra=$extra")
                    onPlaybackError?.invoke("Playback error: $what")
                    release()
                    true
                }

                // Prepare asynchronously
                prepareAsync()
            }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to set data source: ${e.message}", e)
            onPlaybackError?.invoke("Failed to load audio: ${e.message}")
        } catch (e: IllegalStateException) {
            Log.e(TAG, "MediaPlayer in illegal state: ${e.message}", e)
            onPlaybackError?.invoke("Player error: ${e.message}")
        }
    }

    /**
     * Stop current playback
     */
    fun stop() {
        if (isPrepared) {
            try {
                mediaPlayer?.stop()
                Log.d(TAG, "TTS playback stopped")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Could not stop player: ${e.message}")
            }
        }
        release()
    }

    /**
     * Check if currently playing
     */
    fun isPlaying(): Boolean {
        if (clipPlayer != null) return true
        return try {
            mediaPlayer?.isPlaying ?: false
        } catch (e: IllegalStateException) {
            false
        }
    }

    /**
     * Get current playback position
     *
     * @return Current position in milliseconds, or 0 if not playing
     */
    fun getCurrentPosition(): Int {
        return try {
            if (isPrepared) mediaPlayer?.currentPosition ?: 0 else 0
        } catch (e: IllegalStateException) {
            0
        }
    }

    /**
     * Get total duration
     *
     * @return Duration in milliseconds, or 0 if not prepared
     */
    fun getDuration(): Int {
        return try {
            if (isPrepared) mediaPlayer?.duration ?: 0 else 0
        } catch (e: IllegalStateException) {
            0
        }
    }

    /**
     * Release media player resources
     */
    fun release() {
        generation++                       // invalidate in-flight fetch/decode callbacks
        fetchCall?.cancel(); fetchCall = null
        clipPlayer?.stop(); clipPlayer = null
        try {
            mediaPlayer?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing player: ${e.message}")
        }
        mediaPlayer = null
        isPrepared = false
    }

    // ⚠️ There is deliberately NO setVolume() here (removed 2026-09-05, row 159 / need 151).
    // It existed with ZERO callers from the day it was written, and it read as if this player
    // honoured a volume setting while nothing ever called it — which is part of why the
    // USAGE_ASSISTANT routing bug above went unnoticed until an external tester reported it.
    // Loudness is owned by the MEDIA stream (see the audio attributes above): the user's volume
    // rocker controls it, like every other audio path in this app. A per-player scaling factor
    // would be a second control for one loudness, so if playback is ever too loud the answer is
    // the media volume, not a knob here.
    // Ruled by O in-thread under the 09-03 amendment (NOT John's word — corrected here because
    // the commit that removed this said "John's ruling" and that is not what happened; John
    // vetoes with a word if he disagrees).
}
