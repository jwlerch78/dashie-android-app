package com.dashieapp.Dashie.halite.voice

import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.audio.SharedAudioBuffer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The pump drains a connect backlog in ONE tick instead of 100 ms per 100 ms (HV, 2026-10-09).
 * Before the fix the first tick sent exactly 1 chunk of an 8-chunk backlog, and the session ran
 * ~0.8 s behind real time to its final. Mutation check: restore the single-read loop and the first
 * leg reads 1, not 8.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedBufferAudioPumpTest {

    private fun bufferWith(chunks: Int) = SharedAudioBuffer().apply {
        repeat(chunks) { write(FloatArray(1600) { 0.1f }) }
    }

    @Test
    fun `an 800 ms backlog is drained in the first tick`() {
        val looper = shadowOf(Looper.getMainLooper())
        val buffer = bufferWith(8)
        val pump = SharedBufferAudioPump(Handler(Looper.getMainLooper()), "PumpTest")
        var sent = 0
        pump.start(buffer, fromPosition = 0L, maxDurationMs = 10_000L,
            keepRunning = { true }, onMaxDuration = {}) { sent++ }
        looper.runOneTask()
        assertEquals("whole backlog in one tick", 8, sent)
        // Live from here: one new chunk per tick, as before.
        buffer.write(FloatArray(1600) { 0.1f })
        looper.idleFor(java.time.Duration.ofMillis(100))
        assertEquals("then one chunk per tick", 9, sent)
        pump.stop()
    }

    @Test
    fun `a stop requested mid-burst sends nothing further`() {
        val looper = shadowOf(Looper.getMainLooper())
        val buffer = bufferWith(8)
        val pump = SharedBufferAudioPump(Handler(Looper.getMainLooper()), "PumpTest")
        var sent = 0
        pump.start(buffer, fromPosition = 0L, maxDurationMs = 10_000L,
            keepRunning = { true }, onMaxDuration = {}) { sent++; if (sent == 3) pump.stop() }
        looper.idleFor(java.time.Duration.ofMillis(500))
        assertEquals("the VAD ended the turn at chunk 3", 3, sent)
    }
}
