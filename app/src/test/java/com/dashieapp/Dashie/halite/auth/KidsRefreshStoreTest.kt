package com.dashieapp.Dashie.halite.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * KidsRefreshStore with a SOFTWARE AES key (the AndroidKeyStore path is device-proven). Every negative is paired with
 * an open that would fail if the store rejected everything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsRefreshStoreTest {
    private lateinit var ctx: Context
    private fun aes(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun prefs() = ctx.getSharedPreferences(KidsRefreshStore.FILE, Context.MODE_PRIVATE)

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        prefs().edit().clear().commit()
    }

    @Test fun `write then read returns the token and its device id`() {
        val key = aes()
        val store = KidsRefreshStore(prefs(), { key }, {})
        assertTrue(store.write("dkr_abc", "82b955fe-uuid"))
        assertEquals(KidsRefreshStore.Credential("dkr_abc", "82b955fe-uuid"), store.read())
    }

    @Test fun `the token is never stored in the clear`() {
        val key = aes()
        KidsRefreshStore(prefs(), { key }, {}).write("dkr_secretvalue", "dev")
        val raw = prefs().getString(KidsRefreshStore.SLOT, "")!!
        assertFalse(raw.contains("secretvalue"))
        assertTrue(raw.contains("\"alg\":\"A256GCM\""))
    }

    @Test fun `an invalidated key reads as NO credential, clears the blob and drops the key once`() {
        KidsRefreshStore(prefs(), { aes() }, {}).write("dkr_abc", "dev")   // sealed under a key that is now gone
        var dropped = 0
        val store = KidsRefreshStore(prefs(), { aes() }, { dropped++ })     // a different key: unseal must fail
        assertNull(store.read())
        assertEquals(1, dropped)
        assertFalse(prefs().contains(KidsRefreshStore.SLOT))
        assertNull(store.read())                                            // second read: nothing left, no second drop
        assertEquals(1, dropped)
    }

    @Test fun `no Keystore key at all means no credential and no write, never a throw`() {
        val store = KidsRefreshStore(prefs(), { null }, {})
        assertFalse(store.write("dkr_abc", "dev"))
        assertNull(store.read())
    }

    @Test fun `a Keystore that is briefly unavailable keeps the stored credential (KS 11-09)`() {
        // Only an unseal failure is proof the key is gone. A null key can be transient, and clearing on it would
        // re-create the sign-out this store exists to remove.
        val key = aes()
        KidsRefreshStore(prefs(), { key }, {}).write("dkr_abc", "dev")
        var dropped = 0
        assertNull(KidsRefreshStore(prefs(), { null }, { dropped++ }).read())
        assertEquals(0, dropped)
        assertEquals(KidsRefreshStore.Credential("dkr_abc", "dev"), KidsRefreshStore(prefs(), { key }, {}).read())
    }

    @Test fun `a blob moved to another slot does not open (AAD bound)`() {
        val key = aes()
        val plain = """{"token":"dkr_a","deviceId":"d"}""".toByteArray()
        val blob = KidsRefreshSealer.seal(plain, key, "another/slot".toByteArray())
        prefs().edit().putString(KidsRefreshStore.SLOT, blob).commit()
        assertNull(KidsRefreshStore(prefs(), { key }, {}).read())
    }

    @Test fun `a malformed token or blank device id is refused`() {
        val key = aes()
        val store = KidsRefreshStore(prefs(), { key }, {})
        assertFalse(store.write("eyJ.jwt.shaped", "dev"))
        assertFalse(store.write("dkr_abc", " "))
        assertNull(store.read())
    }

    @Test fun `clear forgets it`() {
        val key = aes()
        val store = KidsRefreshStore(prefs(), { key }, {})
        store.write("dkr_abc", "dev")
        assertTrue(store.clear())
        assertNull(store.read())
    }
}
