package com.dashieapp.Dashie.halite.videofeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Camera Audio on Open" (HA user request, 2026-09-20): a focal camera may open with its sound
 * playing instead of silent. Before it, a live feed was unconditionally silent.
 *
 * The legs that matter are the ones that keep the setting from reaching where it must not: the
 * strip, MJPEG cameras, and Frigate playback.
 */
class LiveAudioPolicyTest {

    // ── The setting ─────────────────────────────────────────────────────────

    @Test
    fun `the setting decides how a card OPENS and nothing after that`() {
        // CHANGED 2026-09-23 (John): audioOnOpen used to be a second gate inside volumeFor, which
        // is why the mute button had to be hidden when the setting was off — with the gate in
        // place, an unmute tap flipped the icon and produced silence. The button is now always
        // shown, so the gate had to go; `playerMuted` is the sole authority once a card is open.
        assertEquals("an unmuted live card is audible whatever the setting said", 1f, live(muted = false))
        assertEquals("a muted live card is silent whatever the setting said", 0f, live(muted = true))
    }

    @Test
    fun `a camera opens unmuted only with the setting on`() {
        assertTrue("default stays today's silence", LiveAudioPolicy.initialMuted(audioOnOpen = false))
        assertFalse("audio on open means it opens unmuted", LiveAudioPolicy.initialMuted(audioOnOpen = true))
    }

    @Test
    fun `muting a live camera silences it`() {
        assertEquals(0f, live(muted = true))
    }

    // ── Where the setting must NOT reach ────────────────────────────────────

    @Test
    fun `a STRIP card stays silent even with audio on open`() {
        // O's leg, and the property most likely to be "simplified" away: a strip of six cameras
        // must never become six audio sources. Its audio track is disabled for latency anyway.
        assertEquals(0f, LiveAudioPolicy.volumeFor(
            isFocal = false, hasAudioTrack = true, isPlayback = false, playerMuted = false))
        assertFalse(LiveAudioPolicy.showsLiveMuteControl(
            isFocal = false, hasAudioTrack = true, isPlayback = false))
    }

    @Test
    fun `an MJPEG camera has no audio to play`() {
        assertEquals(0f, LiveAudioPolicy.volumeFor(
            isFocal = true, hasAudioTrack = false, isPlayback = false, playerMuted = false))
        assertFalse(LiveAudioPolicy.showsLiveMuteControl(
            isFocal = true, hasAudioTrack = false, isPlayback = false))
    }

    @Test
    fun `playback is governed by its own mute button, not the setting`() {
        // Recorded clips have always been audible; FrigatePlaybackController unmutes on entry.
        // The setting must neither silence playback nor unmute it.
        assertEquals("playback unmuted", 1f, LiveAudioPolicy.volumeFor(
            isFocal = true, hasAudioTrack = true, isPlayback = true, playerMuted = false))
        assertEquals("playback muted", 0f, LiveAudioPolicy.volumeFor(
            isFocal = true, hasAudioTrack = true, isPlayback = true, playerMuted = true))
    }

    @Test
    fun `returning from playback re-applies the household's opening choice`() {
        // FrigatePlaybackController unmutes on entry. The SECOND GATE inside volumeFor used to
        // stop that unmute leaking onto the live card; removing it (so the mute button is always
        // shown and always truthful) moved the protection to an explicit call in
        // exitPlaybackMode. This is now a SOURCE PIN because the policy object can no longer
        // express it: delete that call and leaving playback silently makes live cameras audible.
        val card = code("VideoFeedCard.kt")
        val exit = card.substringAfter("fun exitPlaybackMode()").substringBefore("\n    }")
        assertTrue("exitPlaybackMode must re-apply initialMuted(audioOnOpen)",
            exit.contains("setPlayerMuted(LiveAudioPolicy.initialMuted(audioOnOpen))"))
    }

    // ── The mute affordance ─────────────────────────────────────────────────

    @Test
    fun `an audio-capable live camera offers the control even when it opened muted`() {
        // John, 2026-09-23: "when that is disabled i think it should still show the mute/unmute
        // icon and just have it muted." Previously the button was hidden with the setting off,
        // so a household could not turn sound on for one camera without changing a setting.
        // The control is now about CAPABILITY, not current state — and because the live gate is
        // gone with it, unmuting actually produces sound rather than a lying icon.
        assertTrue("shown on an audio-capable live card", LiveAudioPolicy.showsLiveMuteControl(
            isFocal = true, hasAudioTrack = true, isPlayback = false))
        assertEquals("and unmuting it is truthful", 1f, live(muted = false))
        assertEquals("while it opens muted when the household did not ask for audio",
            true, LiveAudioPolicy.initialMuted(audioOnOpen = false))
    }

    // ── Source pins ─────────────────────────────────────────────────────────

    private fun code(rel: String): String =
        File("src/main/java/com/dashieapp/Dashie/halite/videofeed/$rel").readText()
            .lines().joinToString("\n") { it.substringBefore("//") }

    @Test
    fun `the card reads the policy rather than its own rule`() {
        val card = code("VideoFeedCard.kt")
        assertTrue("startRtspStream must set volume from LiveAudioPolicy",
            card.contains("player.volume = LiveAudioPolicy.volumeFor("))
        assertEquals("the pre-setting inline rule must be gone",
            0, Regex("""mode == Mode\.PLAYBACK && !playerMuted -> 1f""").findAll(card).count())
    }

