package com.dashieapp.Dashie.halite.theming.overlay

import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Length
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Step
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The parser against REAL payloads — the two fixtures are `buildNativeOverlayPayload` output, dumped from
 * dashieapp_staging (`theme-overlay-native-payload.js`): Halloween's six movers and the Christmas-proposal
 * sleigh. Refusal legs each break ONE thing in the real Halloween payload and require the whole payload to
 * be refused with a DROP naming what broke — JS keeps drawing on a refusal, so a partial accept is the bug.
 *
 * Robolectric only for a real `org.json` and `ShadowLog`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeOverlayPayloadTest {

    private fun fixture(name: String) =
        javaClass.classLoader!!.getResource("theme-overlay/$name")!!.readText()

    private val halloween get() = fixture("halloween.json")

    @Test fun halloweenParsesWholeSixMoversTwelveSteps() {
        val p = ThemeOverlayPayload.parse(halloween)!!
        assertEquals("halloween", p.family)
        assertEquals(
            listOf("spider-walk-1", "ghost-floating", "witch-on-broom", "ghosts-circle", "floating-witches-hat", "bat-drop-1"),
            p.elements.keys.toList()
        )
        assertEquals(12, p.sequence.size)
        assertEquals(Step.Show("ghosts-circle", 7.0), p.sequence[6])
        assertEquals(Step.Blank(12.0), p.sequence[7])
    }

    /** The reported defect's element: fixed at 80% / 70% of the box — the photo widget's corner. */
    @Test fun ghostsCircleIsStaticAtEightySeventy() {
        val ghosts = ThemeOverlayPayload.parse(halloween)!!.elements.getValue("ghosts-circle")
        assertEquals(ThemeOverlayPayloadKeys.PositionType.STATIC_XY, ghosts.position.type)
        assertEquals(Length(pct = 80.0), ghosts.position.x)
        assertEquals(Length(pct = 70.0), ghosts.position.y)
        assertEquals(ThemeOverlayPayloadKeys.MovementType.NONE, ghosts.movement.type)
    }

    /** calc() arrives pre-summed; bezier arrives as four numbers; a variable axis carries a range. */
    @Test fun lengthsEasingsAndRangesArriveAsNumbers() {
        val els = ThemeOverlayPayload.parse(halloween)!!.elements
        val witch = els.getValue("witch-on-broom")
        assertEquals(Length(vw = 100.0, px = 200.0), witch.movement.distance)
        assertEquals(Length(px = -100.0), witch.position.x)
        assertEquals(ThemeOverlayPayload.Range(10.0, 80.0), witch.position.yRange)
        assertNull(witch.position.y)
        assertEquals(listOf(0.34f, 1.56f, 0.64f, 1f), els.getValue("bat-drop-1").movement.bezier)
        assertNull(witch.movement.bezier)
    }

    @Test fun christmasSleighParses() {
        val p = ThemeOverlayPayload.parse(fixture("christmas-proposal.json"))!!
        assertEquals(listOf("xmas-sleigh", "xmas-santa-walk", "xmas-gingerbread"), p.elements.keys.toList())
        assertEquals(Length(vw = 100.0, px = 440.0), p.elements.getValue("xmas-sleigh").movement.distance)
    }

    /** Geometry: vw/vh against the viewport, pct against the box's own axis, px as dp. */
    @Test fun geometryResolvesLikeTheCss() {
        val g = OverlayGeometry(viewportW = 1920, viewportH = 1080, boxW = 1800, boxH = 1080, density = 2f)
        assertEquals(1440f, g.resolve(Length(pct = 80.0), g.boxW), 0.01f)
        assertEquals(1920f + 400f, g.resolve(Length(vw = 100.0, px = 200.0), g.boxW), 0.01f)
        assertEquals(154.66f, g.resolve(Length(vh = 14.32), g.boxW), 0.01f)
    }

    // ── Refusals: one break each, whole payload refused, and the DROP names it ──────────────────

    private fun refusedWith(json: String, mustMention: String) {
        ShadowLog.clear()
        assertNull("expected a refusal", ThemeOverlayPayload.parse(json))
        val drop = ShadowLog.getLogsForTag("NativeThemeOverlay").map { it.msg }.single { it.startsWith("DROP: native-overlay") }
        assertTrue("DROP should name '$mustMention': $drop", drop.contains(mustMention) && drop.contains("halloween"))
    }

    private fun mutate(block: (JSONObject) -> Unit) = JSONObject(halloween).also(block).toString()
    private fun JSONObject.element(i: Int) = getJSONArray("elements").getJSONObject(i)

    @Test fun refusesUnknownMovementType() =
        refusedWith(mutate { it.element(1).getJSONObject("movement").put("type", "spiral") }, "ghost-floating.movement")

    @Test fun refusesUnknownPositionType() =
        refusedWith(mutate { it.element(3).getJSONObject("position").put("type", "orbit") }, "ghosts-circle.position")

    /** A CSS string where numbers belong means the contract broke upstream — refused, never parsed. */
    @Test fun refusesACssStringLength() =
        refusedWith(mutate { it.element(3).put("width", JSONObject().put("vh", "14vh")) }, "ghosts-circle.width")

    @Test fun refusesAStepNamingNoElement() =
        refusedWith(mutate { it.getJSONArray("sequence").getJSONObject(0).put("element", "pumpkin") }, "pumpkin")

    @Test fun refusesAnotherVersion() = refusedWith(mutate { it.put("v", 2) }, "v=2")

    /** CONTROL for the refusal legs: the unmutated round-trip through JSONObject still parses. */
    @Test fun controlUnmutatedRoundTripParses() = assertNotNull(ThemeOverlayPayload.parse(mutate { }))
}
