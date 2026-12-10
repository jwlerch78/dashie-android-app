package com.dashieapp.Dashie.halite.lock

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.AccountPreferences
import com.dashieapp.Dashie.halite.preferences.LockPreferences

/**
 * Which PIN the KIOSK lock asks for (PIN unify A+B, KS). John 2026-10-11: "the kiosk lock PIN should ideally be the
 * same value/field"; 2026-10-12: "change in app is fine for now" and "yes" to the one-time "Use your household PIN".
 * Structure: .reference/threads/KS-STRUCTURE-PINUNIFY.md (staging repo). Threat model (John 10-12): the kiosk PIN
 * stops a child leaving the app.
 *
 * - Signed in AND the household has a 4-digit PIN → the HOUSEHOLD PIN, the one the kid gate asks for. Only the phone
 *   sets it; the tablet never writes it, so it can't be saved here but not yet enforced.
 * - Otherwise → this device's own `lock_pin`, exactly as before (HA / accountless kiosks, and households without a
 *   PIN yet).
 * - `lock_pin` is never cleared or copied: it's the fallback after sign-out, and copying it would make the tablet a
 *   second writer of the phone's field.
 * - A signed-in tablet never creates or changes a PIN ([tabletMaySetPin]); Forgot names the app ([forgotHint]).
 *
 * Marker: `PINPOLICY: gate=<gate> uses=<household|device> (<why>)`.
 */
class DevicePinPolicy(
    private val isLinked: () -> Boolean,
    private val householdLength: () -> Int,
    private val verifyHousehold: (String) -> Boolean,
    private val deviceHasPin: () -> Boolean,
    private val verifyDevice: (String) -> Boolean,
    private val noticeShown: () -> Boolean = { true },
    private val markNoticeShown: () -> Unit = {},
) {
    enum class Source(val wire: String) { HOUSEHOLD("household"), DEVICE("device") }

    fun source(): Source = if (isLinked() && householdLength() == PAD_DIGITS) Source.HOUSEHOLD else Source.DEVICE

    /** Is there a PIN to ask for at all? */
    fun hasPin(): Boolean = source() == Source.HOUSEHOLD || deviceHasPin()

    fun verify(pin: String): Boolean = when (source()) {
        Source.HOUSEHOLD -> verifyHousehold(pin)
        Source.DEVICE -> verifyDevice(pin)
    }

    /** A signed-in tablet never creates or changes a PIN: the household PIN is the phone's. */
    fun tabletMaySetPin(): Boolean = !isLinked()

    /** What Forgot PIN says instead of the device recovery, or null to keep that recovery (device PIN). */
    fun forgotHint(): String? = if (source() == Source.HOUSEHOLD) KidPinGate.FORGOT_HINT else null

    /** What a signed-in tablet says when someone tries to set or change a PIN on it. */
    fun setPinMessage(): String =
        if (source() == Source.HOUSEHOLD) "This tablet uses your household PIN. $CHANGE_IN_APP"
        else KidPinGate.NO_PIN_HINT

    /**
     * The pad's subtitle. The first time a tablet asks for the household PIN instead of its own, it says so
     * ("Use your household PIN") once. Otherwise a parent who remembers only the old tablet PIN just gets
     * "Incorrect PIN".
     */
    fun subtitle(default: String): String {
        if (source() != Source.HOUSEHOLD || noticeShown()) return default
        markNoticeShown()
        return HOUSEHOLD_NOTICE
    }

    fun log(gate: String): Source {
        val s = source()
        val why = when {
            s == Source.HOUSEHOLD -> "signed in, household PIN set"
            !isLinked() -> "not signed in"
            householdLength() == 0 -> "no household PIN"
            else -> "household PIN is ${householdLength()} digits, the pad takes $PAD_DIGITS"
        }
        Log.i(TAG, "PINPOLICY: gate=$gate uses=${s.wire} ($why)")
        return s
    }

    companion object {
        private const val TAG = "DevicePinPolicy"
        private const val PAD_DIGITS = 4
        const val HOUSEHOLD_NOTICE = "Use your household PIN"
        const val CHANGE_IN_APP = "Change it in the Dashie app on your phone."

        /** Reads live prefs on every call, so a PIN pushed from the phone takes effect without a restart. */
        fun forContext(context: Context): DevicePinPolicy {
            val app = context.applicationContext
            val account = AccountPreferences(app)
            val household = HouseholdPinStore(app)
            val lock = LockPreferences(app)
            return DevicePinPolicy(
                isLinked = { account.isLinked },
                householdLength = { household.length },
                verifyHousehold = household::verify,
                deviceHasPin = { lock.hasPinSet },
                verifyDevice = { it == lock.lockPin },
                noticeShown = { lock.householdPinNoticeShown },
                markNoticeShown = { lock.householdPinNoticeShown = true },
            )
        }
    }
}
