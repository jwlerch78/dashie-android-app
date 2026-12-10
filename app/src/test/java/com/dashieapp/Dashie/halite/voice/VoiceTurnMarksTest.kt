package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The turn timeline must survive DIALOG mode, where the follow-up mic re-arms (begin("rearm")) BEFORE the
 * finishing turn's row takes its marks. Measured on the Samsung, vc366, 2026-10-11:
 *   DROP: timeline anchor=rearm not this turn's (anchorAt=…280746 turnStart=…268595)
 * Every cloud dialog turn lost its marks that way, and the discard also wiped the follow-up's own timeline.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceTurnMarksTest {

    @Before fun clean() = VoiceTurnMarks.resetForTest()

    @Test fun `control - a single turn gets its own wake timeline`() {
        VoiceTurnMarks.begin("wake", 1_000)
        VoiceTurnMarks.mark("brain_sent", 1_500)
        val m = VoiceTurnMarks.take(1_010)
        assertNotNull(m)
        assertEquals("wake", m!!.getString("anchor"))
        assertEquals(500, m.getInt("brain_sent"))
    }

    @Test fun `dialog - a re-arm before submit does not steal the finishing turn's timeline`() {
        VoiceTurnMarks.begin("wake", 1_000)
        VoiceTurnMarks.mark("brain_sent", 1_500)
        VoiceTurnMarks.begin("rearm", 3_000)          // follow-up mic opens before the row is submitted
        VoiceTurnMarks.mark("stt_open", 3_100)
        val first = VoiceTurnMarks.take(1_010)
        assertNotNull("the wake turn lost its timeline to the re-arm", first)
        assertEquals("wake", first!!.getString("anchor"))
        assertEquals(500, first.getInt("brain_sent"))
        // …and the follow-up keeps its own timeline for its own row.
        val second = VoiceTurnMarks.take(3_005)
        assertNotNull("the follow-up's timeline was wiped by the earlier turn's take", second)
        assertEquals("rearm", second!!.getString("anchor"))
        assertEquals(100, second.getInt("stt_open"))
    }

    @Test fun `a later turn's timeline is not reported for an earlier turn, and survives`() {
        VoiceTurnMarks.begin("rearm", 3_000)
        assertNull(VoiceTurnMarks.take(1_000))
        assertNotNull(VoiceTurnMarks.take(3_005))
    }

    @Test fun `a stale timeline is dropped, never reported`() {
        VoiceTurnMarks.begin("wake", 1_000)
        assertNull(VoiceTurnMarks.take(1_000 + 200_000))
    }
}
