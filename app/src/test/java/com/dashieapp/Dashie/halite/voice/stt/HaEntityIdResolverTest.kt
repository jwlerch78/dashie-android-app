package com.dashieapp.Dashie.halite.voice.stt

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D5: the Gemini STT entity is found by platform + unique_id, never by its (renameable) entity_id.
 * Shapes are HA 2026.10 `config/entity_registry/list` partial entries (`as_partial_dict`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaEntityIdResolverTest {

    private fun entry(entityId: String, platform: String, uniqueId: String) =
        JSONObject().put("entity_id", entityId).put("platform", platform).put("unique_id", uniqueId)

    private val P = GeminiViaHaSttProvider.PLATFORM
    private val U = GeminiViaHaSttProvider.UNIQUE_ID

    @Test
    fun `a renamed entity is found by its unique_id`() {
        val reg = JSONArray()
            .put(entry("stt.dashie_voice_stt", P, "dashie_voice_stt"))            // the default STT entity
            .put(entry("stt.kitchen_gemini", P, U))                                // the user renamed ours
            .put(entry("stt.faster_whisper", "wyoming", "abc"))
        assertEquals("stt.kitchen_gemini", HaEntityIdResolver.findEntityId(reg, P, U))
    }

    @Test
    fun `the default dashie voice stt entity is never mistaken for the gemini one`() {
        val reg = JSONArray().put(entry("stt.dashie_voice_stt", P, "dashie_voice_stt"))
        assertNull("an integration older than D5 has no gemini entity", HaEntityIdResolver.findEntityId(reg, P, U))
    }

    @Test
    fun `another integration's entity with the same unique_id string does not match`() {
        val reg = JSONArray().put(entry("stt.impostor", "some_other_platform", U))
        assertNull(HaEntityIdResolver.findEntityId(reg, P, U))
    }

    @Test
    fun `an empty or missing registry finds nothing`() {
        assertNull(HaEntityIdResolver.findEntityId(JSONArray(), P, U))
        assertNull(HaEntityIdResolver.findEntityId(null, P, U))
    }

    @Test
    fun `the unique_id matches the integration's contract value`() {
        // dashie-voice-integration const.py UNIQUE_ID_STT_GEMINI = f"{DOMAIN}_stt_gemini", DOMAIN = dashie_voice.
        assertEquals("dashie_voice_stt_gemini", U)
        assertEquals("dashie_voice", P)
    }
}
