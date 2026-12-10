package com.dashieapp.Dashie.halite.voice

import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.voice.stt.SttConfig
import com.dashieapp.Dashie.halite.voice.stt.SttListener
import com.dashieapp.Dashie.halite.voice.stt.SttProvider
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Item 11 (John 2026-10-12, "go with 6s first"): a silent dialog follow-up closes at the SAME 6 s as the wake listen
 * (NO_TRANSCRIPT_TIMEOUT_MS), not Live's 8 s (RealtimeConfig.DEFAULT_IDLE_MS), which billed every silent follow-up ~8 s.
 *
 * 🔴 Asserts the timer FIRING, not which constant a call site names (B, 10-12): a "wired" check passes for a window
 * nothing posts. So: drive the real cascadeReListen, then advance the main looper and watch the dialog close.
 * CONTROL that can fail: still open at 5 999 ms. Mutant (either site back to DEFAULT_IDLE_MS) reds, see the commit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CascadeSilentWindowTest {

    /** Opens a session and then says nothing, ever: the silent follow-up. */
    private class SilentProvider : SttProvider {
        override val providerId = "gemini_stream"
        override val displayName = "Silent"
        override fun isAvailable() = true
        override suspend fun initialize(config: SttConfig) = true
        override fun startSession(listener: SttListener) {}
        override fun streamAudio(audioData: ByteArray) {}
        override fun endAudioStream() {}
        override fun cancelSession() {}
        override fun release() {}
    }

    private fun field(o: Any, name: String) =
        VoicePipelineCoordinator::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun dialogActive(c: VoicePipelineCoordinator) = field(c, "cascadeDialogActive").getBoolean(c)

    /** A coordinator in an open dialog, one fresh silent re-listen just armed. */
    private fun silentFollowUp(): Pair<VoicePipelineCoordinator, Long> {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val c = VoicePipelineCoordinator(ctx, { WebView(ctx) }, HalitePreferences(ctx))
        val m = SttProviderManager().apply {
            registerProvider(SttProviderManager.ProviderType.GEMINI_STREAM, SilentProvider())
            setProviderPriority(listOf(SttProviderManager.ProviderType.GEMINI_STREAM))
        }
        field(c, "sttManager").set(c, m)
        field(c, "cascadeDialogActive").setBoolean(c, true)
        val armedAt = System.currentTimeMillis()
        VoicePipelineCoordinator::class.java.getDeclaredMethod("cascadeReListen", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(c, true)
        assertTrue("precondition: the re-listen must not have ended the dialog itself", dialogActive(c))
        return c to armedAt
    }

    @Test fun `a silent dialog follow-up closes at 6 s - still open at 5999 ms, closed just after 6000 ms`() {
        val (c, _) = silentFollowUp()
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofMillis(5_999))
        assertTrue("CONTROL: the window must NOT close before 6 s", dialogActive(c))
        looper.idleFor(Duration.ofMillis(2))
        assertFalse("the idle timer must close the dialog at 6 s (was 8 s: Live's DEFAULT_IDLE_MS)", dialogActive(c))
    }

    @Test fun `the deadline agrees with the timer - one fact, 6 s from the re-listen`() {
        val (c, armedAt) = silentFollowUp()
        val deadline = field(c, "cascadeWindowDeadlineMs").getLong(c)
        assertEquals("msLeft reads this deadline; it must say the same 6 s the timer fires at",
            6_000.0, (deadline - armedAt).toDouble(), 50.0)
    }
}
