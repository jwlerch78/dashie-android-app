package com.dashieapp.Dashie.voice.realtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * V's Unit A, Kotlin half (row 174 / O 2026-09-06): the native conversation path must pass the
 * utterance to `window.dashieHaVoiceContext.build`.
 *
 * The JS side has accepted an utterance on both signatures since V's `71fda8fc9`, and the kiosk
 * relay reads `args[0]` (`kiosk-services.js:705`) — verified in the staging tree, not assumed.
 * Kotlin called it with NO arguments on all three frames, so the largest un-narrowed runtime we
 * have kept receiving the whole entity set on every turn. `ha-voice-context.js`'s own module
 * comment names this exact fix and says not to claim the native path narrows until it lands.
 *
 * ## Why a test for a one-string change
 *
 * It is not one string. It is THREE call sites inside a single Kotlin string literal — the
 * direct-global frame, the kiosk postMessage relay, and the dynamic-import frame — and only one
 * of them runs on any given device. A fix that reached two of the three would look complete on
 * whichever device you happened to check. That is the whole content of this file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaEntitiesBridgeUtteranceTest {

    // Robolectric only for a real `org.json` (the script embeds the utterance with
    // JSONObject.quote). Nothing here needs a Context, a Looper or a WebView — the script
    // builder was moved to the companion object precisely so it does not.
    private fun script(id: Long, utterance: String?) =
        RealtimeHaEntitiesBridge.kickoffScript(id, utterance)

    // D-378: the import frame is the one the Kids store build answers 404, so its failure must be a DROP, not a silent
    // 'null'. Both of its failure exits (the rejected promise and a synchronous throw) go through it. Mutation: write
    // 'null' without the warn on either exit ⇒ red.
    @Test fun `the import frame's failure is a DROP on both exits`() {
        val s = script(9L, "hi")
        val frame = s.substring(s.indexOf("var miss="))
        assertTrue(frame.contains("console.warn('DROP: HA voice context unavailable"))
        assertTrue(frame.contains(".catch(miss);}catch(e){miss(e);}"))
        assertTrue("CONTROL: the frame is the import one", frame.contains("import(window.location.origin+'/js/core/voice/ha-voice-context.js')"))
    }

    @Test fun `all three frames carry the utterance`() {
        val s = script(7L, "turn on the kitchen lights")

        assertTrue("frame 1 — the global is already present",
            s.contains("window.dashieHaVoiceContext.build(\"turn on the kitchen lights\")"))
        assertTrue("frame 2 — the kiosk relay reads args[0]",
            s.contains("args:[\"turn on the kitchen lights\"]"))
        assertTrue("frame 3 — after the dynamic import",
            s.contains("return window.dashieHaVoiceContext.build(\"turn on the kitchen lights\");"))

        assertEquals(
            "and NO frame may be left calling it bare — that is the partial fix this file exists " +
                "to catch",
            0,
            Regex("""build\(\)""").findAll(s).count() + Regex("""args:\[]""").findAll(s).count()
        )
    }

    @Test fun `a transcript with quotes and backslashes cannot break out of the script`() {
        // User-spoken text goes into a JS source string. An apostrophe is ordinary in speech and
        // a double quote is what a transcriber emits around a quotation.
        val s = script(1L, """say "hi" \ it's fine""")

        assertTrue("the quote is escaped, not terminating the literal",
            s.contains("""\"hi\""""))
        assertTrue("the backslash is escaped too", s.contains("""\\"""))
        assertFalse("no raw double quote may survive next to the argument",
            s.contains("""build(say "hi""""))
    }

    @Test fun `no utterance still produces a valid call — the compat direction`() {
        val s = script(2L, null)

        assertTrue("an empty string, not the literal null and not a bare call",
            s.contains("window.dashieHaVoiceContext.build(\"\")"))
        assertTrue(s.contains("args:[\"\"]"))
        // The JS treats a falsy utterance as "no narrowing", which is exactly today's behaviour,
        // so the degraded path is the old path rather than an error path.
    }

    @Test fun `the request id is still threaded through every frame`() {
        // A negative control on the edit itself: rewriting this string literal is how the id
        // wiring (which the response poll depends on) would get lost without any leg noticing.
        val s = script(42L, "hello")

        assertTrue(s.contains("window.__dashieHaCtx[42]"))
        assertTrue(s.contains("d.requestId==='42'"))
        assertTrue(s.contains("callbackId:'42'"))
    }
}
