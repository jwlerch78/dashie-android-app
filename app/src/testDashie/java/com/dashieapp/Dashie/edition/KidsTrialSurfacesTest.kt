package com.dashieapp.Dashie.edition

import android.app.Activity
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.preferences.AccountPreferences
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * Dashie Kids never shows a trial surface (KS-STRUCTURE-dashie-kids-tablet-settings.md Addendum A, a Kids release
 * blocker). One leg PER STATE (O 10-17: ha_only is the one that gets missed), each with its family-app control: the
 * same account state in the family app DOES show the modal, or the Kids "nothing shown" would prove nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsTrialSurfacesTest {

    private lateinit var activity: Activity

    @Before fun setup() {
        ShadowLog.clear()
        ShadowDialog.reset()
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // A signed-in Dashie customer, so the family app's own account-free exemption does not hide the modal.
        AccountPreferences(activity).isLinked = true
    }

    @After fun reset() = KidsSurfaceGate.resetForTest()

    private val states = listOf(
        SubscriptionPreferences.STATUS_TRIAL_EXPIRED,
        SubscriptionPreferences.STATUS_CANCELED,
        SubscriptionPreferences.STATUS_HA_ONLY,
    )

    /** Attach and refresh the trial surfaces the way MainActivity does, at [status]. True = a dialog is on screen. */
    private fun showsModalAt(status: String, kids: Boolean): Boolean {
        KidsSurfaceGate.enabled = { kids }
        SubscriptionPreferences(activity).subscriptionStatus = status
        val ui = EditionSeams.paywall(activity)
        ui.attachTrialSurfaces({ HalitePreferences(activity) }, null)
        ui.refreshTrialSurfaces()
        return ShadowDialog.getLatestDialog()?.isShowing == true
    }

    private fun logs() = ShadowLog.getLogs().mapNotNull { it.msg }

    // Positive control. If this goes red, the Kids legs below are measuring nothing.
    // D-516: also the must-fail control for the inline BuildConfig.KIDS_APP fold in EditionSeams (O 10-25): the only way
    // that change does real damage is deleting the FAMILY trial-expired dialog, a revenue path. Mutation: `true ||` ⇒ red.
    // A family build only: in a Kids build the constant refuses whatever the seam says (next leg).
    @Test fun `CONTROL - the family app shows the trial-expired modal at all three states`() {
        assumeFalse("family builds only", com.dashieapp.Dashie.BuildConfig.KIDS_APP)
        for (s in states) {
            ShadowDialog.reset()
            assertTrue("family app at $s", showsModalAt(s, kids = false))
        }
    }

    // D-516: in a Dashie Kids BUILD the folded constant refuses even when the seam says the app sells something, which is
    // what lets R8 drop both classes and the layout. Either site alone keeps the dialog off at runtime, so each is held by
    // its OWN line: attach's "not built", refresh's "off (status=…)". Mutations: drop `BuildConfig.KIDS_APP ||` at attach
    // ⇒ the "not built" assert reds; at refresh ⇒ the per-state assert reds.
    @Test fun `a Dashie Kids build builds no trial surface even when the seam says it sells`() {
        assumeTrue("Kids builds only", com.dashieapp.Dashie.BuildConfig.KIDS_APP)
        for (s in states) {
            ShadowDialog.reset()
            assertFalse("Kids build at $s", showsModalAt(s, kids = false))
            assertTrue("refresh refused at $s", logs().any { it.contains("KIDSAPP: trial surfaces off (status=$s)") })
        }
        assertTrue("attach refused", logs().any { it.contains("KIDSAPP: trial surfaces not built") })
    }

    // Mutation: drop the Kids branch in refreshTrialSurfaces AND attachTrialSurfaces ⇒ red.
    @Test fun `Dashie Kids shows nothing at trial_expired, canceled and ha_only, and says which`() {
        for (s in states) {
            ShadowDialog.reset()
            assertFalse("Dashie Kids at $s", showsModalAt(s, kids = true))
            assertTrue("the per-state line for $s", logs().any { it.contains("KIDSAPP: trial surfaces off (status=$s)") })
        }
        assertTrue(logs().any { it.contains("KIDSAPP: trial surfaces not built") })
    }

    @Test fun `the Kids line is written once per status change, not on every sync`() {
        KidsSurfaceGate.enabled = { true }
        SubscriptionPreferences(activity).subscriptionStatus = SubscriptionPreferences.STATUS_CANCELED
        val ui = EditionSeams.paywall(activity)
        ui.attachTrialSurfaces({ HalitePreferences(activity) }, null)
        repeat(3) { ui.refreshTrialSurfaces() }
        assertEquals(1, logs().count { it.contains("KIDSAPP: trial surfaces off (status=canceled)") })
    }

    // D-516 ruling (d), 10-26. The two GATE legs that pinned the first-statement Kids returns in every trial method and
    // lambda (scans #5-#7) are RETIRED: since (d) those classes are not compiled into Kids at all, so the guards protect
    // nothing in Kids, and a green leg pinning them would read as coverage it no longer gives (O condition 4). What keeps
    // the strings out now is the source-set split, held here, and verify-kids-apk J-KIDS on the artifact.
    // Mutations: route kidsFlavors to trialUiImpl ⇒ red; let the stub touch R.layout ⇒ red.
    @Test fun `GATE - the Kids flavors compile the trial-UI STUB, and the stub never touches a layout`() {
        val gradle = File("build.gradle.kts").readText()
        val loop = gradle.substringAfter("// ── TRIAL UI:").substringBefore("\n        }\n")
        assertTrue("the trial-UI split is gone from build.gradle.kts", loop.contains("src/trialUiStub/java"))
        val kidsBranch = loop.substringAfter("if (flavor in kidsFlavors) {").substringBefore("} else {")
        assertTrue("Kids no longer compiles the stub", kidsBranch.contains("src/trialUiStub/java"))
        assertFalse("Kids compiles the impl", kidsBranch.contains("trialUiImpl"))
        for (f in listOf("TrialExpiredOverlayManager.kt", "TrialCountdownChipManager.kt")) {
            val stub = File("src/trialUiStub/java/com/dashieapp/Dashie/halite/billing/$f")
            assertTrue("stub missing: $f", stub.exists())
            assertFalse("$f stub references a layout - the Kids compile would need the layout back", stub.readText().contains("R.layout"))
        }
    }

    // D-516 scan #7: a Kids-only res/raw/keep.xml with tools:discard was NOT honoured (safe mode still marked the layout
    // "used because it matches string pool constant view"), and the keep file itself SHIPPED as a raw resource carrying
    // its comment's CTA quotes. Never again: no keep.xml in a Kids source set. Mutation: re-add one ⇒ red.
    @Test fun `GATE - no Kids source set ships a keep xml (scan 7 shipped one, CTA comment and all)`() {
        assertFalse(File("src/dashieKidsBrand/res/raw/keep.xml").exists())
    }

    // The ha_only kiosk lockdown (MainActivity.maybeApplyHaOnlyKiosk) cannot be constructed here, so its guard is held
    // in the source: the Kids refusal, with its DROP, comes before the FIRST HA flag write. Mutation: move it below ⇒ red.
    @Test fun `GATE - the ha_only lockdown refuses in Kids before it writes any HA flag`() {
        val f = File("src/main/java/com/dashieapp/Dashie/MainActivity.kt")
        assertTrue("run from the app module: ${f.absolutePath}", f.exists())
        val body = f.readText().substringAfter("private fun maybeApplyHaOnlyKiosk(broadcastReload: Boolean) {").substringBefore("\n    }\n")
        val guard = body.indexOf("KidsSurfaceGate.refuseHaOnlyKiosk()) return")
        assertTrue("the guard is there", guard > 0)
        assertTrue("with its own DROP", body.contains("DROP: KIDSAPP ha_only kiosk lockdown skipped"))
        for (write in listOf("prefs.connection.haEnabled = true", "prefs.display.layoutMode = \"kiosk\"", "prefs.account.forceKioskMode = true")) {
            assertTrue("$write comes after the guard", body.indexOf(write) > guard)
        }
    }
}
