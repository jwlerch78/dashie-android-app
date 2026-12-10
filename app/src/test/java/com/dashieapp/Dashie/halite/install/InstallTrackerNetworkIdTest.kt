package com.dashieapp.Dashie.halite.install

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * D-377: the Dashie Kids STORE build registers its install with NO network id (a hash of the SSID/BSSID/gateway).
 * The family leg is the control: the same call, the same fingerprint, does send it - so the store leg cannot pass
 * against a generator that simply returned null.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InstallTrackerNetworkIdTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    // Mutation: drop the kidsStore check ⇒ the store leg reds; always null ⇒ the control reds.
    @Test fun theKidsStoreBuildSendsNoNetworkIdAndNeverReadsTheWifi() {
        var reads = 0
        val gen: (android.content.Context) -> String? = { reads++; "a1b2c3" }
        assertNull(InstallTracker.networkId(ctx, kidsStore = true, generate = gen))
        assertEquals("the WiFi is not even read", 0, reads)
        assertEquals("CONTROL: every other flavor sends it", "a1b2c3", InstallTracker.networkId(ctx, kidsStore = false, generate = gen))
    }

    // D-377 install ids (John 10-20: "ok to remove those ids as long as we can still see the downloads").
    // Mutations: send ANDROID_ID in the store build ⇒ red; send the Widevine id ⇒ red; per-install id in the family
    // app ⇒ the control reds.
    @Test fun theKidsStoreBuildSendsAPerInstallIdAndNoDeviceIdentifier() {
        var deviceReads = 0
        val dev = { deviceReads++; "real-android-id" }
        val anchor = { deviceReads++; "widevine-anchor" }
        val store = InstallTracker.installIds(kidsStore = true, androidId = dev, anchorId = anchor, perInstallId = { "install-uuid" })
        assertEquals(InstallTracker.Companion.InstallIds("install-uuid", null), store)
        assertEquals("neither device identifier is even read", 0, deviceReads)
        val family = InstallTracker.installIds(kidsStore = false, androidId = dev, anchorId = anchor, perInstallId = { "install-uuid" })
        assertEquals("CONTROL: every other flavor sends the device ids", InstallTracker.Companion.InstallIds("real-android-id", "widevine-anchor"), family)
    }

    // The id names an INSTALL: stable while the app's data lives, new after it is gone (an uninstall). Never ANDROID_ID.
    @Test fun thePerInstallIdIsStableWithinAnInstallAndNewAfterIt() {
        val first = InstallTracker(ctx).kidsInstallId()
        assertEquals("same install, same id", first, InstallTracker(ctx).kidsInstallId())
        assertEquals(36, first.length)
        ctx.getSharedPreferences("dashie_install", android.content.Context.MODE_PRIVATE).edit().clear().commit()   // uninstall
        org.junit.Assert.assertNotEquals("a reinstall is a new id (and a new download)", first, InstallTracker(ctx).kidsInstallId())
        val androidId = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        org.junit.Assert.assertNotEquals(androidId, first)
    }

    // 🔴 D-382 GATE (O + IR 10-20): the whole Kids STORE payload carries NO key a server writer can link to an account -
    // not the real ANDROID_ID, not a stable id, not a network fingerprint - measured on the PAYLOAD register-install gets,
    // with the device's real ids present. CONTROL: the family payload from the same device carries all three, and the
    // predicate names them. Mutations: send ANDROID_ID / the anchor / the fingerprint in the store build ⇒ red;
    // a predicate that names nothing ⇒ the control reds.
    @Test fun theKidsStorePayloadCarriesNoLinkableKeyAndTheFamilyPayloadDoes() {
        android.provider.Settings.Secure.putString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID, "a1b2c3d4e5f60718")
        val real = "a1b2c3d4e5f60718"
        val t = InstallTracker(ctx)
        val store = t.buildInstallData(kidsStore = true, readAnchorId = { "widevine-anchor" }, readNetworkId = { "net-hash" })!!
        assertEquals(emptyList<String>(), InstallTracker.linkableKeys(store, real))
        org.junit.Assert.assertNotEquals(real, store.androidId)
        assertEquals(36, store.androidId.length)
        val family = t.buildInstallData(kidsStore = false, readAnchorId = { "widevine-anchor" }, readNetworkId = { "net-hash" })!!
        assertEquals("CONTROL", listOf("android_id", "stable_device_id", "network_id"), InstallTracker.linkableKeys(family, real))
    }

    // The refusal is ENFORCED in registerIfNeeded, not left to the payload being right. Mutation: drop the check ⇒ red.
    @Test fun registerIfNeededRefusesALinkableStorePayload() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/install/InstallTracker.kt").readText()
        val body = src.substringAfter("fun registerIfNeeded()").substringBefore("private fun readAndroidId()")
        assertEquals(true, body.contains("if (BuildConfig.KIDS_STORE_BUILD) {") && body.contains("linkableKeys(data, readAndroidId())") &&
            body.indexOf("linkableKeys(") < body.indexOf("InstallRegistrationClient.register(data)"))
        assertEquals("the payload is built in one place", 1, Regex("(?<![A-Za-z])InstallData\\(").findAll(src).count())
    }

    @Test fun theDefaultIsThisVariantsStoreFlag() {
        val gen: (android.content.Context) -> String? = { "a1b2c3" }
        val expected = if (com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD) null else "a1b2c3"
        assertEquals(expected, InstallTracker.networkId(ctx, generate = gen))
    }

    // A second caller of NetworkFingerprint.generate would send the fingerprint around this guard.
    // Mutation: call NetworkFingerprint.generate(context) directly in registerIfNeeded again ⇒ red.
    @Test fun networkIdIsTheOnlyCallerOfTheFingerprint() {
        val callers = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { f -> f.readText().contains("NetworkFingerprint.generate(") || f.readText().contains("NetworkFingerprint::generate") }
            .map { it.name }.toList()
        assertEquals(listOf("InstallTracker.kt"), callers)
        val src = File("src/main/java/com/dashieapp/Dashie/halite/install/InstallTracker.kt").readText()
        assertEquals("only the guarded default names it", 1, Regex("NetworkFingerprint(\\.generate\\(|::generate)").findAll(src).count())
    }
}
