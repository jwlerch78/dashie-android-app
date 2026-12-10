package com.dashieapp.Dashie.webview

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * D-512: DashieWebView is the THIRD consultation point of KidsOutboundPolicy - every NATIVE load on the main WebView
 * passes it (O c25060f1d). On a real DashieWebView, so the override itself is under test, not only the decision table.
 * Run on a Kids variant: `:app:testDashieKidsProdReleaseUnitTest --tests '*DashieWebViewKidsNavTest*'`. On a family
 * variant the Kids legs are SKIPPED (assumeTrue), which is NOT a pass; the family CONTROL runs there instead.
 * Mutations: delete the loadUrl override -> the foreign leg reds (the positive control, O's condition 1); refuse the app
 * host -> the ALLOW leg reds (condition 2: a chokepoint that bricks Kids is the failure mode, not a leak).
 * FLOOR: Robolectric's WebView records what reached super.loadUrl; it is not a device. NOT proof of the device walk.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashieWebViewKidsNavTest {
    private fun view() = DashieWebView(ApplicationProvider.getApplicationContext())
    private val appPage = BuildConfig.DASHIE_URL.trimEnd('/') + "/kid/app.html"

    @Test fun `Kids - a foreign page loaded from native code never reaches the WebView`() {
        assumeTrue("Kids variant only", BuildConfig.KIDS_APP)
        val wv = view()
        wv.loadUrl("https://example.com/")
        wv.loadUrl("https://example.com/h", mutableMapOf("X" to "1"))
        wv.loadDataWithBaseURL("https://example.com/", "<p>x</p>", "text/html", "UTF-8", null)
        assertNull("nothing foreign loaded", shadowOf(wv).lastLoadedUrl)
        assertNull("no foreign base URL", shadowOf(wv).lastLoadDataWithBaseURL)
    }

    @Test fun `Kids - the app's own pages and blank frames still load (ALLOW, asserted not inferred)`() {
        assumeTrue("Kids variant only", BuildConfig.KIDS_APP)
        val wv = view()
        wv.loadUrl(appPage)
        assertEquals(appPage, shadowOf(wv).lastLoadedUrl)
        wv.loadUrl("about:blank")
        assertEquals("about:blank", shadowOf(wv).lastLoadedUrl)
    }

    @Test fun `CONTROL - the family app loads any URL it is given, unchanged`() {
        assumeTrue("family variant only", !BuildConfig.KIDS_APP)
        val wv = view()
        wv.loadUrl("https://example.com/")
        assertEquals("https://example.com/", shadowOf(wv).lastLoadedUrl)
    }
}
