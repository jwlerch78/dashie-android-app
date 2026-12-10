package com.dashieapp.Dashie.halite.voice

import android.content.Context
import android.media.AudioManager
import com.dashieapp.Dashie.halite.music.sendspin.VoiceDuckController
import com.dashieapp.Dashie.halite.voice.tts.TtsAudioAttributes
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * What happened to a voice reply, written where a user's exported log can carry it.
 *
 * ## Why this exists (board D-002 / D-044)
 *
 * The exported diagnostics log (Settings → Diagnostics, the `dashie.log` testers attach to
 * GitHub issues) contains only explicit [PersistentLog] calls, and until this file the voice
 * package made **none**. Everything the HA-Assist reply path logged was `Log.d` — logcat only,
 * which a tester without adb cannot capture. So a field report about how a reply sounded could
 * not be answered from the log the tester can send.
 * (`DeviceTtsSpeaker` did write diagnostics; the HA-synthesized path never inherited them.)
 *
 * The questions these lines answer, per turn:
 *  - which lane synthesized the reply (device or HA), and what the response-format setting was;
 *  - whether HA's audio was played or deliberately not played;
 *  - for a played reply: which player ran and the LIVE stream state at the moment it started.
 *    That last one is D-002's discriminator — both players use `USAGE_MEDIA`, so if a reply is
 *    loud while `STREAM_MUSIC` reads 0, the audio is not landing on the media stream.
 *
 * 🔒 **Never log the reply or transcript text.** These logs are attached to public issues.
 * Lengths and setting values only.
 *
 * Everything here is wrapped: a diagnostic must never be the thing that breaks a voice turn.
 */
object VoiceReplyDiagnostics {
    const val TAG = "VOICE_REPLY"

    /**
     * Once per HA-Assist turn, when it is planned.
     *
     * 🔑 **The pipeline fields are here because a failure is unreadable without its configuration**
     * (D-146). `Nerwyn`'s 09-23 upload carried three turns, two of which he says showed an error,
     * and the whole report named **no pipeline, no STT engine and no TTS engine** — so the leading
     * explanation for the failure ("his pipeline has no TTS engine set") was a claim about
     * configuration that the log could not speak to either way. All of this is already in hand at
     * the only call site (`HaVoiceService.planAndStartTurn`); none of it is fetched for logging.
     *
     * `null` caps are printed as `unknown` rather than skipped: the capability cache has a 10 min
     * TTL, so "we did not know what this pipeline could do when we planned the turn" is itself an
     * answer, and one that looks identical to "not logged" if it is omitted.
     */
    fun turnPlanned(
        responseHandling: String,
        deviceSpeaks: Boolean,
        playsHaAudio: Boolean,
        pipelineName: String? = null,
        pipelineHasStt: Boolean? = null,
        pipelineHasTts: Boolean? = null,
        coercedToLocalStt: Boolean = false,
        coercedToLocalTts: Boolean = false,
    ) = safely {
        fun tri(b: Boolean?) = when (b) { true -> "yes"; false -> "no"; null -> "unknown" }
        val coerced = listOfNotNull(
            "stt".takeIf { coercedToLocalStt },
            "tts".takeIf { coercedToLocalTts },
        ).joinToString("+").ifEmpty { "none" }
        PersistentLog.info(
            TAG,
            "turn: responseHandling=$responseHandling ttsBy=${if (deviceSpeaks) "device" else "HA"} " +
                "playHaAudio=$playsHaAudio " +
                "pipeline=${pipelineName?.takeIf { it.isNotBlank() } ?: "unknown"} " +
                "pipelineStt=${tri(pipelineHasStt)} pipelineTts=${tri(pipelineHasTts)} coerced=$coerced"
        )
    }

    /**
     * Coarse cause of a failed turn. **The bucket is the durable part; the raw text is not.**
     *
     * Classified rather than passed through because [turnFailed] receives arbitrary text from HA
     * and this file's rule is that a tester's log goes on a public issue. A bucket is safe to
     * quote, greppable across uploads, and survives HA rewording its own messages — which a
     * substring match in a board row would not.
     */
    enum class FailureKind {
        TTS_NOT_CONFIGURED,
        STT_NOT_CONFIGURED,
        AGENT_ERROR,
        AUTH,
        NO_SPEECH,
        OTHER;
    }

    /**
     * Pure, so it can be pinned by a test rather than re-read out of a log.
     *
     * ⚠️ The two `does not support` shapes are HA's own wording and are matched
     * case-insensitively, exactly as `HaVoiceService:489-497` already matches them to decide what
     * to show the user. If HA rewords them both places go to [OTHER] together — which is why the
     * raw detail is kept alongside the bucket instead of being dropped.
     */
    fun classify(message: String?): FailureKind {
        val m = message.orEmpty()
        return when {
            m.contains("does not support text-to-speech", true) -> FailureKind.TTS_NOT_CONFIGURED
            m.contains("Text-to-Speech configured", true) -> FailureKind.TTS_NOT_CONFIGURED
            m.contains("does not support speech-to-text", true) -> FailureKind.STT_NOT_CONFIGURED
            m.contains("Speech-to-Text configured", true) -> FailureKind.STT_NOT_CONFIGURED
            m.contains("auth", true) || m.contains("unauthorized", true) -> FailureKind.AUTH
            m.contains("didn't understand", true) || m.contains("no text", true) -> FailureKind.NO_SPEECH
            m.contains("agent", true) || m.contains("conversation", true) -> FailureKind.AGENT_ERROR
            else -> FailureKind.OTHER
        }
    }

