package com.dashieapp.Dashie.halite.screensaver

/**
 * Which wake mode a device should ACT ON, given what its hardware can actually do.
 *
 * ## The bug this exists to stop (X, 2026-10-16, found at source; K5 follow-up)
 *
 * `WakeModePageSchema` hides the Brightness row when `display.brightnessWakeAvailable` is false,
 * and marks each row `checked = option.value == currentMode`. The stored mode was reported with
 * no availability check, so on a device with neither a light nor a proximity sensor whose stored
 * mode is `brightness`, the chooser rendered with **NOTHING checked** and wake silently did
 * nothing. A user cannot see what is selected, and the screen reads as a broken page rather than
 * as a hidden option.
 *
 * 🔑 **It is reachable without anyone ever choosing Brightness.** `ScreensaverPreferences`'
 * legacy migration maps `motion_wake_enabled = true` → `BRIGHTNESS`, so a sensorless device
 * upgrading from an old build is moved INTO the mode the gate then hides. The gate and the
 * migration disagreed, and the migration runs first and persists.
 *
 * ## 🔴 REPORTED, NEVER PERSISTED — and the reason is one function away in DeviceSensors
 *
 * `DeviceSensors.has()` **fails closed when it cannot tell**: with no `SensorManager` it logs
 * `DROP: SENSOR_CHECK` and returns false, and its own comment says *"Not 'no sensor' — 'cannot
 * tell'"* (`DeviceSensors.kt:74-79`). So `brightnessCanWork = false` is not proof the sensor is
 * absent. **Persisting a correction off a "cannot tell" would destroy a real user setting
 * irreversibly; reporting one is self-healing the moment the answer changes.** That asymmetry,
 * not tidiness, is why this is a read-time projection and not a migration.
 *
 * Safe to report-only because nothing pushes the value back: `motionWakeMode` is
 * `sync: 'readback-only'` with a `nativeGet` and **no `native:` setter**
 * (`js/data/settings/device-settings-writer.js:415`), so JS reads the effective mode and can
 * never write it back over the stored one.
 *
 * Pure on purpose — no Android types, so the truth table is a plain JVM test. Takes the
 * capability as a BOOLEAN rather than a `Context` so the test cannot accidentally assert against
 * the host machine's sensors.
 */
object WakeModeAvailability {

