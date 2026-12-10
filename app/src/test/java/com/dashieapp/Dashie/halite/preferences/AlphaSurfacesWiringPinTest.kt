package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G5 — every native Sports / Event Theme doorway names [AlphaSurfaces.sports] (release gate, O -3d 2026-09-14).
 *
 * ⚠️ MATCHES, NOT CLAIMS: this reads SOURCE TEXT. It proves each call site names the shared decision; it does
 * not prove the code runs. Behavior is G1–G4 ([AlphaSurfacesTest], `SettingsPageGateTest`,
 * `DisplayThemeEventGateTest`, `EventThemeHeaderChooserTest`) and the device run. O accepted a textual pin for
 * the Control Center card, whose provider has no test and sits at its file-size ceiling.
 */
class AlphaSurfacesWiringPinTest {

    private fun src(rel: String) = File("src/main/java/com/dashieapp/Dashie/$rel").readText()

    @Test fun `CONTROL - the files resolve and a known line matches`() {
        assertTrue(src("controlcenter/ControlCenterStateProvider.kt").contains("\"voice-ai\" -> hasBetaAccess()"))
    }

    @Test fun `🔴 the Control Center Sports card asks AlphaSurfaces`() {
        val cc = src("controlcenter/ControlCenterStateProvider.kt")
        assertTrue(cc.contains("\"sports\" -> AlphaSurfaces.sports(featureVisibility)"))
        assertFalse("no private copy of the decision", cc.contains("\"sports\" -> hasAlphaAccess()"))
    }

    @Test fun `🔴 the Settings deep link asks SettingsPageGate first`() {
        assertTrue(src("halite/settings/SettingsActivity.kt").contains("SettingsPageGate.refusal("))
    }

    @Test fun `🔴 the Display schema provider passes AlphaSurfaces`() {
        assertTrue(src("halite/settings/SettingsFragmentFactory.kt").contains("AlphaSurfaces.sports("))
    }

    /**
     * 🔴 RETARGETED 2026-11-21 (I). This leg used to assert `allowed = { AlphaSurfaces.sports(` in
     * `NativeSidebarController.kt`, and it had been RED on `feature-voice` since `4f60295ae` (11-18) —
     * because John superseded the ruling it pinned: *"Yes - open for everyone"*. The header and hamburger
     * choosers are deliberately no longer cohort-gated (`allowed = { true }`), and the chooser's `VERSION`
     * was raised to 3 to tell the web it may show the entry to a non-alpha household.
     *
     * ⚠️ So the old leg was not catching a defect; it was asserting a product decision that had been
     * reversed. Re-pinning the NEW text would recreate the same trap, so this asserts the INVARIANT
     * instead: the chooser is not cohort-gated, and the two repos agree about the version threshold.
     *
     * 📌 HOW IT SURVIVED ITS OWN COMMIT: `4f60295ae` reports "174 sidebar tests green", and this class
     * lives in `halite/preferences/`, not the sidebar package — a targeted run could not see it. That is
     * the argument for a full suite before calling a change done.
     */
    @Test fun `🔴 the header chooser is open to every household, and the web agrees about the version`() {
        val sidebar = src("sidebar/NativeSidebarController.kt")
        // CONTROL: the gate must be able to see its subject. Without this, a renamed or moved chooser
        // would satisfy the negative assertion below merely by being absent.
        assertTrue(
            "cannot see its subject: no EventThemeHeaderChooser( in NativeSidebarController",
            sidebar.contains("EventThemeHeaderChooser(")
        )
        // John 2026-11-18. Re-gating the header chooser on the sports cohort reverses his ruling.
        assertFalse(
            "the header chooser was re-gated on the sports cohort",
            sidebar.contains("allowed = { AlphaSurfaces.sports(")
        )
        // The threshold is read FROM THE WEB rather than restated here: the web shows a non-alpha
        // household the header entry only when the APK reports at least ALL_HOUSEHOLDS_CHOOSER_VERSION.
        val js = listOf("../../dashieapp_staging", "../../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map { File(it, "js/ui/themes/event-theme-header-trigger.js") }.firstOrNull { it.exists() } ?: return
        val want = Regex("ALL_HOUSEHOLDS_CHOOSER_VERSION = (\\d+)").find(js.readText())?.groupValues?.get(1)?.toInt()
        // A parser that matches nothing must RED, never skip — a null here would read as agreement.
        assertNotNull("could not parse ALL_HOUSEHOLDS_CHOOSER_VERSION from the web source", want)
        val have = com.dashieapp.Dashie.sidebar.EventThemeHeaderChooser.VERSION
        assertTrue(
            "APK chooser VERSION " + have + " is below the web's threshold " + want +
                ", so non-alpha households would get no header entry",
            have >= want!!
        )
    }

    // Kid lock: both evaluators of KidLockState pass the shared decision, never `true` or their own copy.
    @Test fun `🔴 both kid lock evaluators ask AlphaSurfaces kidLock`() {
        assertTrue(src("halite/wiring/DialogHostWiring.kt").contains("AlphaSurfaces.kidLock("))
        val receiver = src("halite/lock/KidLockScheduler.kt")
        assertTrue(receiver.contains("AlphaSurfaces.kidLock("))
        assertFalse("the receiver must not hard-code offered", receiver.contains("evaluate(true, true,"))
    }

    // Contracts row 218: the web's twin of AlphaSurfaces.kidLock is exactly the two levels grantsBetaAccess admits.
    @Test fun `🔴 the web kid lock cohort is exactly beta and alpha`() {
        assertTrue(FeatureVisibilityPreferences.grantsBetaAccess(FeatureVisibilityPreferences.ACCESS_LEVEL_BETA))
        assertTrue(FeatureVisibilityPreferences.grantsBetaAccess(FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA))
        val js = listOf("../../dashieapp_staging", "../../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map { File(it, "js/shared/feature-access/kid-lock-gate.js") }.firstOrNull { it.exists() } ?: return
        assertTrue(js.readText().contains("export const KID_LOCK_COHORTS = ['${FeatureVisibilityPreferences.ACCESS_LEVEL_BETA}', '${FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA}'];"))
    }
}