    /** Longest raw detail written to a log that gets attached to public issues. */
    private const val DETAIL_MAX = 160

    /**
     * A turn failed, and the user was told. **This is the line whose absence is [D-146].**
     *
     * Every error on the HA-Assist path already had text — `HaVoiceService` logged it with
     * `Log.e`/`Log.w` and put it on screen. `Log.*` is logcat, which a tester without adb cannot
     * capture, so a reporter could describe an error we had no record of. `Nerwyn` sent two
     * uploads across three weeks and neither contained a single one.
     *
     * 🔒 The raw text is truncated to [DETAIL_MAX] and carried only beside the bucket. HA's
     * pipeline errors are config-shaped in every case seen so far, but this receives whatever HA
     * sends, so the bound is enforced here rather than assumed upstream.
     *
     * @param stage where in the turn it died — `pipeline`, `plan`, `local-stt`, `playback`, `auth`.
     */
    fun turnFailed(stage: String, message: String?) = safely {
        val kind = classify(message)
        val detail = message.orEmpty().replace('\n', ' ').take(DETAIL_MAX)
        PersistentLog.warn(
            TAG,
            "DROP: turn failed at $stage kind=$kind detail='$detail'"
        )
    }

    /**
     * The planner silently rerouted around a pipeline that cannot do a stage.
     *
     * Not a failure — the turn proceeds — but it is the single highest-value line for D-146's
     * leading hypothesis, and it was being written with `Log.w` where no upload could carry it.
     */
    fun stageCoerced(stage: String, pipelineName: String?, to: String) = safely {
        PersistentLog.warn(
            TAG,
            "DROP: pipeline '${pipelineName?.takeIf { it.isNotBlank() } ?: "unknown"}' " +
                "has no ${stage}_engine — $to"
        )
    }

    /** What the planner decided to do with HA's response. */
    fun replyPresented(action: HaAssistResponsePlanner.Action, responseLength: Int) = safely {
        PersistentLog.info(TAG, "reply: action=${action.javaClass.simpleName} len=$responseLength")
    }

    /** HA's audio arrived and was deliberately not played — the D-044 fix doing its job. */
    fun haAudioNotPlayed() = safely {
        PersistentLog.info(TAG, "HA audio arrived and was NOT played (reading is off for this turn)")
    }

    /** The display setting's value when something reported it. The card itself reads it live. */
    fun displayGateSet(showResponses: Boolean, source: String) = safely {
        PersistentLog.info(TAG, "display gate: showResponses=$showResponses (source=$source)")
    }

    /** The reply card was held back because the Response Format hides it (read at show time). */
    fun cardSuppressed() = safely {
        PersistentLog.info(TAG, "reply card NOT shown — Response Format hides replies")
    }

    /**
     * HA's audio has actually started playing. Sampled at start, not at request: the rocker
     * position that matters is the one while the tester is hearing it.
     *
     * @param route `mediaplayer` or `aec-pcm` — which of HaTtsPlayer's two players ran.
     * @param attrs the attributes object actually handed to that player's builder.
     *
     * 🔴 **`usage=` used to be a HARDCODED LITERAL here** — it printed `usage=MEDIA` whatever the
     * track did, which is the exact field this probe was shipped to an external reporter to
     * measure (trap 28). It now derives from [attrs] via [TtsAudioAttributes.describe], so a
     * change to the policy moves the log with it. `duck=` is here because Dashie and Music
     * Assistant run a two-way STREAM_MUSIC sync, so the rocker position alone does not say who
     * last wrote that stream.
     */
    fun haAudioStarted(
        context: Context,
        route: String,
        attrs: android.media.AudioAttributes?
    ) = safely {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am == null) {
            PersistentLog.info(
                TAG,
                "HA audio start: route=$route ${TtsAudioAttributes.describe(attrs)} (no AudioManager)")
            return@safely
        }
        fun s(stream: Int): String = runCatching {
            val muted = runCatching { am.isStreamMute(stream) }.getOrDefault(false)
            "${am.getStreamVolume(stream)}/${am.getStreamMaxVolume(stream)}" + if (muted) "(muted)" else ""
        }.getOrDefault("?")
        PersistentLog.info(
            TAG,
            "HA audio start: route=$route ${TtsAudioAttributes.describe(attrs)} " +
                "duck=${VoiceDuckController.active} audioMode=${am.mode} musicActive=${am.isMusicActive} " +
                "streams music=${s(AudioManager.STREAM_MUSIC)} voiceCall=${s(AudioManager.STREAM_VOICE_CALL)} " +
                "ring=${s(AudioManager.STREAM_RING)} notification=${s(AudioManager.STREAM_NOTIFICATION)} " +
                "alarm=${s(AudioManager.STREAM_ALARM)} system=${s(AudioManager.STREAM_SYSTEM)}"
        )
    }

    private inline fun safely(block: () -> Unit) {
        try { block() } catch (_: Throwable) { /* diagnostics must never break a turn */ }
    }
}
