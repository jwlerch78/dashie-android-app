package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-017 (B): the rule that stops a CLOUD APPLY evicting a device from kiosk mode.
 *
 * The RED these cases encode is not hypothetical — it was measured on John's Fire TV on
 * 2026-09-17. He chose kiosk in Settings → Display; the choice never reached the cloud (the
 * handler navigates to the kiosk shell before the webapp can upload it), so the stale cloud
 * `layoutMode="widgets"` was replayed into `setLayoutMode` seconds into every launch and put him
 * back on the dashboard. `KIOSK_CLEARED_BY_JS_LAYOUT` fired twice in one capture.
 *
 * Each test is written to fail if the guard is weakened, not to confirm today's behaviour. The two
 * that matter most are the pair at the end: the guard must refuse a cloud clear **and** must not
 * touch a local one, and a guard that got either half wrong would still pass a single-case test.
 */
class KioskCloudClearGuardTest {

    @Test
    fun `refuses a cloud apply that would clear kiosk — the Fire TV case`() {
        assertTrue(
            "a cloud apply replaying 'widgets' at a kiosk device must be refused; this is the " +
                "exact write that evicted John's Fire TV on every launch",
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = true, currentMode = "kiosk", incomingMode = "widgets"
            )
        )
    }

    @Test
    fun `refuses single_panel too, not just widgets`() {
        // setLayoutMode accepts both dashboard modes. A guard that named only "widgets" would
        // leave the other door open, and the cloud can hold either value.
        assertTrue(
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = true, currentMode = "kiosk", incomingMode = "single_panel"
            )
        )
    }

    @Test
    fun `a LOCAL choice is never refused — the user always wins on their own device`() {
        // The whole design rests on this: a local write is not an apply. If this ever returns
        // true, the user cannot leave kiosk mode from Settings, which is a worse bug than D-017.
        assertFalse(
            "a user picking a dashboard locally must never be refused",
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = false, currentMode = "kiosk", incomingMode = "widgets"
            )
        )
    }

    @Test
    fun `a cloud apply on a device that is NOT in kiosk is left alone`() {
        // Ordinary cross-device sync of a dashboard layout must keep working; the guard is
        // about kiosk specifically, not about distrusting the cloud in general.
        assertFalse(
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = true, currentMode = "widgets", incomingMode = "single_panel"
            )
        )
    }

    @Test
    fun `a cloud apply that sets kiosk is allowed — the guard is one-directional`() {
        // Refusing this would stop a household turning a device INTO a kiosk remotely, which
        // nobody asked for and which D-017 is not about.
        assertFalse(
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = true, currentMode = "widgets", incomingMode = "kiosk"
            )
        )
    }

    @Test
    fun `BROAD form, stated as a test so the trade-off cannot be quietly reverted`() {
        // John's explicit call, 2026-09-17, verbatim: "broad". A DELIBERATE remote un-kiosk from
        // the console arrives inside an apply exactly as a stale replay does, and is refused.
        // That is a known, accepted cost — if someone later decides it is wrong, this test is
        // where they must come and say so, rather than narrowing the guard silently.
        assertTrue(
            "the broad form refuses a deliberate remote un-kiosk too — change this test " +
                "deliberately, with a ruling, or not at all",
            KioskModeWriter.shouldRefuseCloudKioskClear(
                applyInFlight = true, currentMode = "kiosk", incomingMode = "widgets"
            )
        )
    }
}
