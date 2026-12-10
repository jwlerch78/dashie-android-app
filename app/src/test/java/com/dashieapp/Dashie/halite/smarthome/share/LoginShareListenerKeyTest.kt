package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A Smart Home tablet registers its key from the boot-time [LoginShareListener.sync], not only from Settings → Smart Home
 * (which also scans the LAN). Found on the relay's first device leg (10-16): with Smart Home on and an account, nothing
 * on the boot path registered the key, so no phone could seal an offer to the tablet.
 * Mutation: drop the registerKey call in sync ⇒ the first leg reddens; drop the Smart Home or account condition ⇒ a
 * control leg reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginShareListenerKeyTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var registered = 0
    private val original = LoginShareListener.registerKey

    @Before fun hook() { LoginShareListener.registerKey = { registered++; true } }
    @After fun restore() { LoginShareListener.registerKey = original }

    private fun state(smartHome: Boolean, jwt: String, userId: String) {
        SmartHomePreferences(ctx).enabled = smartHome
        ConnectionPreferences(ctx).supabaseJwt = jwt
        ConnectionPreferences(ctx).supabaseUserId = userId
    }

    @Test fun smart_home_on_with_an_account_registers_the_key_on_sync() {
        state(true, "jwt", "owner-1")
        LoginShareListener.sync(ctx)
        assertEquals(1, registered)
    }

    @Test fun control_smart_home_off_registers_nothing() {
        state(false, "jwt", "owner-1")
        LoginShareListener.sync(ctx)
        assertEquals(0, registered)
    }

    @Test fun control_no_account_registers_nothing() {
        state(true, "", "")
        LoginShareListener.sync(ctx)
        assertEquals(0, registered)
    }
}
