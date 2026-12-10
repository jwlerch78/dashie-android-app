package com.dashieapp.Dashie.halite.diagnostics

import com.dashieapp.Dashie.halite.diagnostics.ExitReasonAnalyzer.ExitAnalysis
import com.dashieapp.Dashie.halite.diagnostics.ExitReasonAnalyzer.OomVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-130: pins the OOM truth table in [ExitAnalysis.oomVerdict].
 *
 * ## The failure it pins
 *
 * The startup check read `if (osSaysLowMemory || isPssHigh || isRamHigh)`, under a
 * comment claiming that classifying the OS exit reason first "lets the OS's own
 * verdict override Dashie's heuristic". **An OR cannot override anything.** The OS
 * verdict could only ever ADD a detection, never remove one, so the comment described
 * behaviour the code did not have — and nothing failed when it didn't.
 *
 * On 2026-09-24 that produced two dated false positives in John's own logs: the OS had
 * recorded `REASON_PACKAGE_UPDATED` (an ordinary app update), Dashie printed
 * `OOM KILL DETECTED` because PSS happened to sit above 450MB, and the report was
 * indistinguishable from a real kill. [namedOsReasonVetoesHighHeuristic] is that exact
 * case and it is the regression this file exists for.
 *
 * ## Why a behavioural test and not a wiring guard
 *
 * The defect was a boolean-logic error that *read* correct. A source-text guard would
 * have matched the old line as happily as the new one; only evaluating the decision
 * separates them. The function is pure for that reason.
 */
class OomVerdictTest {

    // --- The OS said low memory: confirmed, regardless of the heuristic -------------

    @Test
    fun osLowMemoryIsConfirmed() {
        val exit = ExitAnalysis.LowMemory("REASON_LOW_MEMORY")
        assertEquals(OomVerdict.CONFIRMED, exit.oomVerdict(heuristicSaysOom = true))
    }

    @Test
    fun osLowMemoryIsConfirmedEvenWhenMemoryLookedFine() {
        // The 30s heartbeat predates the final-second spike, so PSS/RAM can read clean
        // at death. The OS verdict has to win here or we lose real kills.
        val exit = ExitAnalysis.LowMemory("REASON_LOW_MEMORY")
        assertEquals(OomVerdict.CONFIRMED, exit.oomVerdict(heuristicSaysOom = false))
    }

    // --- The OS named something else: veto ------------------------------------------

    @Test
    fun namedOsReasonVetoesHighHeuristic() {
        // THE REGRESSION. Under `osSaysLowMemory || isPssHigh || isRamHigh` this
        // reported OOM KILL DETECTED on a healthy device that had just been updated.
        val exit = ExitAnalysis.AppUpgrade("REASON_PACKAGE_UPDATED")
        assertEquals(OomVerdict.NO, exit.oomVerdict(heuristicSaysOom = true))
    }

    @Test
    fun everyOtherNamedReasonAlsoVetoes() {
        val named = listOf(
            ExitAnalysis.AppUpgrade("REASON_PACKAGE_UPDATED"),
            ExitAnalysis.UserStopped("REASON_USER_REQUESTED"),
            ExitAnalysis.AppCrash("REASON_CRASH"),
            ExitAnalysis.Anr("REASON_ANR", null),
            ExitAnalysis.NativeCrash("REASON_CRASH_NATIVE", null),
            ExitAnalysis.Other(99, "REASON_99")
        )
        named.forEach { exit ->
            assertEquals(
                "${exit.javaClass.simpleName} must not be classified as an OOM kill",
                OomVerdict.NO,
                exit.oomVerdict(heuristicSaysOom = true)
            )
        }
    }

    // --- No usable verdict: fall back to the heuristic, as SUSPECTED ----------------

    @Test
    fun noOsVerdictFallsBackToHeuristic() {
        val unusable = listOf(
            ExitAnalysis.Unavailable,   // API < 30
            ExitAnalysis.NotFound       // API 30+, no matching record
        )
        unusable.forEach { exit ->
            assertEquals(
                "${exit.javaClass.simpleName} + high memory should be SUSPECTED",
                OomVerdict.SUSPECTED,
                exit.oomVerdict(heuristicSaysOom = true)
            )
            assertEquals(
                "${exit.javaClass.simpleName} + normal memory is not an OOM",
                OomVerdict.NO,
                exit.oomVerdict(heuristicSaysOom = false)
            )
        }
    }

    @Test
    fun signalDoesNotVeto() {
        // REASON_SIGNALED is what an lmkd kill looks like on some devices. Putting it
        // in the veto bucket with the other named reasons would suppress real OOMs —
        // it does not discriminate, so it belongs in the fallback bucket.
        val exit = ExitAnalysis.Signal("REASON_SIGNALED")
        assertEquals(OomVerdict.SUSPECTED, exit.oomVerdict(heuristicSaysOom = true))
        assertEquals(OomVerdict.NO, exit.oomVerdict(heuristicSaysOom = false))
    }

    // --- A guess is never reported in the same words as a fact ----------------------

    @Test
    fun heuristicOnlyIsNeverConfirmed() {
        // The caller branches on CONFIRMED to pick the "DETECTED" headline. If the
        // heuristic could ever reach CONFIRMED, a guess would print as a measurement.
        val heuristicOnly = listOf(
            ExitAnalysis.Unavailable,
            ExitAnalysis.NotFound,
            ExitAnalysis.Signal("REASON_SIGNALED")
        )
        heuristicOnly.forEach { exit ->
            assertFalse(
                "${exit.javaClass.simpleName} must never reach CONFIRMED on the heuristic alone",
                exit.oomVerdict(heuristicSaysOom = true) == OomVerdict.CONFIRMED
            )
        }
    }

    @Test
    fun isOomCoversBothPositiveVerdicts() {
        assertTrue(OomVerdict.CONFIRMED.isOom)
        assertTrue(OomVerdict.SUSPECTED.isOom)
        assertFalse(OomVerdict.NO.isOom)
    }
}
