package com.dashieapp.Dashie.halite.ha

import android.app.Activity
import android.content.Intent
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.ActivityOptionsCompat
import androidx.activity.result.contract.ActivityResultContract
import com.dashieapp.Dashie.halite.HaliteAuthManager
import com.dashieapp.Dashie.halite.HalitePreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Contract row "HA TOKEN RELAY", OUTBOUND half. Native's pending hassTokens are injected into an HA page only when the
 * blob's hassUrl is that page's origin. Samsung vc385 (VH, 10-12): a token queued for the VM (127.0.0.1:8080) went into
 * the .46:8123 iframe, because `isHaUrl` admits any :8123 page and the account-linked branch consumed it unchecked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaTokenInjectOriginTest {
    private lateinit var auth: HaliteAuthManager

    @Before fun up() {
        ShadowLog.clear()
        val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val launcher = object : ActivityResultLauncher<Intent>() {
            override fun launch(input: Intent, options: ActivityOptionsCompat?) {}
            override fun unregister() {}
            override fun getContract(): ActivityResultContract<Intent, *> = throw UnsupportedOperationException()
        }
        auth = HaliteAuthManager(activity, { WebView(activity) }, HalitePreferences(activity), launcher)
    }

    private fun blob(hassUrl: String?) = JSONObject().put("access_token", "vm-token").apply { if (hassUrl != null) put("hassUrl", hassUrl) }.toString()
    private fun drops() = ShadowLog.getLogs().filter { it.msg.startsWith("DROP: ha-tokens-inject") }.map { it.msg }

    @Test fun another_boxs_page_gets_nothing_and_the_tokens_stay_pending() {
        auth.setIframeTokenInjection(blob("http://127.0.0.1:8080"))
        assertNull(auth.takeIframeTokensFor("http://192.168.86.46:8123/lovelace/0"))
        assertTrue(auth.iframeTokenInjectionPending)
        assertTrue(drops().toString(), drops().any { it.startsWith("DROP: ha-tokens-inject-origin-mismatch") })
        // ...and the page they were queued for still gets them.
        assertEquals(blob("http://127.0.0.1:8080"), auth.takeIframeTokensFor("http://127.0.0.1:8080/lovelace/0"))
        assertFalse(auth.iframeTokenInjectionPending)
    }

    @Test fun control_the_same_origin_page_takes_them() {
        auth.setIframeTokenInjection(blob("http://192.168.86.46:8123"))
        assertEquals(blob("http://192.168.86.46:8123"), auth.takeIframeTokensFor("http://192.168.86.46:8123/dashboard-home?kiosk"))
        assertFalse(auth.iframeTokenInjectionPending)
        assertTrue(drops().isEmpty())
    }

    @Test fun tokens_without_hassUrl_are_not_injected() {
        auth.setIframeTokenInjection(blob(null))
        assertNull(auth.takeIframeTokensFor("http://192.168.86.46:8123/"))
        assertTrue(drops().any { it.startsWith("DROP: ha-tokens-inject-no-origin") })
    }

    @Test fun nothing_pending_is_null_and_silent() {
        assertNull(auth.takeIframeTokensFor("http://192.168.86.46:8123/"))
        assertTrue(drops().isEmpty())
    }
}