    // 🔴 HOW TO OBSERVE THIS FIX ON A DEVICE, AND WHAT A SILENT PASS WOULD NOT MEAN (X, 2026-10-16).
    //
    // The observable is the `DROP: WAKEMODE ...` line below. 🔴 **Its ABSENCE is VOID, never PASS.**
    //
    // 🔴 **TAKE THE EXPECTED STRING FROM THE ARTIFACT UNDER TEST, NOT FROM THE WORKING TREE — the
    // PersistentLog text has ALREADY drifted once between shipped builds** (O caught it, X localized
    // it, 2026-10-16). vc406 (`a02bfa607`) emits `... reporting 'disabled'; the stored value ...`
    // while HEAD emits `... reporting 'disabled' (WakeModes.TOUCH, the same value); ...`. ⇒ grepping
    // HEAD's full sentence against a vc406 capture yields **NOTHING, which reads as VOID — on a build
    // that contains the fix.** The leg would have been lost to a string literal.
    //
    // ✅ **The logcat line is IMMUNE and is the route to prefer. Verified byte-identical at both
    // revisions** (`cmp` on the extracted lines, not eyeballed):
    //     `Log.w(TAG, "DROP: WAKEMODE brightness unavailable - reporting disabled")`
    // **Two artifact-agnostic greps, both confirmed present at vc406 AND HEAD:**
    //     logcat        ->  `DROP: WAKEMODE brightness unavailable`
    //     PersistentLog ->  `DROP: WAKEMODE stored 'brightness'`   (the shared prefix ends before
    //                        `reporting 'disabled'`, which is where the drift begins)
    // ⇒ only the **PersistentLog / diagnostics-pull** route is exposed; a live logcat capture is not.
    // 📌 Quoting those markers here inflates a source grep on this file: the phrase matches several
    // times and **exactly ONE is code** — the `android.util.Log.w` call below. Split them with
    // `grep -n 'android.util.Log.w(TAG, "DROP: WAKEMODE'` rather than a bare count, and **strip
    // comments before counting**, as `WakeBeepPolicyTest`'s source gate already has to.
    // ⚠️ This note deliberately states **no number**: it first said "3", and the very sentence
    // reporting that made it 4 — **a count written into the file it counts is stale on arrival.**
    // 🔑 X hit this live while verifying the byte-identical claim above: a `cmp` over
    // `grep 'Log.w(TAG'` reported *"differ: char 5, line 1"* and briefly made that claim look false,
    // because the grep was matching THESE COMMENT LINES. With comments stripped: one code line each
    // side, byte-identical. ⇒ **a source gate over a file that quotes its own markers measures the
    // documentation unless it strips comments — and the better the comment, the more decoys it
    // plants.**
    //
    // ⚠️ **A LOG STRING IS NOT A COMMENT; IT IS THE OBSERVABLE.** `ac14f94f8` carries three
    // non-comment lines and they are this string. I made the edit as a readability fix (X's request,
    // and the right call — the log line is the half a reader meets first) and then classified the
    // commit by what it LOOKED like. **The fix for a confusing marker changed the marker.**
    // 📌 **The durable rule, narrower and more useful than "label commits carefully": a
    // "comments-only" claim needs the DIFF, not the intent, whenever any leg greps a literal out of
    // that file.** Most comment commits cannot do this; one that touches a log string can, and a log
    // string looks like prose in a diff.
    //
    // 🔑 **SO A READING IS INTERPRETABLE ONLY AS A PRODUCT OF THREE TERMS, not two:**
    //     (text matching THIS artifact) × (mode key proven ABSENT at THIS launch) × (capture started
    //     BEFORE the launch).   Any one missing and the result says nothing.
    // `reportable()` returns the stored mode untouched unless the mode IS brightness, so on a device
    // whose stored mode is anything else the projection never engages and the run is
    // INDISTINGUISHABLE FROM A BUILD WITHOUT THIS FILE IN IT. A fresh factory unit defaults to
    // DISABLED, so "installed it, nothing broke" is not evidence of anything.
    //
    // ⚠️ The precondition cannot be arranged by hand, which is the trap: post-fix a sensorless
    // device does not OFFER brightness, so a stored `brightness` can only arrive via the legacy
    // `motion_wake_enabled = true` migration in ScreensaverPreferences. So a real leg needs, in
    // order: (1) the device reports NEITHER a light nor a proximity sensor - `dumpsys sensorservice`,
    // and note batteryless is not sensorless, `models_without_battery` is about battery; (2) its
    // stored `motion_wake_mode` is already `brightness`. Without both, there is nothing to see.
    //
    // 📌 No device in the Dashie fleet satisfies (1) as of 2026-10-16: the Fire (X) and the Samsung
    // (A) both read LIGHT present / PROXIMITY absent, so `brightnessWakeCanWork` is TRUE on both and
    // each can only exercise the POSITIVE CONTROL - that a sensored device still keeps brightness.
    // The regression itself is device-unprovable here.
    //
    // 🔴 THE TWO FIXTURES ARE NOT INTERCHANGEABLE, AND THE ONE THAT MATTERS IS ONE-SHOT TWICE OVER
    // (X, 2026-10-16, verified at source).
    //   * `motion_wake_mode = "brightness"` written by hand  -> exercises THE PROJECTION only.
    //   * `motion_wake_enabled = true` with `motion_wake_mode` ABSENT -> exercises THE MIGRATION,
    //     which is the branch that makes K5 reachable without anyone choosing Brightness. **That is
    //     the branch worth a device**; the hand-written one tests the easier half.
    //
    // ⚠️ AND IT IS CONSUMED BY ITS OWN FIRST READ. `ScreensaverPreferences.kt:304` `.commit()`s the
    // migrated value BEFORE projecting it at `:308`, so after one `motionWakeMode` get the key
    // exists and every later read takes the stored branch. ONE ATTEMPT PER FIXTURE SETUP.
    // ⚠️ STACKED ON THAT: `downgradeLogged` below makes the DROP fire ONCE PER PROCESS - right for
    // log hygiene, and it makes the observable one-shot too.
    //
    // ⇒ The procedure, and it only works in this order: clear `motion_wake_mode`, set
    // `motion_wake_enabled = true`, START THE CAPTURE, then launch, and read THAT launch.
    //
    // 🔴 **A SECOND RUN WITHOUT RE-CLEARING THE MODE KEY DOES NOT GO VOID - IT PASSES ON THE WRONG
    // BRANCH** (X, corrected after O caught it; re-verified here at source). `:304` has committed
    // `brightness`, so run 2 reads it non-null at `:292` and takes the STORED branch, which projects
    // too - and `downgradeLogged` (`:82`) is **object-scoped with no reset anywhere in `app/src`**
    // (three sites only: declaration, read, set-true), so a FRESH PROCESS re-arms it and **the
    // `DROP: WAKEMODE` marker FIRES.** Only a second read *inside the same process* is silent.
    //
    // ⚠️ **That is worse than a VOID, and the asymmetry is the point: a VOID announces itself** - a
    // missing marker makes someone look - **whereas a pass on the wrong branch announces nothing.**
    // The operator sees exactly the marker they were told to expect and records "migration path
    // confirmed on a sensorless device", when what ran is the projection we already have 6/0 on.
    // The migration branch is this leg's entire marginal value and this is how it evaporates
    // silently.
    //
    // ⇒ 🔑 **THE PRECONDITION MUST BE VERIFIED, NOT ARRANGED: read `motion_wake_mode` and prove it
    // ABSENT in the same breath as the launch, on every attempt.** The marker means something only
    // when paired with a proven-absent key at that launch. Marker ABSENT is ambiguous (fixture spent
    // in-process, or genuinely no fire); marker PRESENT without that pairing says nothing at all
    // about the migration branch.
    //
    // 📌 **The generalisation, which is what survives past this one leg:** a getter that MIGRATES
    // WITH WRITE-THROUGH has exactly one honest read - its first - and **every later read passes for
    // the wrong reason.** Nobody writes that down, because the code looks like a getter.

