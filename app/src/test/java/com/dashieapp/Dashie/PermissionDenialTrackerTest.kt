package com.dashieapp.Dashie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three states `shouldShowRequestPermissionRationale()` cannot distinguish on its
 * own, and the one that caused the 2026-09-03 Fire-tablet permission loop.
 *
 * Rule 9 — each assertion was shown RED before being trusted, by mutation of the code
 * under test (recorded in A-status s183):
 *  · deleting the `if (!store.wasRequested(...)) return false` line ⇒ `neverAsked…`
 *    fails (a fresh install is reported permanently denied and would never be asked).
 *  · replacing the last line with `return shouldShowRationale(permission)` ⇒
 *    `deniedWithDontAskAgain…` and `deniedButStillAskable…` both fail.
 *  · making `markRequested` a no-op ⇒ `deniedWithDontAskAgain…` fails, which is the
 *    live defect: the state is real, and the app cannot see it.
 */
class PermissionDenialTrackerTest {

    private val MIC = "android.permission.RECORD_AUDIO"

    private class FakeStore : PermissionDenialTracker.Store {
        val requested = mutableSetOf<String>()
        override fun wasRequested(permission: String) = permission in requested
        override fun setRequested(permission: String) { requested.add(permission) }
    }

    private fun tracker(
        store: FakeStore = FakeStore(),
        granted: Boolean = false,
        rationale: Boolean = false
    ) = PermissionDenialTracker(store, { granted }, { rationale })

    /**
     * A fresh install: never asked. Rationale is false here too — that is the trap.
     * Reporting this as permanently denied would mean never asking the user at all.
     */
    @Test
    fun neverAskedIsNotPermanentlyDenied() {
        assertFalse(tracker(granted = false, rationale = false).isPermanentlyDenied(MIC))
    }

    /** Asked, denied once, system will still prompt → ask again, do not give up. */
    @Test
    fun deniedButStillAskableIsNotPermanentlyDenied() {
        val store = FakeStore()
        val t = tracker(store, granted = false, rationale = true)
        t.markRequested(MIC)
        assertFalse(t.isPermanentlyDenied(MIC))
    }

    /**
     * The field state: asked, denied with don't-ask-again (USER_FIXED). The system
     * answers instantly without showing anything, so anything that re-requests here
     * loops. This is the one assertion the whole fix rests on.
     */
    @Test
    fun deniedWithDontAskAgainIsPermanentlyDenied() {
        val store = FakeStore()
        val t = tracker(store, granted = false, rationale = false)
        t.markRequested(MIC)
        assertTrue(t.isPermanentlyDenied(MIC))
    }

    /** Granted wins over every record — including the Fire tablet's real state after
     *  O's `pm grant`, where USER_FIXED persists alongside granted=true. */
    @Test
    fun grantedIsNeverPermanentlyDenied() {
        val store = FakeStore()
        val t = tracker(store, granted = true, rationale = false)
        t.markRequested(MIC)
        assertFalse(t.isPermanentlyDenied(MIC))
    }

    @Test
    fun markRequestedRecordsEveryPermissionInTheBatch() {
        val store = FakeStore()
        val t = tracker(store)
        t.markRequested("android.permission.CAMERA", MIC)
        assertTrue(t.hasEverRequested("android.permission.CAMERA"))
        assertTrue(t.hasEverRequested(MIC))
        assertFalse(t.hasEverRequested("android.permission.READ_CONTACTS"))
    }
}
