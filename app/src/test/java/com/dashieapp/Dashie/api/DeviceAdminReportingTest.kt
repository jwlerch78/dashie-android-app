package com.dashieapp.Dashie.api

import android.content.ComponentName
import android.content.Context
import android.app.admin.DevicePolicyManager
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.api.handlers.DeviceInfoHandler
import com.dashieapp.Dashie.halite.DashieDeviceAdminReceiver
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * GitHub issue **#5** (stranger-filed off the Reddit post, 2026-09-06):
 * `?cmd=deviceInfo` reported `isDeviceAdmin: false` / `isDeviceOwner: false` on **every** device,
 * because both were the literals `false`.
 *
 * ## Why this is worth a test rather than "it is obviously right now"
 *
 * The old lines were **`put("isDeviceAdmin", false)  // HA binary_sensor expects this`** — a comment
 * naming what the field is for, above a value answering a different question. That shape survives
 * review precisely because it looks deliberate, and nothing could ever have failed: the field was a
 * constant, so it agreed with itself forever. `deviceInfo` is polled by Home Assistant every 30–60 s
 * and feeds a `binary_sensor`, so a kiosk provisioned as Device Owner still published "not device
 * admin" to every HACS user's dashboard.
 *
 * ## What is asserted, and where
 *
 * At the **seam that lied**: the JSON that leaves `handleDeviceInfo`. Not `DeviceAdminHelper` —
 * the helper was always correct and is already used correctly at
 * `ScreenHardwareController.kt:42`; testing it would pass on the broken build and prove nothing.
 * The property is that the published fields **track the real device state in both directions**,
 * which is the one thing two hardcoded `false`s cannot do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceAdminReportingTest {

    /**
     * `DashieApiCallbacks` has 117 members, so this is a [java.lang.reflect.Proxy] over the REAL
     * interface — same technique as `RebootDeviceOutcomeTest`, and for the same reason: a
     * hand-written stub of 117 methods rots the first time someone adds a callback.
     *
     * Unlike that test it must NOT throw on unexpected calls — `handleDeviceInfo` legitimately
     * consults many callbacks (lock states, kiosk mode, …). It answers each with a type-appropriate
     * default, which is safe here because none of them is what this test is about.
     */
    private fun fakeCallbacks(): DashieApiCallbacks =
        java.lang.reflect.Proxy.newProxyInstance(
            DashieApiCallbacks::class.java.classLoader,
            arrayOf(DashieApiCallbacks::class.java)
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE, java.lang.Boolean::class.java -> false
                java.lang.Integer.TYPE, java.lang.Integer::class.java -> 0
                java.lang.Long.TYPE, java.lang.Long::class.java -> 0L
                java.lang.Float.TYPE, java.lang.Float::class.java -> 0f
                java.lang.Double.TYPE, java.lang.Double::class.java -> 0.0
                String::class.java -> ""
                java.lang.Void.TYPE -> null
                // `handleDeviceInfo` DEREFERENCES several of these, so `null` is not a safe
                // default — every leg would die on an NPE that has nothing to do with what is
                // being tested. Empty-but-real values, by kind rather than one name at a time.
                RtspConfig::class.java -> RtspConfig(0, 0, 0, 0, 0, false)
                else -> when {
                    java.util.List::class.java.isAssignableFrom(method.returnType) -> emptyList<Any>()
                    java.util.Set::class.java.isAssignableFrom(method.returnType) -> emptySet<Any>()
                    java.util.Map::class.java.isAssignableFrom(method.returnType) -> emptyMap<Any, Any>()
                    java.util.Collection::class.java.isAssignableFrom(method.returnType) -> emptyList<Any>()
                    else -> null
                }
            }
        } as DashieApiCallbacks

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun deviceInfo(context: Context): JSONObject {
        val res: NanoHTTPD.Response =
            DeviceInfoHandler(context, fakeCallbacks(), 2323).handleDeviceInfo(mapOf("type" to "json"))
        return JSONObject(res.data.readBytes().toString(Charsets.UTF_8))
    }

    private fun admin(context: Context) = ComponentName(context, DashieDeviceAdminReceiver::class.java)

    @Test fun `a device with neither reports false — the negative control`() {
        // Not a formality: the previous behaviour was false/false, so if the fix over-corrected to
        // "always true" every leg below would still pass while the field stayed just as useless.
        val json = deviceInfo(context())

        assertEquals("a plain device must still report not-admin", false, json.getBoolean("isDeviceAdmin"))
        assertEquals("a plain device must still report not-owner", false, json.getBoolean("isDeviceOwner"))
    }

    @Test fun `an ACTIVE device admin is reported as admin`() {
        val context = context()
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setActiveAdmin(admin(context))

        val json = deviceInfo(context)

        assertTrue(
            "THE DEFECT. Device Admin is active on this device and deviceInfo still published " +
                "isDeviceAdmin=false — this is the value Home Assistant's binary_sensor shows.",
            json.getBoolean("isDeviceAdmin")
        )
    }

    @Test fun `a DEVICE OWNER is reported as owner`() {
        val context = context()
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(admin(context))

        val json = deviceInfo(context)

        assertTrue(
            "THE DEFECT, and the case the reporter is in: a kiosk PROVISIONED as Device Owner " +
                "published isDeviceOwner=false to every HA dashboard polling this endpoint.",
            json.getBoolean("isDeviceOwner")
        )
    }
}
