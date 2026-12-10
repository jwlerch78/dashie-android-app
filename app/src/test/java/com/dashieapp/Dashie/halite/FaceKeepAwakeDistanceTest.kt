package com.dashieapp.Dashie.halite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 200 — **the screensaver woke from ~10 ft "no matter what"** (John's report, Lenovo Tab M11).
 *
 * ## The defect
 *
 * `FaceWakeDetector` computes `faceCloseEnough` — does a detected face meet the user's distance
 * setting — and then fired its presence keep-alive as a bare `() -> Unit`, **discarding the
 * verdict two lines after computing it**. Both consumers therefore reset the inactivity timer for
 * **any face at any distance**.
 *
 * ⚠️ **What made it survive:** the consumers were guarded by `!isScreenOff()`, and a comment
 * asserted that this was sufficient — *"resetTimer() no-ops when the screen is fully off, so a
 * distant face never wakes a sleeping screen."* That sentence is TRUE of the fully-off state and
 * false of every other one: on **dim / clock / photo** screensavers `isScreenOff()` is `false`, so
 * a person across the room held the screen awake indefinitely. A claim that was right about one
 * state and read as though it covered all of them.
 *
 * ## Why the decision is a function
 *
 * Both keep-alive sites — the MotionWakeManager camera path and the RTSP/ML-Kit path, a few
 * hundred lines apart — carried their own copy of the guard, and **only one of them was in the bug
 * report**. Sharing it is standing rule 1, and it is also the only way this is testable at all:
 * the consumers need an Activity, a LifecycleOwner, three `ActivityResultLauncher`s and a live
 * camera stack to reach.
 *
 * ⚠️ **What this does NOT cover, stated so the green is not over-read:** that the detector passes
 * the right verdict, and that the timer actually stops on a real device, are rule-3 facts needing
 * ML Kit and hardware. This pins the DECISION, which is the part that was wrong.
 */
class FaceKeepAwakeDistanceTest {

    @Test fun `a FAR face must not hold the screen awake — the reported defect`() {
        // 🔴 THE DEFECT, in one line. Before row 200 the distance verdict never reached this
        // decision, so this combination returned true and the screensaver never started while
        // anyone was in the room — 10 ft away, across the room, "no matter what".
        assertFalse(
            "a face beyond the user's distance setting must NOT reset the inactivity timer — " +
                "this is the M11 report: the screensaver never starts while someone is in the room",
            HaliteScreenController.shouldFaceHoldScreenAwake(faceCloseEnough = false, screenOff = false),
        )
    }

    @Test fun `a CLOSE face still holds the screen awake — the behaviour worth keeping`() {
        // The negative control, and it is the one that matters: the easy over-correction is to
        // stop holding the screen awake at all, which breaks the feature for the person standing
        // in front of the tablet — including a perfectly still one, which is why presence
        // keep-alive exists separately from motion.
        assertTrue(
            "a face that meets the distance setting must still hold the screen awake",
            HaliteScreenController.shouldFaceHoldScreenAwake(faceCloseEnough = true, screenOff = false),
        )
    }

    @Test fun `a fully-off screen is never held awake, at any distance`() {
        // The dimmer timer is moot when the screen is already off; waking from off is the separate
        // onMotionDetected path. Both distances asserted so the guard cannot be satisfied by the
        // distance term alone.
        assertFalse(HaliteScreenController.shouldFaceHoldScreenAwake(faceCloseEnough = true, screenOff = true))
        assertFalse(HaliteScreenController.shouldFaceHoldScreenAwake(faceCloseEnough = false, screenOff = true))
    }

    @Test fun `the decision is exactly close AND awake — all four combinations pinned`() {
        // Pinning the whole truth table rather than the two interesting rows: a future edit that
        // "fixes" one case by inverting a term would otherwise pass on the cases nobody listed.
        val actual = listOf(true, false).flatMap { close ->
            listOf(true, false).map { off ->
                Triple(close, off, HaliteScreenController.shouldFaceHoldScreenAwake(close, off))
            }
        }
        assertEquals(
            listOf(
                Triple(true, true, false),    // close, screen off  → moot
                Triple(true, false, true),    // close, awake       → HOLD
                Triple(false, true, false),   // far, screen off    → no
                Triple(false, false, false),  // far, awake         → the defect, now false
            ),
            actual,
        )
    }
}
