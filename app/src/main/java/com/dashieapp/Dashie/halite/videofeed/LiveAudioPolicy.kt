package com.dashieapp.Dashie.halite.videofeed

/**
 * Whether a camera card's audio is heard, and whether the user is offered a way to stop it.
 *
 * ## Why this is a policy object and not four `if`s at the call sites
 *
 * Before the "Play camera audio on open" setting (an HA user's request, 2026-09-20: cameras should
 * open with sound, as Fully Kiosk's autoplay audio does) a live feed was unconditionally silent —
 * the player volume was `0f` unless the card was in Frigate PLAYBACK mode. Turning that into a
 * setting means the volume gate and the mute chrome have to agree about two things at once: whether
 * this card can carry audio at all, and whether the user has muted it. If they disagree, either the
 * card plays audio with no visible way to stop it, or it shows a mute button that mutes nothing.
 *
 * ## 🔴 The setting is the STARTING state, not a live gate (John, 2026-09-23)
 *
 * `audioOnOpen` appears in exactly one place here — [initialMuted]. It decides how a card OPENS and
 * nothing else. Once a card is open, [volumeFor] and [showsLiveMuteControl] answer only to
 * `playerMuted`, so the button is on every audio-capable live card and always does what its icon
 * says.
 *
 * **It used to be a second gate inside [volumeFor], and that is exactly why the button had to be
 * hidden when the setting was off**: with the gate in place an unmute tap flipped the icon and
 * produced silence. John asked for the button to be present-but-muted instead, so the gate had to
 * go — the two changes are one change, and splitting them reintroduces the lying button.
 *
 * ⚠️ **What the gate was protecting, now handled explicitly.** `FrigatePlaybackController` unmutes
 * on entry to playback, and the gate is what stopped that unmute leaking back onto the LIVE card
 * for a household that never asked for live audio. `VideoFeedCard.exitPlaybackMode()` now re-applies
 * [initialMuted] on the way out. **If that call is ever removed, leaving playback will silently make
 * live cameras audible** — it is load-bearing, not tidying.
 *
 * 🔴 **Two properties here remain load-bearing and easy to "simplify" away:**
 *  - **Strip cards are always silent.** A non-focal card has its audio TRACK disabled to stop it
 *    drifting behind live (`VideoFeedCard.startRtspStream`), so a strip of six cameras cannot
 *    become six audio sources. [volumeFor] returns 0 for them, and [showsLiveMuteControl] gives
 *    them no button.
 *  - **PLAYBACK is unchanged by the setting.** Recorded clips have always been audible via their
 *    own always-visible mute button (`FrigatePlaybackController` unmutes on entry), which is wired
 *    separately and is not this decision.
 *
 * MJPEG cameras carry no audio at all; callers pass `hasAudioTrack = false` for them.
 */
object LiveAudioPolicy {

    /**
     * The card's mute state when it is built — **the only thing the setting decides.**
     *
     * With the setting on, a card opens unmuted — that is what "play camera audio on open" means,
     * and it applies to a card the household opened by hand AND to one a motion rule popped up
     * (John, 2026-09-20, chosen knowingly for the baby-monitor case; the pop-up path is
     * device-proven 2026-09-23).
     */
    fun initialMuted(audioOnOpen: Boolean): Boolean = !audioOnOpen

    /**
     * The ExoPlayer volume for this card, 0f or 1f. System volume gates actual output separately.
     *
     * @param isFocal the large/opened card. Strip cards are muted AND have no audio track.
     * @param hasAudioTrack RTSP; MJPEG has no audio.
     * @param isPlayback Frigate recorded playback, which the setting has never governed.
     * @param playerMuted the user's mute toggle for this card — the sole authority once open.
     */
    fun volumeFor(
        isFocal: Boolean,
        hasAudioTrack: Boolean,
        isPlayback: Boolean,
        playerMuted: Boolean
    ): Float {
        if (!isFocal || !hasAudioTrack) return 0f
        // LIVE and PLAYBACK answer the same way: the user's own toggle decides.
        return if (playerMuted) 0f else 1f
    }

    /**
     * Whether the LIVE card shows a mute button.
     *
     * Wherever audio is POSSIBLE, not merely where it is currently playing — a card that opened
     * muted still offers the control so the user can turn sound on for this camera (John,
     * 2026-09-23). A mute control on a card that can never carry audio is noise, so strip cards and
     * MJPEG still get none. Playback's own button is wired separately and is not this decision.
     */
    fun showsLiveMuteControl(
        isFocal: Boolean,
        hasAudioTrack: Boolean,
        isPlayback: Boolean
    ): Boolean = isFocal && hasAudioTrack && !isPlayback
}
