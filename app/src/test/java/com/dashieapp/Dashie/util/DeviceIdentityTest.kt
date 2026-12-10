package com.dashieapp.Dashie.util

import android.content.Context
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * **D-202 — the registration identity must not move when the anchor is minted.**
 *
 * ## The bug
 *
 * A reinstalled device registered as a BRAND-NEW device: its old `user_devices` row was orphaned
 * (still `is_active`, still holding the settings, shown to the household as a phantom) and the new
 * row arrived empty. The Hild household lost its photo source that way. Cause: registration read
 * `peek()`, which returns raw ANDROID_ID on a cold cache.
 *
 * ## The bug the FIX nearly shipped, which is what most of this file guards
 *
 * "Just call `stableId()` at registration" changes the answer for every device at once, because
 * `stableId()` writes the key `peek()` reads — a fleet-wide re-orphaning wearing a non-breaking
 * label. Worse, it would have tested clean: `DeviceInfoHelper.cachedStaticInfo` is a
 * process-lifetime var, so the flip only lands on the NEXT app start.
 *
 * So the invariant under test is: **freeze first, mint second, and the frozen id never moves.**
 *
 * ## 🔴 Why the mint is injected rather than real
 *
 * Robolectric has no Widevine, so `derive()` falls through to ANDROID_ID and the minted anchor
 * EQUALS what `peek()` already returned. Correct and reversed orderings then produce the same
 * value, and the obvious `assertEquals(peekBefore, frozen)` passes either way — a vacuous test, of
 * exactly the kind `DeviceIdentity`'s own header warns about ("a before/after comparison on an
 * upgraded device proves nothing on its own: it passes vacuously off the cache"). Injecting a mint
 * that writes a DISTINCT value reproduces the Widevine case, so the ordering becomes observable.
 *
 * The device half — that a real Widevine anchor is re-minted identically after `pm clear` — cannot
 * be reached from a JVM test at all and lives in
 * `.reference/20260930_D202_FRESH_DERIVE_RUNBOOK.md`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceIdentityTest {

    private lateinit var ctx: Context

    /** A stand-in for a Widevine derivation: 32 hex chars, and deliberately NOT the ANDROID_ID. */
    private val fakeWidevine = "abcdef0123456789abcdef0123456789"

    /** Mints like the real thing: writes the cache key, so `peek()` changes afterwards. */
    private val mintWidevine: (Context) -> String = { c ->
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ID, fakeWidevine).commit()
        fakeWidevine
    }

    private companion object {
        const val PREFS = "dashie_device_identity"
        const val KEY_ID = "stable_device_id"
        const val KEY_REG = "registration_device_id"
    }

    private fun prefs() = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The ANDROID_ID this fake device reports. 16 hex chars, like a real one. */
    private val androidId = "0123456789abcdef"

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        prefs().edit().clear().commit()
        // This file pins the FAMILY/staging identity. The Dashie Kids store seam has its own file
        // (DeviceIdentityKidsStoreTest); without this the KidsProd unit-test variant would run these legs against it.
        DeviceIdentity.kidsStore = false
        // ⚠️ Robolectric leaves ANDROID_ID UNSET, and the first run of this file proved why that
        // matters: `peek()` returned "", `derive()` fell past the ANDROID_ID branch to SYNTHETIC,
        // and three legs failed for an environment reason with nothing wrong in the code. An
        // unset ANDROID_ID is not the state any real device is in, so testing against it would
        // have been testing a device that does not exist.
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ANDROID_ID, androidId)
    }

    // ── 🔴 THE CENTREPIECE ──────────────────────────────────────────────────

    /**
     * COLD CACHE. The device registers under ANDROID_ID today; minting must not change that.
     * Reverse the two lines in `registrationId` and this is the leg that goes red.
     */
    @Test
    fun coldCache_frozenIdSurvivesTheMint() {
        val beforeAnyMint = DeviceIdentity.peek(ctx)
        assertEquals("precondition: a cold cache peeks the raw ANDROID_ID", androidId, beforeAnyMint)

        val frozen = DeviceIdentity.registrationId(ctx, mintWidevine)

        assertEquals("the frozen id must be what the device registered under BEFORE the mint",
            beforeAnyMint, frozen)
        assertNotEquals("and must NOT be the newly minted anchor", fakeWidevine, frozen)
    }

    /**
     * 🔴 NO DISPLAY CALLER FLIPS WHEN THE ANCHOR IS MINTED.
     *
     * ⚠️ THIS TEST ASSERTED THE OPPOSITE UNTIL 2026-09-30 AND WAS ENCODING A REAL DEFECT. It read
     * `assertEquals(fakeWidevine, peek(ctx))` — "peek now follows the freshly minted anchor" —
     * which was true of the code as first written, and was a bug: ~20 callers still read through
     * `peek()`, and several key CLOUD RECORDS by the value (KioskSessionProvisioner,
     * KioskJwtRefresher, ScheduleCloudMirror, FamilyAlertNotifier, SendspinSettings,
     * VideoFeedPreferences, SampleUploader, HaLocalSttStage, the HA voice endpoint ids). Minting
     * would have flipped every one of them from ANDROID_ID to the 32-char anchor and orphaned the
     * records keyed on the old value — D-202 reproduced in the kiosk-session, schedule, video-feed
     * and voice-endpoint tables by the fix for D-202.
     *
     * `peek()` now returns the frozen id first, so the value every caller sees never moves.
     * Found while building the accessor lint; the assertion was rewritten to the intended
     * invariant rather than the observed one.
     */
    @Test
    fun mintingDoesNotChangeWhatAnyPeekCallerSees() {
        val beforeAnyMint = DeviceIdentity.peek(ctx)
        val frozen = DeviceIdentity.registrationId(ctx, mintWidevine)

        assertEquals("the anchor really was minted into the cache key",
            fakeWidevine, prefs().getString(KEY_ID, null))
        assertEquals("yet every peek caller still sees the pre-mint value",
            beforeAnyMint, DeviceIdentity.peek(ctx))
        assertNotEquals("and specifically NOT the anchor", fakeWidevine, DeviceIdentity.peek(ctx))
        assertEquals("registration agrees with them", frozen, DeviceIdentity.peek(ctx))
    }

    /** The anchor is still reachable — it is separated from `peek()`, not hidden. */
    @Test
    fun theAnchorIsStillAvailableToCallersThatWantIt() {
        DeviceIdentity.registrationId(ctx, mintWidevine)

        assertEquals(fakeWidevine, DeviceIdentity.anchorId(ctx))
        assertNotEquals(DeviceIdentity.peek(ctx), DeviceIdentity.anchorId(ctx))
    }

    /**
     * WARM CACHE — the ~58 devices already registering under a 32-char id. They must keep it;
     * freezing ANDROID_ID for them would orphan them just as surely, in the other direction.
     */
    @Test
    fun warmCache_freezesTheExistingAnchorNotAndroidId() {
        prefs().edit().putString(KEY_ID, fakeWidevine).commit()

        val frozen = DeviceIdentity.registrationId(ctx, mintWidevine)

        assertEquals(fakeWidevine, frozen)
    }

    /** Written once. A second call must never re-freeze, whatever the cache has done since. */
    @Test
    fun theFrozenIdIsNeverRewritten() {
        val first = DeviceIdentity.registrationId(ctx, mintWidevine)
        prefs().edit().putString(KEY_ID, "ffffffffffffffffffffffffffffffff").commit()

        assertEquals(first, DeviceIdentity.registrationId(ctx, mintWidevine))
        assertEquals(first, prefs().getString(KEY_REG, null))
    }

    // ── The anchor ──────────────────────────────────────────────────────────

    /**
     * 🔴 A SYNTHETIC ANCHOR IS WITHHELD. `synthetic()` is MANUFACTURER_MODEL_DEVICE, so two
     * identical tablets share it. Adoption is scoped by account, so cross-household merging can't
     * happen — but two same-model tablets in ONE household would adopt each other's row, which is
     * the settings-loss failure this change exists to stop, reintroduced by the change.
     */
    @Test
    fun aSyntheticAnchorIsNeverOffered() {
        prefs().edit().putString(KEY_ID, "${DeviceIdentity.SYNTHETIC_PREFIX}deadbeef").commit()

        assertNull(DeviceIdentity.anchorId(ctx))
    }

    /** Two same-model devices must not present each other an adoption key. The leg O asked for. */
    @Test
    fun twoSameModelDevicesCannotAdoptEachOther() {
        val synthetic = "${DeviceIdentity.SYNTHETIC_PREFIX}0011223344556677"
        prefs().edit().putString(KEY_ID, synthetic).commit()
        val deviceA = DeviceIdentity.anchorId(ctx)

        prefs().edit().clear().putString(KEY_ID, synthetic).commit()   // the identical sibling
        val deviceB = DeviceIdentity.anchorId(ctx)

        assertNull("same-model siblings share this id, so neither may offer it", deviceA)
        assertNull(deviceB)
    }

    /** A non-synthetic anchor IS offered — ANDROID_ID is unique per device, so adopting on it is safe. */
    @Test
    fun aNonSyntheticAnchorIsOffered() {
        prefs().edit().putString(KEY_ID, fakeWidevine).commit()

        assertEquals(fakeWidevine, DeviceIdentity.anchorId(ctx))
    }

    // ── Coverage instrument ─────────────────────────────────────────────────

    /**
     * An install whose anchor predates the source key cannot be classified after the fact, because
     * `stableId()` never re-derives. UNKNOWN is the honest answer and must never be read as
     * WIDEVINE — coverage would otherwise be overstated exactly where it is weakest.
     */
    @Test
    fun aLegacyCacheReportsUnknownNotWidevine() {
        prefs().edit().putString(KEY_ID, fakeWidevine).commit()   // no source recorded

        assertEquals(DeviceIdentity.Source.UNKNOWN, DeviceIdentity.anchorSource(ctx))
    }

    /** A real mint records its path. Robolectric has no Widevine, so this is the ANDROID_ID leg. */
    @Test
    fun aFreshMintRecordsItsSource() {
        DeviceIdentity.stableId(ctx)

        assertEquals(DeviceIdentity.Source.ANDROID_ID, DeviceIdentity.anchorSource(ctx))
    }

    // ── Control: peek must still never write ────────────────────────────────

    /**
     * 🔴 POSITIVE CONTROL for the whole file. If `peek()` minted, every test above would pass for
     * the wrong reason — and the display call sites (footer, diagnostics, telemetry) would be
     * deciding device identity as a side effect of rendering.
     */
    @Test
    fun peekStillNeverWrites() {
        DeviceIdentity.peek(ctx)

        assertNull(prefs().getString(KEY_ID, null))
        assertNull(prefs().getString(KEY_REG, null))
    }
}
