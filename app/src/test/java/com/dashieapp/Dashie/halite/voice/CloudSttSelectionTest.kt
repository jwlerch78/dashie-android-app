package com.dashieapp.Dashie.halite.voice

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D5(i): the device RECORDS the server's cloud_stt_provider report (diagnostic only, BACKLOG 222); it never invents one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudSttSelectionTest {
    @After fun reset() = CloudSttSelection.resetForTest()

    @Test fun `defaults to deepgram before any report`() = assertEquals("deepgram", CloudSttSelection.current)

    @Test fun `a valid report flips it, case-insensitively`() {
        CloudSttSelection.apply(" Gemini ")
        assertEquals("gemini", CloudSttSelection.current)
        CloudSttSelection.apply("deepgram")
        assertEquals("deepgram", CloudSttSelection.current)
    }

    @Test fun `absent or empty (old server) is a no-op`() {
        CloudSttSelection.apply("gemini")
        CloudSttSelection.apply(null)
        CloudSttSelection.apply("")
        assertEquals("gemini", CloudSttSelection.current)
    }

    @Test fun `an unknown value keeps the current engine`() {
        CloudSttSelection.apply("gemini")
        CloudSttSelection.apply("openai")
        assertEquals("gemini", CloudSttSelection.current)
    }
}
