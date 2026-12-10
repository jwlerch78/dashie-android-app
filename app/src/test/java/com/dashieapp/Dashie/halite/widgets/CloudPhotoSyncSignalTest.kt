package com.dashieapp.Dashie.halite.widgets

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The photo loops wait on this instead of a bare delay(), so a signal that arrives while a loop is
 * busy syncing must still wake its NEXT wait — the reason it is a generation counter and not an
 * event stream. The first leg is the one that fails if that property is lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudPhotoSyncSignalTest {

    @Test
    fun aSignalRaisedDuringTheSyncStillWakesTheNextWait() = runBlocking {
        val gen = CloudPhotoSyncSignal.currentGeneration()   // read BEFORE the "sync"
        CloudPhotoSyncSignal.photoLibraryChanged("test")      // lands mid-sync
        val started = System.currentTimeMillis()
        assertTrue(CloudPhotoSyncSignal.await(5_000, gen))
        assertTrue("woke immediately, not after the timeout", System.currentTimeMillis() - started < 1_000)
    }

    @Test
    fun noSignalMeansTheWaitRunsOut() = runBlocking {
        val gen = CloudPhotoSyncSignal.currentGeneration()
        assertFalse(CloudPhotoSyncSignal.await(150, gen))
    }

    @Test
    fun openingTheUploadFlowOpensAnExpectWindow() {
        CloudPhotoSyncSignal.expectUploads("test")
        assertTrue(CloudPhotoSyncSignal.isExpectingUploads())
    }
}
