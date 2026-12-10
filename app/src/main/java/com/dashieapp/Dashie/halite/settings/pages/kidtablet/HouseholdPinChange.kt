package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.lock.HouseholdPinStore
import com.dashieapp.Dashie.halite.lock.KidPinGate
import com.dashieapp.Dashie.halite.lock.PinState
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.settingsDataDelegateOrDrop
import com.dashieapp.Dashie.halite.sidebar.dialogs.LockDialogs

/**
 * "Household PIN · Change" on the Parents page (John 10-15: "We should have a way for the parents to update their PIN
 * here"). The new PIN twice on the existing pad ([LockDialogs.showPinInputDialog]), then saved by the PHONE'S OWN writer:
 * `window.dashieKidTablet.changeHouseholdPin` (js/shared/kid-tablet/kid-pin-change.js) calls `saveHouseholdPin`
 * (js/data/settings/household-pin.js), the one place a PIN record is built and written to `family.householdPin`. So the
 * hash, salt and record shape have one copy, and every device of the household gets the new PIN by the usual sync.
 * The page answers on `DashieNative.onHouseholdPinChanged(ok, reason)` (contracts row "HOUSEHOLD PIN CHANGE FROM THE
 * TABLET"); it also hands the new record to this tablet's own store, so the next ask here takes the new PIN at once.
 *
 * 🔴 D-545 (IR found, O verified, John 10-27 "yes - fix for next Friday"): a CHANGE asks the CURRENT PIN first, on
 * [KidPinGate] (the activity's one gate, so its wrong-try count is the entry's). Being on the Parents page proves
 * nothing: a household with no PIN enters it unasked, and a warm resume does not re-ask (D-543, onCreate-only), so a
 * child who finds the page open could otherwise replace the household PIN - which syncs to every device and opens
 * every grown-up gate. This row is both Set and Change, so the first step reads [PinState] ([firstStep]):
 *  - NONE: there is no current PIN to ask - SET goes straight to the new PIN (else a no-PIN household could never set
 *    one, and Privacy, Terms and Delete account would stay unreachable behind a PIN that does not exist);
 *  - SET: VERIFY first, and only [KidPinGate.Outcome.VERIFIED] goes on (NO_PIN there means the state moved under us);
 *  - NOT_RECEIVED: REFUSE. Never told is not "no PIN" (D-307), so it must not fall into the NONE branch.
 *
 * Markers (PersistentLog; the PIN itself is never logged): `KIDPIN: change asked step=<set|verify|refuse>`,
 * `KIDPIN: change saved`, `DROP: KIDPIN change not saved (<why>)`.
 */
object HouseholdPinChange {
    private const val TAG = "HouseholdPin"
    internal const val TIMEOUT_MS = 15_000L
    private val PIN_RE = Regex("^\\d{4}$")

    const val SAVED_TOAST = "Household PIN changed"
    /**
     * O ruling (c), KS 11-20: the page answers ok=true reason="queued" when the account writer QUEUED the cloud write
     * (kid-pin-change.js: it never throws offline). The tablet already holds the new PIN and the household gets it when
     * back online, so the parent is told exactly that - not "changed", which reads as "every device has it".
     */
    const val QUEUED_REASON = "queued"
    const val QUEUED_TOAST = "Saved on this tablet; it will reach your other devices when you're back online."
    const val NEW_TITLE = "New household PIN"
    const val FAILED_MESSAGE = "Couldn't save the new PIN. Check the internet connection and try again."

    /**
     * Pure: the script that asks the page's writer and answers on the bridge. The PIN must be exactly 4 digits (the pad
     * only makes those, and the phone sets 4: household-pin-flow.js PIN_DIGITS), so it can never break out of the string.
     */
    fun script(pin: String): String {
        require(PIN_RE.matches(pin)) { "a household PIN is 4 digits" }
        return """
            (async () => {
              const api = window.dashieKidTablet;
              if (typeof api?.changeHouseholdPin !== 'function') {
                window.DashieNative.onHouseholdPinChanged(false, 'no changeHouseholdPin on this page');
                return;
              }
              const r = await api.changeHouseholdPin('$pin');
              window.DashieNative.onHouseholdPinChanged(r?.ok === true, String(r?.reason ?? ''));
            })().catch((e) => window.DashieNative.onHouseholdPinChanged(false, String(e?.message ?? e)));
        """.trimIndent()
    }

