package com.dashieapp.Dashie.halite.diagnostics

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Need 92. `WebView.getCurrentWebViewPackage()` is API 26; `minSdk` is 23. On Android 6/7 it
 * throws `NoSuchMethodError` — an **Error**, a sibling of Exception under Throwable — so the
 * `catch (Exception)` that was wrapped around it could never catch it.
 *
 * Why that mattered far more than a missing version string: [CrashHandler.buildCrashReport]
 * calls this at :145, inside `uncaughtException`'s own `catch (Exception)`. The Error propagated
 * past `saveCrashReport()` and past `CrashRecovery.maybeScheduleRelaunch()`, while the `finally`
 * still chained to the default handler — so the app died exactly as before and **no crash report
 * was written and no auto-relaunch was scheduled**, silently, on every API-25 device since
 * 2026-05-04.
 *
 * Measured on an API-25 Fire TV 2026-09-08: 21 of 21 app starts logged
 * `WebView: (lookup failed: NoSuchMethodError)` — via PersistentLog, which already caught
 * Throwable and is the only reason the throw was ever visible.
 *
 * ⚠️ RULE 9 — both assertions were shown RED against `catch (Exception)` before being recorded;
 * the injection and its failure are in X-status s5 cont.14.
 * ⚠️ This is a UNIT proof of the catch and the fallback. It is **not** a device proof that crash
 * reports now get written on API 25 — see the note in that status entry for what that needs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebViewVersionErrorTest {

    @Before
    fun setUp() {
        CrashHandler.currentWebViewPackageProvider = { throw NoSuchMethodError("getCurrentWebViewPackage") }
    }

    @After
    fun tearDown() {
        CrashHandler.currentWebViewPackageProvider = { android.webkit.WebView.getCurrentWebViewPackage() }
    }

    /**
     * 🔴 THE ORACLE. Pre-fix this did not return at all — the `NoSuchMethodError` escaped the
     * `catch (Exception)` and propagated to the caller, which on the real device was the crash
     * handler mid-report. A test asserting "returns a version string" passes in both worlds;
     * only "does not throw an Error" separates them.
     */
    @Test
    fun `an Error from the WebView lookup does not escape`() {
        var threw = false
        try {
            CrashHandler.getWebViewVersionInfo()
        } catch (t: Throwable) {
            threw = true
        }
        assertFalse(
            "NoSuchMethodError must be caught here — it is an Error, not an Exception, and the " +
                "caller is the crash handler",
            threw
        )
    }

    /** And it must still yield something usable for the report rather than dying quietly. */
    @Test
    fun `it degrades to a usable string`() {
        val result = CrashHandler.getWebViewVersionInfo()
        assertTrue("Must return a non-blank identifier for the crash report", result.isNotBlank())
    }
}
