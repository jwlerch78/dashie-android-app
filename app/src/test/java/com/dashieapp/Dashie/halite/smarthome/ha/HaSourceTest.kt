package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.auth.HaOAuthClient
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.HaConfigured
import com.dashieapp.Dashie.halite.preferences.scope.SignOutRule
import com.dashieapp.Dashie.halite.preferences.scope.SignOutScopeManifest
import com.dashieapp.Dashie.halite.preferences.scope.StoreDecl
import com.dashieapp.Dashie.webview.delegates.JsBridgeSmartHomeDelegate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * HC 11-11 Part B (O-approved, 4 conditions). An HA connection without full HA. The test that matters most is the first:
 * `haEnabled` DEFAULTS TRUE, so a link that wrote the existing HA keys would flip this tablet to the HA dashboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaSourceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val conn = ConnectionPreferences(ctx)
    private val link = HaLink(ctx)
    private var clock = 1_000_000L
    private val timed = HaLink(ctx) { clock }

    @Before fun fresh() {
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        link.clear("test")
    }
    @After fun down() { link.clear("test") }

    /** 🔴 The trap. A never-set-up tablet (haEnabled at its TRUE default) links HA: still not full HA, widget still own_button. */
    @Test fun linking_never_touches_the_full_ha_keys_so_the_tablet_never_flips_to_the_ha_dashboard() {
        val before = Triple(conn.haUrl, conn.haBaseUrl, conn.haAccessToken)
        assertTrue("the default this guards against", conn.haEnabled)
        link.store("http://192.168.50.10:8123", "a", "r", 1800)
        assertEquals(before, Triple(conn.haUrl, conn.haBaseUrl, conn.haAccessToken))
        assertFalse(HaConfigured.of(conn))
        assertEquals(HaSource.Kind.LINK, HaSource.kind(conn, link))
        assertEquals(JsBridgeSmartHomeDelegate.OWN_BUTTON,
            JsBridgeSmartHomeDelegate.mode("beta", HaConfigured.of(conn), smartHomeEnabled = true, isKidTablet = false))
    }

    @Test fun precedence_full_then_link_then_none() {
        assertEquals(HaSource.Kind.NONE, HaSource.kind(conn, link))
        assertFalse(HaSource.available(conn, link))
        link.store("http://ha.local:8123", "a", "r", 1800)
        assertEquals(HaSource.Kind.LINK, HaSource.kind(conn, link))
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        assertEquals(HaSource.Kind.FULL, HaSource.kind(conn, link))
    }

    /** HC 11-13 (John): Smart Home and the HA dashboard are independent, so full HA OR a link puts HA devices in Smart Home. */
    @Test fun connection_mode_is_any_ha_sign_in_full_or_link() {
        assertTrue(HaSource.connectionMode(HaSource.Kind.LINK))
        assertTrue(HaSource.connectionMode(HaSource.Kind.FULL))
        assertFalse(HaSource.connectionMode(HaSource.Kind.NONE))
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        assertTrue(HaSource.connectionMode(conn, link))
        conn.haEnabled = false
        assertFalse("no full HA and no link: nothing", HaSource.connectionMode(conn, link))
    }

    /** Condition 3, linked → full: the link is CLEARED, the dashboard's sign-in is used. */
    @Test fun turning_full_ha_on_clears_the_link_and_uses_the_dashboards_sign_in() {
        link.store("http://ha.local:8123", "a", "r", 1800)
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        val creds = HaSource.credentials(ctx, conn, link, full = { "http://192.168.50.10:8123" to "dash" })
        assertEquals("http://192.168.50.10:8123" to "dash", creds)
        assertFalse("no live refresh token left without a reader", link.signedIn)
    }

    /** Condition 3, full → off: no link was kept, so nothing; connecting afterwards works. */
    @Test fun turning_full_ha_off_leaves_no_sign_in_until_connected() {
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        HaSource.credentials(ctx, conn, link, full = { "x" to "y" })
        conn.haEnabled = false
        assertNull(HaSource.credentials(ctx, conn, link, full = { error("full HA is off") }))
        link.store("http://ha.local:8123", "a", "r", 1800)
        assertEquals("http://ha.local:8123" to "a", HaSource.credentials(ctx, conn, link, full = { error("full HA is off") }))
    }

    @Test fun the_link_refreshes_an_expired_token_and_a_refused_refresh_reads_signed_out() {
        timed.store("http://ha.local:8123/x?y", "old", "r1", 1800)
        assertEquals("http://ha.local:8123", timed.url)
        assertEquals("ha.local", timed.host)
        assertEquals("http://ha.local:8123" to "old", timed.credentialsSync { _, _ -> error("fresh: no refresh") })
        clock += 1800_000
        assertEquals("http://ha.local:8123" to "new", timed.credentialsSync { b, r ->
            assertEquals("http://ha.local:8123" to "r1", b to r); HaOAuthClient.Result.Success("new", "", 1800) })
        clock += 1800_000
        assertNull(timed.credentialsSync { _, _ -> HaOAuthClient.Result.HttpError(400, null) })
    }

    @Test fun an_address_that_is_not_http_is_refused() {
        assertEquals("", HaLink.normalise("ha.local"))
        assertEquals("", HaLink.normalise("ftp://ha.local"))
        assertEquals("https://ha.example.com", HaLink.normalise("https://ha.example.com/lovelace/0"))
    }

    /** DELIBERATE (O 11-11): sign-out KEEPS the house's HA connection, like dashie_api_prefs. Flip this leg only on John's word. */
    @Test fun sign_out_keeps_the_ha_connection_on_purpose() {
        val decl = SignOutScopeManifest.STORES.single { it.name == HaLink.FILE }
        assertEquals(SignOutRule.KEEP, (decl as StoreDecl.WholeFile).rule)
        val precedent = SignOutScopeManifest.STORES.single { it.name == "dashie_api_prefs" } as StoreDecl.WholeFile
        assertEquals("the same credential class, the same policy", precedent.rule, decl.rule)
    }

    /** KEEP is only acceptable because Disconnect clears it (O 11-11). The Connections row calls exactly this. */
    @Test fun disconnect_clears_every_part_of_the_link() {
        link.store("http://ha.local:8123", "a", "r", 1800)
        link.clear("disconnect")
        assertFalse(link.signedIn)
        assertEquals("", link.url)
        assertNull(link.credentialsSync { _, _ -> error("nothing to refresh") })
        assertTrue(ctx.getSharedPreferences(HaLink.FILE, Context.MODE_PRIVATE).all.isEmpty())
    }
}
