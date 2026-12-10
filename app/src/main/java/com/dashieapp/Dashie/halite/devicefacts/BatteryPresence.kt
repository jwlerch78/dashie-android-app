package com.dashieapp.Dashie.halite.devicefacts

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.BatteryManager
import android.util.Log
import com.dashieapp.Dashie.R

/**
 * Does this device have a REAL battery? (D-281 / K4)
 *
 * 🔴 THIS REPLACES TWO DECIDERS THAT DISAGREED, so it REMOVES a hand-mirror rather than adding
 * one. Before this:
 *   • `ControlCenterStateProvider.detectDeviceType()` used `uiMode != UI_MODE_TYPE_TELEVISION`
 *     — which never asked about a battery at all; it asked "am I a TV".
 *   • `BluetoothHaSettingsWiring.hasBattery()` used `EXTRA_PRESENT && !FEATURE_LEANBACK`
 *     — which asks the HAL, and some ROMs forge it.
 * Both answered TRUE on a KF2150, for different wrong reasons, so the Control Center and the
 * Settings page could disagree about the same device.
 *
 * ⚠️ THE MODEL LIST IS A LAST RESORT, not a shortcut. It is here only because on the KF2150 the
 * fake is complete and self-consistent — see `res/values/device_facts.xml` for the measurements
 * and for the two traps that made the fake look real. A probe is preferable wherever one works.
 *
 * 📌 Every path logs WHICH rule decided, because a wrong answer here is otherwise invisible: the
 * row simply is or isn't there, and nobody can tell why.
 */
object BatteryPresence {
    private const val TAG = "BatteryPresence"

