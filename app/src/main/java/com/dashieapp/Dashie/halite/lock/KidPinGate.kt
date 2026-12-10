package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.widget.Toast
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.sidebar.dialogs.LockDialogs

/**
 * The kid tablet's one grown-up gate (kid tablet MVP B1, KS; structure approved by John 2026-10-09). Everything a kid
 * must not do alone asks here: picking a grown-up in "Who's using this tablet?", the Parents tile, and (B2) leaving
 * the lock or unlocking for a while. It checks the HOUSEHOLD PIN ([HouseholdPinStore]), not this device's lock PIN.
 *
 * John's rulings, 10-09:
 *  - no household PIN set: let them through, as today, and say how to set one;
 *  - wrong tries: today's pad rules (5 tries, then a 30-second wait);
 *  - Forgot PIN: "Change it in the Dashie app on your phone", and the gate answers no.
 *
 * Marker: `KIDPIN: asked reason=<reason> -> granted|denied (<why>)`.
 */
class KidPinGate(
    private val activity: Activity,
    private val pins: HouseholdPinStore,
    private val dialogs: LockDialogs,
    private val enforcing: () -> Boolean = HouseholdPinProtocol::enforcing,
    private val runtime: () -> String = HouseholdPinProtocol::runtime,
) {
    /**
     * What the gate's answer rests on (D-530, O 10-26). A grant is not proof a grown-up knew the PIN: NO_PIN passes on
     * John's 10-09 ruling having verified nothing, so anything that hands out more access (LockGate's one-entry pass)
     * must ask for VERIFIED, never for the boolean.
     */
    enum class Outcome { VERIFIED, NO_PIN, DENIED }

    /** Must be called on the UI thread. [onResult] is called exactly once. */
    fun ask(reason: String, onResult: (Boolean) -> Unit) = askFor(reason) { onResult(it != Outcome.DENIED) }

    /** [ask], saying what the answer rests on. [onOutcome] is called exactly once. */
    fun askFor(reason: String, onOutcome: (Outcome) -> Unit) {
        var answered = false
        fun answer(outcome: Outcome, why: String) {
            if (answered) return
            answered = true
            val line = "KIDPIN: asked reason=$reason -> ${if (outcome != Outcome.DENIED) "granted" else "denied"} ($why)"
            PersistentLog.info(TAG, line) // also writes logcat; a separate Log.i doubled every marker (Fire, 10-09)
            onOutcome(outcome)
        }

        when (pins.state()) {
            PinState.SET -> Unit
            PinState.NONE -> {
                Toast.makeText(activity, NO_PIN_HINT, Toast.LENGTH_LONG).show()
                answer(Outcome.NO_PIN, "no household PIN set")
                return
            }
            // D-307 (HouseholdPinProtocol): never told is NOT "no PIN". It denies where JS and native cannot skew or the
            // page announced the protocol; anywhere else today's through stays, loudly. Settings stays reachable through
            // the device lock (DevicePinPolicy falls to DEVICE), so a denial shuts the parent area, not the tablet.
            PinState.NOT_RECEIVED -> {
                if (enforcing()) {
                    PersistentLog.warn(TAG, "DROP: KIDPIN record not received yet (runtime=${runtime()}, enforcing) - denied")
                    Toast.makeText(activity, NOT_RECEIVED_HINT, Toast.LENGTH_LONG).show()
                    answer(Outcome.DENIED, "household PIN not received yet")
                } else {
                    PersistentLog.warn(TAG, "DROP: KIDPIN record not received yet (runtime=${runtime()}, page has not " +
                        "announced the PIN protocol) - legacy through")
                    Toast.makeText(activity, NO_PIN_HINT, Toast.LENGTH_LONG).show()
                    answer(Outcome.NO_PIN, "household PIN not received, legacy page")
                }
                return
            }
        }
        if (pins.length != PAD_DIGITS) {
            // The phone sets exactly 4 digits today (household-pin-flow.js PIN_DIGITS); the pad takes 4.
            Log.w(TAG, "DROP: KIDPIN household PIN is ${pins.length} digits, the pad takes $PAD_DIGITS")
            answer(Outcome.DENIED, "pin length ${pins.length} unsupported")
            return
        }
        dialogs.showPinEntryDialog(
            title = "Grown-ups only",
            subtitle = "Enter the household PIN",
            showForgotPin = true,
            verify = pins::verify,
            onForgotPin = {
                AlertDialog.Builder(activity)
                    .setTitle("Forgot the PIN?")
                    .setMessage(FORGOT_HINT)
                    .setPositiveButton("OK", null)
                    .show()
            },
        ) { granted -> if (granted) answer(Outcome.VERIFIED, "pin ok") else answer(Outcome.DENIED, "wrong, cancelled or forgot") }
    }

    companion object {
        private const val TAG = "KidPinGate"
        private const val PAD_DIGITS = 4
        const val NO_PIN_HINT = "Set a household PIN in the Dashie app on your phone to keep this tablet locked."
        const val FORGOT_HINT = "Change it in the Dashie app on your phone."
        const val NOT_RECEIVED_HINT = "This tablet hasn't got the household PIN yet. Connect to the internet and try again."

        /**
         * Does Parents ask a PIN? The gate's OWN condition, for every message that tells a kid-tablet user what Parents
         * does (LockedToast: "never more capable than the lock behind it"). NOT_RECEIVED is false: Parents either
         * denies or lets through there, it never shows the pad. One function, so the message and the gate cannot drift.
         */
        fun asksPin(pins: HouseholdPinStore): Boolean = pins.state() == PinState.SET

        private var sharedFor: java.lang.ref.WeakReference<Activity>? = null
        private var shared: KidPinGate? = null

        /**
         * One gate per activity, so the pad's wrong-try count and 30-second wait carry across EVERY ask: the page's
         * (JsBridgeKidPinDelegate) and the kid lock sheet's (Control Center, the chip). Two gates would be two counters,
         * and a kid could alternate between them.
         */
        @Synchronized
        fun forActivity(activity: Activity, prefs: com.dashieapp.Dashie.halite.HalitePreferences): KidPinGate {
            shared?.takeIf { sharedFor?.get() === activity }?.let { return it }
            return KidPinGate(activity, HouseholdPinStore(activity), LockDialogs(activity, prefs)).also {
                shared = it
                sharedFor = java.lang.ref.WeakReference(activity)
            }
        }
    }
}
