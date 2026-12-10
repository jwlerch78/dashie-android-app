package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROW 68 — a device-side STT/TTS edit is a PER-DEVICE OVERRIDE, not an account-wide default.
 *
 * John, 2026-08-25, verbatim: *"update on tablet should be local only and not an account-wide
 * default update."* Contract:
 * `.reference/build-plans/20260827_ROW68_DEVICE_EDIT_OVERRIDE_CONTRACT.md` (Thread B).
 *
 * What this pins, and why each half is load-bearing rather than decorative:
 *
 * 1. **The three leaves are classified, not exempt.** Putting one back in `SYNC_EXEMPT` silently
 *    restores the household write — the notifier stops dispatching and the edit rides
 *    `ACTION_AI_VOICE_SETTINGS_CHANGED` to `user_settings` again. That regression is invisible on
 *    the device (the edit still "works", it just also changes every other tablet), which is exactly
 *    the kind that needs a static guard rather than a device leg.
 *
 * 2. **The two `ha*_engine` keys stay exempt.** Row 68 is THREE keys, not five. They are exempt for
 *    a *different* reason — console→native push only, no device-side edit path to re-route — so
 *    "finishing the job" by classifying them would create a dispatch for an edit that cannot happen
 *    and imply a device-origin story that is false.
 *
 * 3. **The two sets stay disjoint and total.** Check F′(b) requires every `KEY_*` to be either
 *    classified or exempt; a key in BOTH is ambiguous, and moving keys between the sets is the one
 *    operation that can break either property.
 */
class Row68DeviceOverrideClassificationTest {

    private val overrideLeaves = listOf("stt_provider", "tts_provider", "ha_tts_voice")

    @Test
    fun `the three override leaves dispatch the voice category`() {
        for (k in overrideLeaves) {
            assertEquals(
                "$k must route through SettingsSyncNotifier (→ user_devices), not the account broadcast",
                "voice", SettingsSyncNotifier.PREF_KEY_TO_CATEGORY[k]
            )
        }
    }

    @Test
    fun `the three override leaves are no longer sync-exempt`() {
        for (k in overrideLeaves) {
            assertFalse(
                "$k back in SYNC_EXEMPT silently restores the household-wide write John ruled against",
                SettingsSyncNotifier.SYNC_EXEMPT.contains(k)
            )
        }
    }

    @Test
    fun `the ha engine ids stay exempt — row 68 is three keys, not five`() {
        for (k in listOf("ha_tts_engine", "ha_stt_engine")) {
            assertTrue(
                "$k has NO device-side edit path; it is console→native push only",
                SettingsSyncNotifier.SYNC_EXEMPT.contains(k)
            )
            assertNull(
                "classifying $k would invent a dispatch for an edit that cannot happen",
                SettingsSyncNotifier.PREF_KEY_TO_CATEGORY[k]
            )
        }
    }

    @Test
    fun `classified and exempt stay disjoint`() {
        val both = SettingsSyncNotifier.PREF_KEY_TO_CATEGORY.keys
            .intersect(SettingsSyncNotifier.SYNC_EXEMPT)
        assertTrue("a key in both sets is ambiguous — check F′(b) reads their union", both.isEmpty())
    }

    /** The account default is untouched by row 68 — §4: no migration, no value reinterpreted. */
    @Test
    fun `the account-scoped pipeline siblings are still exempt`() {
        for (k in listOf("customize_voice_pipeline", "voice_control_method", "pipeline_preset",
                         "always_open_dialog", "local_tts_voice")) {
            assertTrue(
                "$k stays account-scoped — D2 ruled leaf keys only; a per-device preset re-opens " +
                    "the stale-controlMethod class",
                SettingsSyncNotifier.SYNC_EXEMPT.contains(k)
            )
        }
    }
}
