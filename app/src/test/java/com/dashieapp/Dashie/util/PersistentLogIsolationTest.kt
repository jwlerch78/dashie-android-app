package com.dashieapp.Dashie.util

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.junit.Assert.assertEquals
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Trap 291 (O + KS, 10-17): PersistentLog's init is process-wide, so a test that initializes it changes how many logcat
 * copies every LATER test in the sandbox sees (2 when initialized: its own Log.x + DiagnosticBuffer's; 1 fallback line
 * when not). A test that counts its own lines then passes or fails by run order, which presents as a flake.
 *
 * Both orders, in one sandbox: [InitFirst] initializes and THEN counts (the order that was red before the fix);
 * [InitLast] counts first (green either way: the control that the counting leg is not red on its own).
 * The count accepts ONLY the uninitialized shape: one fallback line naming the marker and none under its own tag. A plain
 * Log.w under the tag fails it; so does a double-logged initialized write.
 */
internal fun assertUninitializedShape() {
    val marker = "iso-probe-${System.nanoTime()}"
    PersistentLog.warn("ISO", marker)
    val fallback = ShadowLog.getLogsForTag("PersistentLog").count { it.msg.startsWith("PersistentLog not initialized") && it.msg.contains(marker) }
    val ownTag = ShadowLog.getLogsForTag("ISO").count { it.msg.contains(marker) }
    assertEquals("[fallback lines, lines under its own tag] for $marker", listOf(1, 0), listOf(fallback, ownTag))
}

internal fun initAndWrite() = PersistentLogRule.withInitialized { PersistentLog.info("ISO", "an initialized write") }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])   // the same sandbox as the 191 sibling tests, which is where the victims live
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PersistentLogIsolationInitFirstTest {
    @Test fun a_initializes() = initAndWrite()
    @Test fun b_a_later_test_still_sees_the_uninitialized_shape() = assertUninitializedShape()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])   // the same sandbox as the 191 sibling tests, which is where the victims live
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PersistentLogIsolationInitLastTest {
    @Test fun a_counts_before_anything_initializes() = assertUninitializedShape()
    @Test fun b_initializes() = initAndWrite()
}
