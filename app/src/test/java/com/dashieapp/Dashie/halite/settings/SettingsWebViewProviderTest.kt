package com.dashieapp.Dashie.halite.settings

import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The cause half of the Debbie Elmer defect (Fire TV, 2026-08-29): Settings held a STORED
 * `WeakReference` to the dashboard WebView, taken once at Control-Center-open time. On a
 * memory-tight device that referent is collectable while Settings is in front, so `.get()`
 * returned null, a bare `?: return` swallowed it, and calendar toggles silently never landed.
 *
 * These pin the invariant that makes both failure modes unrepresentable: **nothing is stored, so
 * there is nothing to go stale or be collected.**
 *
 * 🔻 **What these do NOT prove:** that a real WebView gets collected on a real Fire TV. GC is not
 * summonable from a unit test, and the reported symptom needs the device. This is the structural
 * half; the on-device oracle is the new `DROP: toggleCalendar` marker never appearing while
 * toggles land, which is a field/T check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("DEPRECATION")   // webViewRef is the thing under test; its deprecation is the BACKLOG-37 worklist
class SettingsWebViewProviderTest {

    private fun webView() = WebView(ApplicationProvider.getApplicationContext())

    @After
    fun tearDown() { SettingsActivity.webViewProvider = null }

    /**
     * 🔴 THE regression test, and the one that names the defect class: the accessor must FOLLOW
     * the provider, so it can never hand back an instance the app has moved on from.
     *
     * Fault-injected: restoring the stored form (assign a `WeakReference` once, read it later)
     * returns the FIRST WebView here and fails — which is precisely the stale mode.
     */
    @Test
    fun `the accessor follows the provider and cannot go stale`() {
        val first = webView()
        val second = webView()
        SettingsActivity.webViewProvider = { first }
        assertSame(first, SettingsActivity.webViewRef?.get())

        // The app moved on — a recreation, a re-auth re-point, anything.
        SettingsActivity.webViewProvider = { second }
        assertSame("must resolve LIVE, not replay what it was told once",
            second, SettingsActivity.webViewRef?.get())
    }

    /**
     * Debbie's actual mode: no recreation at all, the referent is simply gone. A provider that
     * cannot produce a WebView must yield null cleanly rather than a ref wrapping null.
     *
     * Fault-injected: wrapping unconditionally (`WeakReference(provider?.invoke())`) yields a
     * NON-null ref whose `.get()` is null — which reads as "we have a WebView" to any caller
     * doing `webViewRef?.let { … }`, and there are call sites shaped exactly like that.
     */
    @Test
    fun `a provider with no WebView yields null, not a ref wrapping null`() {
        SettingsActivity.webViewProvider = { null }
        assertNull(SettingsActivity.webViewRef)
    }

    /** No provider set at all (Settings opened by a path that never wired it) is also null. */
    @Test
    fun `no provider yields null`() {
        SettingsActivity.webViewProvider = null
        assertNull(SettingsActivity.webViewRef)
        assertNull(SettingsActivity.webViewProvider?.invoke())
    }

    /**
     * The happy path still hands back a usable WebView — the fix must not have made every caller
     * a no-op, which is the failure mode that would look like "the bug is fixed" while breaking
     * every settings screen.
     */
    @Test
    fun `a live provider still resolves`() {
        val wv = webView()
        SettingsActivity.webViewProvider = { wv }
        assertNotNull(SettingsActivity.webViewRef)
        assertSame(wv, SettingsActivity.webViewProvider?.invoke())
    }
}
