package com.dashieapp.Dashie.halite.kidboot

import android.webkit.WebView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * KidsAppBoot (KS-STRUCTURE-dashie-kids-a4-start.md). The family-app legs come first: every member must be a no-op
 * outside Dashie Kids, because MainUrlHandler, both WebView creation sites and onDashieAuthComplete call it on
 * EVERY flavor. The document-start install itself needs a real WebView: its proof is the device marker.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsAppBootTest {

    private fun kids() {
        KidsAppBoot.enabled = { true }
        KidsAppBoot.dashieUrl = { "https://dev.dashieapp.com" }
    }

    private fun logs() = ShadowLog.getLogsForTag("KidsApp").map { it.msg }

    @After fun reset() = KidsAppBoot.resetForTest()

    // Mutation: drop the `!enabled()` guard in any member ⇒ red (a family app would load kid/app.html).
    @Test fun inTheFamilyAppEveryMemberIsANoOp() {
        KidsAppBoot.enabled = { false }
        assertNull(KidsAppBoot.startUrl())
        assertNull(KidsAppBoot.afterSignIn("https://dev.dashieapp.com/login/"))
        assertFalse(KidsAppBoot.installKidModeSeed(WebView(RuntimeEnvironment.getApplication())) { error("must not ask") })
        assertEquals(emptyList<String>(), logs())
    }

    @Test fun theDefaultIsTheBuildFlag() {
        assertEquals(com.dashieapp.Dashie.BuildConfig.KIDS_APP, KidsAppBoot.enabled())
    }

    @Test fun theStartUrlIsTheKidPageOnThisBuildsOrigin() {
        kids()
        assertEquals("https://dev.dashieapp.com/kid/app.html", KidsAppBoot.startUrl())
        KidsAppBoot.dashieUrl = { "https://app.dashieapp.com/" }
        assertEquals("https://app.dashieapp.com/kid/app.html", KidsAppBoot.startUrl())
    }

    // Mutation: load even when already on the kid page ⇒ red (a reload loop on every authenticated kid-page load).
    @Test fun afterSignInGoesToTheKidPageUnlessAlreadyThere() {
        kids()
        assertEquals("https://dev.dashieapp.com/kid/app.html", KidsAppBoot.afterSignIn("https://dev.dashieapp.com/login/?x=1"))
        assertTrue(logs().any { it == "KIDSAPP: signed in on /login/ -> loading /kid/app.html" })
        assertNull(KidsAppBoot.afterSignIn("https://dev.dashieapp.com/kid/app.html#menu"))
        assertTrue("the stay is observable", logs().any { it == "KIDSAPP: signed in on the kid page - staying" })
    }

    // Mutation: install without asking the WebView ⇒ red here only through the DROP being absent.
    @Test fun anUnsupportedWebViewIsALoudDropNotASilentSkip() {
        kids()
        assertFalse(KidsAppBoot.installKidModeSeed(WebView(RuntimeEnvironment.getApplication())) { false })
        assertTrue(logs().any { it.startsWith("DROP: KIDSAPP document-start scripts unsupported") })
    }

    // The seed sets ONLY the kid flag: the selection stays absent (= all kids) or the parent's own pick.
    @Test fun theSeedSetsOnlyTheKidFlagAndCannotThrow() {
        assertEquals("try{localStorage.setItem('dashie-kids-mode','true')}catch(e){}", KidsAppBoot.SEED_SCRIPT)
        assertFalse(KidsAppBoot.SEED_SCRIPT.contains("selection"))
    }
}