    enum class Step { SET, VERIFY, REFUSE }

    /** Pure: what a tap on the row does first, from the household PIN's state. */
    fun firstStep(state: PinState): Step = when (state) {
        PinState.NONE -> Step.SET
        PinState.SET -> Step.VERIFY
        PinState.NOT_RECEIVED -> Step.REFUSE
    }

    /**
     * Must be called on the UI thread. [onDone] runs after a save that landed. [askCurrent] is overridable for tests;
     * by default it is the activity's [KidPinGate].
     */
    fun start(
        activity: Activity,
        prefs: HalitePreferences,
        pins: HouseholdPinStore = HouseholdPinStore(activity),
        askCurrent: ((KidPinGate.Outcome) -> Unit) -> Unit = { KidPinGate.forActivity(activity, prefs).askFor("pin-change", it) },
        onDone: () -> Unit,
    ) {
        val step = firstStep(pins.state())
        PersistentLog.info(TAG, "KIDPIN: change asked step=${step.name.lowercase()}")
        when (step) {
            Step.SET -> askNew(activity, prefs, onDone)
            Step.REFUSE -> refuse(activity, "household PIN not received yet", KidPinGate.NOT_RECEIVED_HINT)
            Step.VERIFY -> askCurrent { outcome ->
                if (outcome == KidPinGate.Outcome.VERIFIED) askNew(activity, prefs, onDone)
                else refuse(activity, "current PIN not verified: ${outcome.name.lowercase()}", null)
            }
        }
    }

    /** The new PIN twice; a mismatch asks the new PIN again, not the current one. */
    private fun askNew(activity: Activity, prefs: HalitePreferences, onDone: () -> Unit) {
        val dialogs = LockDialogs(activity, prefs)
        dialogs.showPinInputDialog(NEW_TITLE, "Enter 4 digits") { first ->
            if (first == null) return@showPinInputDialog
            dialogs.showPinInputDialog("Confirm the new PIN", "Enter it again") { second ->
                when {
                    second == null -> Unit
                    second != first -> dialogs.showErrorDialog("The PINs didn't match. Try again.") { askNew(activity, prefs, onDone) }
                    else -> save(activity, first, onDone)
                }
            }
        }
    }

    /** A refusal before any write: the DROP marker, and a hint only where the parent can act on one. */
    private fun refuse(activity: Activity, why: String, hint: String?) {
        PersistentLog.warn(TAG, "DROP: KIDPIN change not saved ($why)")
        if (hint != null) Toast.makeText(activity, hint, Toast.LENGTH_LONG).show()
    }

    /** Pure: the words for a saved change. */
    internal fun toastFor(queued: Boolean): String = if (queued) QUEUED_TOAST else SAVED_TOAST

    private fun save(activity: Activity, pin: String, onDone: () -> Unit) {
        val delegate = settingsDataDelegateOrDrop("HouseholdPinChange.save", "the PIN change's answer")
            ?: return fail(activity, "no dashboard bridge")
        val wv = SettingsActivity.webViewProvider?.invoke() ?: return fail(activity, "no dashboard WebView")
        val main = Handler(Looper.getMainLooper())
        var answered = false
        fun answer(ok: Boolean, why: String) = activity.runOnUiThread {
            if (answered) return@runOnUiThread
            answered = true
            delegate.onHouseholdPinChanged = null
            if (ok) {
                val queued = why == QUEUED_REASON
                PersistentLog.info(TAG, if (queued) "KIDPIN: change saved on this tablet - QUEUED for the cloud" else "KIDPIN: change saved")
                Toast.makeText(activity, toastFor(queued), Toast.LENGTH_LONG).show()
                onDone()
            } else {
                fail(activity, why)
            }
        }
        delegate.onHouseholdPinChanged = { ok, why -> answer(ok, why) }
        main.postDelayed({ answer(false, "no answer from the page in ${TIMEOUT_MS / 1000} s") }, TIMEOUT_MS)
        wv.post { wv.evaluateJavascript(script(pin), null) }
    }

    private fun fail(activity: Activity, why: String) {
        PersistentLog.warn(TAG, "DROP: KIDPIN change not saved ($why)")
        if (!activity.isFinishing) LockDialogs(activity, HalitePreferences(activity)).showErrorDialog(FAILED_MESSAGE)
    }
}
