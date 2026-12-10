package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.content.Context
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.LockGate
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * D-530: SettingsActivity's on-entry decision, and what the Parents tile may pay for (A, 10-26; structure approved by O).
 *
 * In Dashie Kids every SettingsActivity IS the parent area (KidsSurfaceGate.SETTINGS_PAGES, refuseKidsDeepLink), so its
 * entry - first open, a restore after process death, any caller - asks the SAME question as the Parents tile: the
 * household PIN, through [KidPinGate]. Before this, entry fell to LockGate, which passes outright while the family
 * kiosk lock (lockSettings) is off - and it is off by default - so a restored Parents page opened with no PIN.
 *
 * 🔴 The Kids path never reads LockPreferences. The kiosk lock is not a parent gate, and its getter WRITES (it migrates
 * a legacy kiosk_locked into lock_settings), so absent / false / true cannot change the Kids answer, by construction.
 * The family app's decision is today's, unchanged: one paid-for entry, else LockGate.
 *
 * ⚠️ Open, and John's (IR, 10-26): a household with NO PIN set passes [KidPinGate] (his 10-09 ruling), so it passes
 * here too. Both doors now ask the same question; whether that question may answer "no PIN -> through" is not decided here.
 *
 * Marker: `KIDSPARENTS: entry decision=<enter|ask_kid_pin> restored=<bool>`.
 */
object KidsParentsEntry {
    private const val TAG = "KidsParentsEntry"

    enum class Decision { ENTER, ASK_KID_PIN, ASK_LOCK_PIN }

    /** Overridable for tests; the dashieKids* flavors. */
    @Volatile internal var kidsApp: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }

    /** Spends a pending one-entry pass, as Settings' entry always has. Call once per SettingsActivity.onCreate. */
    fun decide(context: Context, restored: Boolean): Decision {
        val paid = LockGate.consumeOneSettingsEntry()
        if (!kidsApp()) return if (paid || LockGate.isAllowedNow(context)) Decision.ENTER else Decision.ASK_LOCK_PIN
        val decision = if (paid) Decision.ENTER else Decision.ASK_KID_PIN
        // A paid entry was a VERIFIED PIN ([tilePaysForEntry]): the session may hand out one link pass (C, KS 11-20).
        if (paid) KidsParentsCloseOnLeave.markVerified()
        PersistentLog.info(TAG, "KIDSPARENTS: entry decision=${decision.name.lowercase()} restored=$restored")
        return decision
    }

    /** [Decision.ASK_KID_PIN]: the household PIN through the activity's gate; anything but DENIED lets the page show. */
    fun askKidPin(activity: Activity, onDenied: () -> Unit, onAllowed: () -> Unit) {
        KidPinGate.forActivity(activity, HalitePreferences(activity)).askFor("parents-entry") { outcome ->
            if (outcome == KidPinGate.Outcome.DENIED) {
                PersistentLog.warn(TAG, "DROP: KIDSPARENTS entry denied - Settings closes")
                onDenied()
            } else {
                // Only a VERIFIED answer counts for C's link pass; NO_PIN verified nothing (KidsParentsLinkPass).
                if (outcome == KidPinGate.Outcome.VERIFIED) KidsParentsCloseOnLeave.markVerified()
                onAllowed()
            }
        }
    }

    /**
     * May the Parents tile's answer pay for Settings' entry ([LockGate.grantOneSettingsEntry])? Only a VERIFIED PIN -
     * never NO_PIN, which verified nothing ("Never call it for an unverified answer"). In Kids that is enough: the
     * entry asks the household PIN itself. The family app keeps its condition: the device lock's PIN is the household's.
     */
    fun tilePaysForEntry(outcome: KidPinGate.Outcome, householdIsDevicePin: Boolean, kids: Boolean = kidsApp()): Boolean =
        outcome == KidPinGate.Outcome.VERIFIED && (kids || householdIsDevicePin)
}
