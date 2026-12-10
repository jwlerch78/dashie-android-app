package com.dashieapp.Dashie.halite.lock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/**
 * A4 Part 2 (KS 10-11): the tablet reports "Display over other apps" to the account on every resume, whatever the
 * lock mode, and only when it changed. The key/field shape is also read by device-state-report.test.ts 'contract 195'.
 * Mutation: drop the `json == lastJson` early return => the repeat leg goes red (3 sends, not 2).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayPermissionReporterTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val sent = mutableListOf<String>()

    @Before fun setUp() { OverlayPermissionReporter.resetForTest(); OverlayPermissionReporter.sink = { sent += it } }
    @After fun tearDown() { OverlayPermissionReporter.resetForTest() }

    private fun granted(json: String) = JSONObject(json).getJSONObject("overlayPermission").getBoolean("granted")

    @Test
    fun reportsTheRealPermission_onEveryChange_andNotOnARepeat() {
        ShadowSettings.setCanDrawOverlays(false)
        OverlayPermissionReporter.check(ctx, "boot")
        OverlayPermissionReporter.check(ctx, "resume")       // unchanged: not re-sent
        ShadowSettings.setCanDrawOverlays(true)
        OverlayPermissionReporter.check(ctx, "back from Settings")
        assertEquals(listOf(false, true), sent.map(::granted))
        assertEquals(sent.last(), OverlayPermissionReporter.latest())
    }

    @Test
    fun beforeTheSinkIsWired_theCheckIsKeptFor_getOverlayPermission() {
        OverlayPermissionReporter.sink = null
        assertEquals("", OverlayPermissionReporter.latest())
        OverlayPermissionReporter.report(false, "boot, page not wired yet")
        assertEquals("""{"overlayPermission":{"granted":false}}""", OverlayPermissionReporter.latest())
    }
}
