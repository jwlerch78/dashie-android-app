package com.dashieapp.Dashie.util

import android.content.Context
import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Dashie Kids STORE build: one random per-install id, and no hardware id leaves the tablet (John 10-23, D-B; IR-W7).
 *
 * Mutations: drop the `kidsStore` branch in deriveWithSource -> the "not the ANDROID_ID" leg reds (Robolectric has no
 * Widevine, so the hardware path answers ANDROID_ID); drop it in peek -> the cold-peek leg reds; answer the raw value in
 * androidIdForSend -> the send leg reds. CONTROL: kidsStore=false answers ANDROID_ID exactly as today.
 * FLOOR: the decision on a JVM. That register_device actually carries these values is the vc462 device read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceIdentityKidsStoreTest {
    private lateinit var ctx: Context
    private val androidId = "0123456789abcdef"
    private fun clear() = ctx.getSharedPreferences("dashie_device_identity", Context.MODE_PRIVATE).edit().clear().commit()

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        clear()
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ANDROID_ID, androidId)
        DeviceIdentity.kidsStore = true
    }

    @After fun tearDown() { DeviceIdentity.kidsStore = com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD }

    @Test fun `every accessor answers ONE id, and it is not the ANDROID_ID`() {
        val reg = DeviceIdentity.registrationId(ctx)
        assertEquals(reg, DeviceIdentity.stableId(ctx))
        assertEquals(reg, DeviceIdentity.anchorId(ctx))
        assertEquals(reg, DeviceIdentity.peek(ctx))
        assertEquals(reg, StableDeviceId.read(ctx))   // CrashReportUploader.kt:32 and ~20 cloud-keyed callers
        assertNotEquals(androidId, reg)
        assertTrue("32 hex", Regex("^[0-9a-f]{32}$").matches(reg))
        assertEquals(DeviceIdentity.Source.INSTALL, DeviceIdentity.anchorSource(ctx))
    }

    @Test fun `a cold peek never falls back to ANDROID_ID`() {
        val first = DeviceIdentity.peek(ctx)
        assertNotEquals(androidId, first)
        assertEquals("cached for the install's life", first, DeviceIdentity.peek(ctx))
    }

    @Test fun `random per install - a fresh store mints a different id`() {
        val a = DeviceIdentity.registrationId(ctx)
        clear()
        assertNotEquals(a, DeviceIdentity.registrationId(ctx))
    }

    @Test fun `no raw ANDROID_ID is handed to a sender`() = assertEquals("", DeviceIdentity.androidIdForSend(ctx))

    @Test fun `CONTROL - outside the store build the ids are today's`() {
        DeviceIdentity.kidsStore = false
        clear()
        assertEquals(androidId, DeviceIdentity.peek(ctx))
        assertEquals(androidId, DeviceIdentity.androidIdForSend(ctx))
    }

    @Test fun `every direct ANDROID_ID reader that sends goes through the seam (source pin)`() {
        fun src(p: String) = java.io.File("src/main/java/com/dashieapp/Dashie/$p").readText()
        assertTrue(src("webview/delegates/JsBridgeSubscriptionDelegate.kt").contains("DeviceIdentity.androidIdForSend(context)"))
        assertTrue(src("api/handlers/DeviceInfoHandler.kt").contains("DeviceIdentity.androidIdForSend(context)"))
    }
}
