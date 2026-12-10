package com.dashieapp.Dashie.util

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The ONE way a unit test may initialize PersistentLog (trap 291, 10-17). Its init is process-wide: left on, it doubles
 * the logcat copies every later test in the sandbox sees, so a test that counts its own lines fails by run order.
 *
 *   @get:Rule val plog = PersistentLogRule()        // the whole class runs initialized
 *   PersistentLogRule.withInitialized { ... }        // one test's body only (the rest of its class stays uninitialized)
 *
 * Both reset afterwards, draining queued writes first (see PersistentLog.resetForTest). PersistentLogInitScanTest fails
 * any bare `PersistentLog.init(` in a test source set outside this file.
 */
class PersistentLogRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() = withInitialized { base.evaluate() }
    }

    companion object {
        fun <T> withInitialized(block: () -> T): T {
            PersistentLog.init(ApplicationProvider.getApplicationContext())
            try {
                return block()
            } finally {
                PersistentLog.resetForTest()
            }
        }
    }
}