    /**
     * True when this device really has a battery.
     *
     * Order matters: the model list wins over every probe, because the whole reason it exists is
     * that the probes are lying on those devices.
     *
     * ⚠️ FAIL DIRECTION IS DELIBERATELY UNCHANGED from the predicate this replaces: an
     * unreadable battery broadcast still resolves to NO battery. That is not an endorsement of
     * fail-closed — it is a refusal to change a second thing while fixing the first.
     *
     * 🔴 BUT THE CONSUMER SET CHANGED UNDER THAT JUSTIFICATION, so read it before relying on it
     * (O caught this, 2026-10-16). When this predicate landed, false hid only a READOUT — the
     * Control Center battery card and the "Connections & Battery" title. One commit later
     * (`fd9236198`) false ALSO suppresses a user-facing CONTROL:
     *   • `PerformancePageSchema` — the "Battery Optimization" row is HIDDEN outright.
     *   • `PermissionsCatalog`    — `needed = false`, so it greys and leaves the granted count.
     *
     * 🔑 AND THE MECHANISM IS NOT WHAT THE NAME SUGGESTS. `BatteryOptimizationHelper.isExempt` is
     * `isIgnoringBatteryOptimizations()` — Android's Doze / App-Standby exemption. It governs
     * whether the OS may DEFER OR KILL this app, not how much battery it uses. Our own copy says
     * so: *"Off: Android may close Dashie to save battery."* ⇒ it is load-bearing on a
     * MAINS-POWERED, ALWAYS-ON tablet — the Kingtop fleet — arguably MORE than on a device with a
     * battery, because such a device must never be killed. "No battery, so battery optimisation
     * does not matter" is a false inference, and it is the inference D-281's reporter made.
     * ⚠️ Severity is bounded, measured: the Permissions row stays VISIBLE and TAPPABLE (grey
     * only; `PermissionsCatalog:130` still maps its intent), so the exemption is still reachable —
     * one of two entry points was removed, not the control itself. Raised with O; do not
     * unilaterally revert a reporter-requested behaviour on this note alone.
     *
     * ✅ SETTLED 2026-10-16 BY ONE DEVICE READ (O, read-only adb on John's KF2150
     * `VCK215CB26900116`). Hiding the row there is CORRECT, and the reason is:
     *   **`dumpsys deviceidle whitelist` lists `com.dashieapp.Dashie.sideload` TWICE**
     *   (`system-excidle` + `system`, uid 10035) — the ROM already grants the exemption via
     *   `dashie-sysconfig.xml`, so on that package there is nothing for a user to do.
     *   (Independently confirms `.reference/oem/README.md:310`, which had it only from King Top's
     *   own ADB dump — the vendor's claim and the device now agree.)
     * ⚠️ **ONE LEG, NOT TWO — do not read this as doubly-safe.** A second justification was offered
     * and WITHDRAWN on 2026-10-16: that the target screen does not exist on this ROM. **It does.**
     * `resolve-activity` was queried WITHOUT the `package:` data URI, and the Settings filter
     * requires it, so the query could not match — with the URI it resolves to
     * `com.android.settings.fuelgauge.RequestIgnoreBatteryOptimizations` (enabled, exported).
     * 🔑 Verifiable from OUR OWN SOURCE without a device, which is how I checked the retraction
     * rather than taking it: `BatteryOptimizationHelper.buildRequestExemptionIntent:32-35` sets
     * `data = Uri.parse("package:${'$'}{context.packageName}")`. ⇒ **probe a deep link with the EXACT
     * intent shape the app sends, built from the app's own code — not from the action string.**
     * 🔑 SO FOUR DIFFERENT REASONS WERE OFFERED FOR ONE CORRECT BEHAVIOUR AND ALL FOUR WERE WRONG
     * OR INCOMPLETE — the reporter's ("no battery"), this predicate's (batteryless), the
     * fail-direction one, and the phantom missing activity. The behaviour was right the whole
     * time. **A right answer defended by a wrong reason is fragile**: the next person who notices
     * a premise is false "fixes" it back. ⚠️ And the converse, which is what produced the
     * withdrawn leg: **supplying a NEW reason for a correct behaviour is not free — a wrong one
     * makes the behaviour look better-founded than it is, and it propagates, because nobody
     * re-checks the justification for something that works.**
     * ✅ And the severity bound held under check: on a ROM where the target does not resolve, the
     * Permissions row's tap is GUARDED — `PermissionsCatalog.kt:152-162` catches, falls back to
     * `ACTION_APPLICATION_DETAILS_SETTINGS`, and logs `DROP:` on both legs. No crash.
     *
     * 🔴 THE HAZARD THESE READS BOUND RATHER THAN CLOSE — THE WHITELIST IS **PER-PACKAGE**.
     * `com.dashieapp.Dashie.sideload` is exempt on that unit, and `pm list packages` shows it is
     * the ONLY Dashie installed there. A `.staging` or `.prod` build on the SAME hardware is
     * **NOT** exempt. ⇒ **the package we TEST with lacks the grant the package we SHIP has, and
     * vice versa** — so a Doze/process-death result from one package does not transfer to the
     * other on identical hardware. Name the PACKAGE, not just the device, in any such finding.
     * (`measure_the_shipping_configuration`, in its purest form.)
     */
    fun hasRealBattery(context: Context): Boolean {
        val model = Build.MODEL.orEmpty()
        if (knownBatterylessModel(context, model)) {
            Log.i(TAG, "DROP: BATTERY_ROW suppressed reason=known_batteryless_model model=$model")
            return false
        }
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            Log.i(TAG, "DROP: BATTERY_ROW suppressed reason=leanback_tv model=$model")
            return false
        }
        val present = batteryPresentPerHal(context)
        if (!present) {
            Log.i(TAG, "DROP: BATTERY_ROW suppressed reason=hal_reports_absent_or_unreadable model=$model")
        }
        return present
    }

    /**
     * Case-insensitive `Build.MODEL` match against `models_without_battery`.
     *
     * 🔑 `internal` ON PURPOSE, so a test can assert this layer DIRECTLY. Testing it through
     * [hasRealBattery] would be unreliable: under Robolectric the battery broadcast is not
     * guaranteed, so the HAL probe can answer false for an UNLISTED model too — and a control
     * built that way would pass whether or not the model list worked at all.
     */
    internal fun knownBatterylessModel(context: Context, model: String): Boolean {
        if (model.isBlank()) return false
        val listed = try {
            context.resources.getStringArray(R.array.models_without_battery)
        } catch (e: Exception) {
            // A missing/renamed resource must not silently start claiming every device has a
            // battery — say so, then fall through to the probes.
            Log.w(TAG, "DROP: BATTERY_MODEL_LIST unreadable (${e.message}) — probes only")
            return false
        }
        return listed.any { it.equals(model, ignoreCase = true) }
    }

    /** `ACTION_BATTERY_CHANGED`'s `EXTRA_PRESENT`; false when the broadcast cannot be read. */
    private fun batteryPresentPerHal(context: Context): Boolean {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return intent?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false) == true
    }
}
