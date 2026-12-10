package com.dashieapp.Dashie.halite.diagnostics

import com.dashieapp.Dashie.BuildConfig

/**
 * What a crash or abnormal-exit report may carry from a Dashie Kids tablet (BUGS D-434, KS 2026-10-22, O approved).
 *
 * Two things in the shared report builders describe the CHILD, not the app, and Kids never sends them:
 *  - the inventory of installed apps ([CrashDiagnosticsCollector.collectInstalledApps]). Play treats it as personal
 *    and sensitive data (User Data policy, answer/10144311, names this case), and the silent abnormal-exit upload has
 *    no disclosure or consent. On a kid tablet the person who could consent is not there.
 *  - FOCUS_STEALER lines, which name the other app that came to the front, with a time
 *    ([CrashDiagnosticsCollector.logFocusStealersForPriorPause]). It's a Fire TV diagnostic; Kids doesn't need it.
 *
 * Gated on [BuildConfig.KIDS_APP], true in both Kids variants (build.gradle.kts). Deliberately NOT a raw
 * BuildConfig.FLAVOR check: those are reserved for John (CREW-ROSTER R1).
 *
 * KidsReportProfileTest pins the EXACT section set a Kids report contains, so a collector added later reds the test
 * and has to be accepted on purpose.
 */
object KidsReportProfile {
    /** The PersistentLog tag that names other apps; [CrashDiagnosticsCollector] logs under it. */
    const val FOCUS_STEALER_TAG = "FOCUS_STEALER"

    /** True in Dashie Kids builds. A var only so tests can run both profiles in one JVM. */
    @Volatile
    internal var kidsApp: Boolean = BuildConfig.KIDS_APP

    /**
     * Dashie Kids STORE build only (John 10-23, D-C: "Strip the log excerpt"): a report carries NO log at all - the crash
     * type, stack, device model and app version still go up, the PersistentLog / DiagnosticBuffer text does not. Staging
     * keeps the full (FOCUS_STEALER-scrubbed) log so beta crashes stay debuggable. IR: "crash diagnostics without app logs".
     */
    @Volatile
    internal var kidsStore: Boolean = BuildConfig.KIDS_STORE_BUILD

    /** What a store-build report carries in place of any log. */
    const val LOG_OMITTED = "(log omitted - Dashie Kids store build)"

    /** May a crash report attach the HA dashboard config (lovelace_config.json)? Never from the Kids store build (D-C). */
    fun lovelaceConfigAllowed(): Boolean = !kidsStore

    /**
     * The PersistentLog tail a report carries. In Kids, without FOCUS_STEALER lines: a log written by an older build
     * (or with usage access granted by hand) can still hold them, and the filter is on what is SENT.
     */
    fun logTail(maxLines: Int): String = scrub(PersistentLog.exportRecentLogs(maxLines))

    /** The whole PersistentLog, scrubbed the same way, for the diagnostics uploads that send all of it. */
    fun fullLog(): String = scrub(PersistentLog.exportLogs())

    /** The in-memory [DiagnosticBuffer], which holds a copy of every PersistentLog line, scrubbed the same way. */
    fun diagnosticBuffer(): String = scrub(DiagnosticBuffer.exportAsText())

    private fun scrub(text: String): String =
        if (kidsStore) LOG_OMITTED else if (!kidsApp) text else text.lineSequence().filterNot { FOCUS_STEALER_TAG in it }.joinToString("\n")
}