    @Test
    fun `the d-pad select button does not mute — that is a ruling, not a gap`() {
        // John, 2026-09-20: "The d-pad select to mute doesn't seem right to me. That select button
        // has purpose already." Camera audio is a TOUCH feature. This leg exists so the removed
        // binding cannot come back as somebody's obvious-looking fix for the TV gap.
        val dpad = code("VideoFeedDpadController.kt")
        val focal = dpad.substringAfter("Zone.FOCAL ->").substringBefore("Zone.SCRUBBER ->")
        assertFalse("CENTER must not mute", focal.contains("ToggleFocalMute"))
        assertEquals("the mute hook must not linger with no caller",
            0, Regex("""dpadToggleFocalMute""").findAll(dpad).count())
    }

    @Test
    fun `CENTER on the strip opens Frigate playback, and is inert without it`() {
        // Protects behavior John believes already works (2026-09-20: "I think it does already
        // work"), which is what made the FOCAL binding unnecessary: a Frigate feed goes straight
        // from the STRIP into playback, so it never sits in FOCAL waiting for a second press.
        val dpad = code("VideoFeedDpadController.kt")
        val strip = dpad.substringAfter("private fun handleStrip(").substringBefore("\n    private fun ")
        assertTrue("CENTER in the strip must open the highlighted feed",
            strip.contains("KEYCODE_DPAD_CENTER") && strip.contains("openSelected()"))

        val opened = dpad.substringAfter("private fun openSelected()").substringBefore("\n    private fun ")
        assertTrue("a Frigate feed must land in playback (SCRUBBER), not FOCAL",
            opened.contains("host.dpadOpenFeed(id)") && opened.contains("Zone.SCRUBBER"))
        assertTrue("everything else opens the focal card", opened.contains("Zone.FOCAL"))

        val mgr = File("src/main/java/com/dashieapp/Dashie/halite/videofeed/VideoFeedOverlayManager.kt")
            .readText().lines().joinToString("\n") { it.substringBefore("//") }
        val impl = mgr.substringAfter("override fun dpadOpenFeed(").substringBefore("override fun ")
        assertTrue("the Frigate branch is what makes CENTER reach playback",
            impl.contains("openFrigatePlayback(ruleId, tvMode = true)") && impl.contains("isFrigate"))
    }

    @Test
    fun `a MAXIMIZED camera counts as focal, whatever its size`() {
        // O, 2026-09-20: pin this so a later "simplification" cannot quietly undo it. The old
        // rule was `size == "large" || mode == Mode.PLAYBACK`, which stripped the audio TRACK
        // from a maximized medium camera at stream start — so it could never carry sound, and a
        // household that maximized a camera and got silence would read the feature as broken.
        val card = code("VideoFeedCard.kt")
        val rule = card.substringAfter("private val isFocalForAudio").substringBefore("\n\n")
        assertTrue("maximized (mode != NORMAL) must count as focal", rule.contains("mode != Mode.NORMAL"))
        assertEquals("the old large-or-playback rule must be gone",
            0, Regex("""size == "large" \|\| mode == Mode\.PLAYBACK""").findAll(card).count())
        assertEquals("all three audio sites must read the one rule (1 declaration + 3 uses)",
            4, Regex("""isFocalForAudio""").findAll(card).count())
    }

    @Test
    fun `a trigger pop-up counts as the camera on screen, at any feed size`() {
        // John, 2026-09-20: "The strip cards should be muted. It's the focal tab or triggered
        // feeds that need sound." A pop-up is built at the household's Feed Size — "medium" by
        // default — so while this was a size test the case he named was silently excluded.
        val card = code("VideoFeedCard.kt")
        val rule = card.substringAfter("private val isFocalForAudio").substringBefore("\n\n")
        assertTrue("the caller must be able to declare an open camera", rule.contains("openCamera"))

        val mgr = File("src/main/java/com/dashieapp/Dashie/halite/videofeed/VideoFeedOverlayManager.kt")
            .readText().lines().joinToString("\n") { it.substringBefore("//") }
        assertEquals("focal drawer, strip-tap focal and trigger pop-up must all declare it",
            3, Regex("""openCamera = true""").findAll(mgr).count())
        assertTrue("the pop-up path must resolve RTSP, or it has no audio track to play",
            mgr.contains("triggerOnDemandRtspUpgrade(card, popupData.cameraEntityId"))
    }

    @Test
    fun `the strip preview is never declared an open camera`() {
        // The strip builds at size "small" and must stay out of the audio path entirely.
        val mgr = File("src/main/java/com/dashieapp/Dashie/halite/videofeed/VideoFeedOverlayManager.kt").readText()
        val stripSite = mgr.substringAfter("""size = "small",""").substringBefore(")")
        assertFalse("a strip tile must never carry audio", stripSite.contains("openCamera = true"))
    }

    @Test
    fun `the touch chrome shows the mute button only when the policy says so`() {
        val card = code("VideoFeedCard.kt")
        val buttons = card.substringAfter("private fun addOverlayButtons(")
        assertTrue("the live mute button must be gated on hasLiveAudio()",
            buttons.contains("mode != Mode.PLAYBACK && hasLiveAudio()"))
    }

    private fun live(muted: Boolean): Float = LiveAudioPolicy.volumeFor(
        isFocal = true, hasAudioTrack = true, isPlayback = false, playerMuted = muted)
}
