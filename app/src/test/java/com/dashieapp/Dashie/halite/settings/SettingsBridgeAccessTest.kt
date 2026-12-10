package com.dashieapp.Dashie.halite.settings

import android.util.Log
import android.webkit.WebView
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The silent-drop sweep on the native Settings screens (BACKLOG 37 / need 139).
 *
 * 15 call sites across the family, calendar, music, video-feed and personality screens used to do
 * `SettingsActivity.webViewRef?.get() ?: return` — bail in total silence when they could not reach
 * JS. A screen that failed to load looked exactly like a screen with nothing to do, which is how
 * the native Account page could render empty from the JS route for a whole session with nothing in
 * the log (s183). Behaviour is unchanged here; the drop is now loud.
 *
 * **Rule 9 — shown RED before trusted:** removing the `Log.w` from `settingsWebViewOrDrop` (i.e.
 * restoring the silent bail these sites shipped with) reds `aMissingProviderIsALoudDrop`,
 * `aProviderThatReturnsNullIsALoudDrop` and `aMissingBridgeIsALoudDrop`; the resolver still returns
 * null, so the *behavioural* assertions stay green — which is the point, and is why the log
 * assertion has to exist separately.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsBridgeAccessTest {

    @Before
    fun setUp() {
        ShadowLog.clear()
        SettingsActivity.webViewProvider = null
        SettingsActivity.jsBridgeRef = null
    }

    @After
    fun tearDown() {
        SettingsActivity.webViewProvider = null
        SettingsActivity.jsBridgeRef = null
    }

    private fun warnings() =
        ShadowLog.getLogsForTag("SettingsBridge").filter { it.type == Log.WARN }

    private fun assertNamedDrop(site: String, lost: String) {
        val hit = warnings().firstOrNull { it.msg.contains("DROP:") && it.msg.contains(site) }
        assertNotNull(
            "expected a DROP: WARN naming $site — a silent bail is the defect this sweep exists " +
                "to remove; got ${warnings().size} warning(s)",
            hit
        )
        assertTrue(
            "the DROP must name the value that was lost, or the log cannot tell you what broke",
            hit!!.msg.contains(lost)
        )
    }

    // ── the injected null: no provider at all ───────────────────────
    @Test
    fun aMissingProviderIsALoudDrop() {
        val wv = settingsWebViewOrDrop("FamilySettings.saveFamilyMemberToJs", "the family member save")
        assertNull("behaviour is unchanged — the caller still bails", wv)
        assertNamedDrop("FamilySettings.saveFamilyMemberToJs", "the family member save")
    }

    /** The two causes must be DISTINGUISHABLE, or the marker cannot direct the next debugger. */
    @Test
    fun aMissingProviderSaysWhichOfTheTwoCausesToLookFor() {
        settingsWebViewOrDrop("SiteA", "a write")
        val msg = warnings().single { it.msg.contains("SiteA") }.msg
        assertTrue("must name the benign cause (Settings closing)", msg.contains("onDestroy"))
        assertTrue("must name the real defect (launch route never handed it over)", msg.contains("launched by a route"))
    }

    // ── the provider is set but the WebView is gone ─────────────────
    @Test
    fun aProviderThatReturnsNullIsALoudDrop() {
        SettingsActivity.webViewProvider = { null }
        val wv = settingsWebViewOrDrop("CalendarItemEditing", "a calendar toggle write")
        assertNull(wv)
        assertNamedDrop("CalendarItemEditing", "a calendar toggle write")
        assertTrue(
            "this cause must be distinguishable from the missing-provider one",
            warnings().single().msg.contains("provider returned null")
        )
    }

    // ── the bridge ──────────────────────────────────────────────────
    @Test
    fun aMissingBridgeIsALoudDrop() {
        val d = settingsDataDelegateOrDrop(
            "FamilySettings.wireFamilyBridgeCallbacks",
            "every family reply callback (members, saved, deleted, errors)"
        )
        assertNull(d)
        assertNamedDrop(
            "FamilySettings.wireFamilyBridgeCallbacks",
            "every family reply callback (members, saved, deleted, errors)"
        )
    }

    // ── negative control: the healthy path must stay SILENT ─────────
    /**
     * Without this, a resolver that logged unconditionally would pass every test above while
     * turning a normal settings session into a stream of false DROP markers — which trains people
     * to ignore the marker, the failure mode the whole sweep is trying to avoid.
     */
    @Test
    fun theHealthyPathLogsNothing() {
        val real = WebView(RuntimeEnvironment.getApplication())
        SettingsActivity.webViewProvider = { real }
        val wv = settingsWebViewOrDrop("FamilySettings.saveFamilyName", "the family name save")
        assertNotNull(wv)
        assertTrue("a successful resolve must be silent", warnings().isEmpty())
    }
}
