package com.dashieapp.Dashie.halite.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The credit under a voice picture (John 10-13 picture source). The free sources require it: Wikimedia's CC-BY(-SA)
 * needs author + licence, Pexels asks for photographer + Pexels. The card JSON is what the brain's buildFreeImageCard
 * (supabase/functions/_shared/tools/image_search.ts) emits. CONTROL: a Google (Serper) card keeps its old line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PictureCreditLineTest {

    private fun card(source: String, photographer: String?, license: String?) = VoiceOverlayBridge.parseImageCard(
        JSONObject().put("type", "image").put("url", "https://u/x.jpg").put("source", source)
            .put("attribution", JSONObject().apply {
                photographer?.let { put("photographer", it) }; license?.let { put("license", it) }
            }))!!

    @Test fun `Wikimedia shows author, licence and Commons`() {
        assertEquals("J. Patrick Fischer · CC BY-SA 3.0 · Wikimedia Commons",
            card("wikimedia", "J. Patrick Fischer", "CC BY-SA 3.0").attribution)
    }

    @Test fun `Wikimedia with no author names the licence and Commons once, never twice`() {
        assertEquals("Public domain · Wikimedia Commons", card("wikimedia", "Wikimedia Commons", "Public domain").attribution)
    }

    @Test fun `Pexels credits the photographer on Pexels`() {
        assertEquals("Photo by Ana Silva on Pexels", card("pexels", "Ana Silva", "Pexels License").attribution)
        assertEquals("Photo from Pexels", card("pexels", null, null).attribution)
    }

    @Test fun `CONTROL - a Google (Serper) card keeps the site it was found on, unchanged`() {
        assertEquals("nationalgeographic.com", card("serper", "nationalgeographic.com", null).attribution)
        assertNull(card("serper", null, null).attribution)
    }
}