    private const val TAG = "WakeMode"

    /** Guards the DROP below to one line per process. NOT a cache of the sensor answer. */
    private var downgradeLogged = false

    /**
     * The mode to report for a device, reading the capability from [context] and emitting the
     * loud-drop line once per process if it downgrades.
     *
     * Lives here rather than in `ScreensaverPreferences` for two reasons, the second of which is
     * the honest one: the decision and its justification belong beside each other, AND that file
     * sits at 770 of its 800-line budget, so a 35-line helper there fails `checkFileSizes` — the
     * budget pushing logic into the right place rather than merely objecting to it.
     *
     * The DROP fires ONCE per process, not per read: the getter runs on every screensaver
     * decision and PersistentLog writes to disk, so an unguarded warn would be a log flood that
     * trains its reader to skip failure text. Loud once is loud enough to grep.
     */
    fun reportable(context: android.content.Context, storedMode: String): String {
        val canWork = com.dashieapp.Dashie.halite.devicefacts.DeviceSensors
            .brightnessWakeCanWork(context)
        if (!isDowngraded(storedMode, canWork)) return storedMode
        if (!downgradeLogged) {
            downgradeLogged = true
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn(
                "SETTINGS",
                "DROP: WAKEMODE stored 'brightness' but this device has no light or proximity " +
                    "sensor - reporting 'disabled' (WakeModes.TOUCH, the same value); the stored " +
                        "value is left intact"
            )
            android.util.Log.w(TAG, "DROP: WAKEMODE brightness unavailable - reporting disabled")
        }
        return effective(storedMode, canWork)
    }

    /**
     * The mode to report and act on. Only BRIGHTNESS is capability-gated; every other mode is
     * returned untouched, including an unknown one — this function's job is availability, not
     * validation, and silently rewriting an unrecognised value would hide a real drift bug.
     */
    fun effective(storedMode: String, brightnessCanWork: Boolean): String =
        // WakeModes.TOUCH IS the string "disabled" (WakeModes.kt:19 aliases MOTION_WAKE_DISABLED).
        // Spelled out because the DROP line below says "reporting 'disabled'" while this returns
        // TOUCH, and X read that as a contradiction for a minute before finding the alias - far
        // enough to nearly report a mismatch. Same value, two names, one of them in a log string.
        if (storedMode == WakeModes.BRIGHTNESS && !brightnessCanWork) WakeModes.TOUCH else storedMode

    /** True when [effective] would report something other than what is stored. For the log line. */
    fun isDowngraded(storedMode: String, brightnessCanWork: Boolean): Boolean =
        effective(storedMode, brightnessCanWork) != storedMode
}
