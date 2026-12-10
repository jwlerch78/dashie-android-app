package com.dashieapp.Dashie.util

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * PersistentLog.resetForTest (trap 291): it must DRAIN the write queue before clearing, and a drain that times out must
 * THROW. The queue is parked on a latch through the real executor, so neither leg depends on timing luck.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PersistentLogResetTest {
    private fun queue(): ExecutorService =
        PersistentLog::class.java.getDeclaredField("writeExecutor").apply { isAccessible = true }.get(PersistentLog) as ExecutorService

    private fun failedWrites() = ShadowLog.getLogsForTag("PersistentLog").count { it.msg.startsWith("Failed to write") }

    // Mutation: clear the fields without the drain => the parked write runs with no file => "Failed to write" => red.
    @Test fun a_write_still_queued_at_reset_lands_before_the_fields_clear() {
        val gate = CountDownLatch(1)
        PersistentLogRule.withInitialized {
            queue().execute { gate.await(5, TimeUnit.SECONDS) }          // park the queue
            PersistentLog.info("ISO", "queued behind the gate")          // this write waits behind it
            Thread { Thread.sleep(150); gate.countDown() }.start()       // released while reset is waiting
        }
        queue().submit {}.get(5, TimeUnit.SECONDS)
        assertEquals("writes that ran after their file was cleared", 0, failedWrites())
    }

    // Mutation: swallow the TimeoutException (or clear anyway) => no throw, or the state is gone => red.
    @Test fun a_drain_that_times_out_throws_and_leaves_the_state_alone() {
        val gate = CountDownLatch(1)
        try {
            PersistentLogRule.withInitialized {
                queue().execute { gate.await(5, TimeUnit.SECONDS) }
                try {
                    PersistentLog.resetForTest(drainTimeoutMs = 200)
                    fail("a drain that timed out returned normally")
                } catch (e: IllegalStateException) {
                    assertTrue(e.message, e.message!!.contains("DROP: PersistentLog.resetForTest drain timed out"))
                }
                val marker = "still-initialized-${System.nanoTime()}"
                PersistentLog.warn("ISO", marker)                         // still initialized: no fallback line
                assertEquals(0, ShadowLog.getLogsForTag("PersistentLog").count { it.msg.contains(marker) })
                gate.countDown()                                          // let the rule's own reset drain normally
            }
        } finally { gate.countDown() }
    }
}
