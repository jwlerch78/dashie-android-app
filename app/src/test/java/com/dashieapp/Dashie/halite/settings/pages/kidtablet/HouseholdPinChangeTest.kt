package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Household PIN · Change" (John 10-15), contracts row 216 "HOUSEHOLD PIN CHANGE FROM THE TABLET": the script the
 * tablet evaluates, and a GATE that reads both ends of the seam (the page's entry point and the bridge's answer).
 */
class HouseholdPinChangeTest {

    private companion object { const val WEB_REF = "origin/dev" }

    @Test fun `the script calls the page's writer and answers on the bridge`() {
        val js = HouseholdPinChange.script("4321")
        assertTrue(js.contains("window.dashieKidTablet"))
        assertTrue(js.contains("api.changeHouseholdPin('4321')"))
        assertTrue(js.contains("window.DashieNative.onHouseholdPinChanged(r?.ok === true"))
        // Missing entry point and a throw both answer (never silence).
        assertTrue(js.contains("onHouseholdPinChanged(false, 'no changeHouseholdPin on this page')"))
        assertTrue(js.contains(".catch((e) => window.DashieNative.onHouseholdPinChanged(false"))
    }

    // Mutation: drop the require => red. Only 4 digits ever go into the string literal.
    @Test fun `only a 4-digit PIN can reach the script`() {
        listOf("123", "12345", "12a4", "1'); x('", "").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { HouseholdPinChange.script(bad) }
        }
    }

    @Test fun `GATE - both ends of row 216 exist under these names`() {
        val bridge = File("src/main/java/com/dashieapp/Dashie/webview/bridge/BridgeHaliteSurface.kt")
        assertTrue("run from the app module: ${bridge.absolutePath}", bridge.exists())
        assertTrue(Regex("""@JavascriptInterface\s+fun onHouseholdPinChanged\(ok: Boolean, reason: String\)""").containsMatchIn(bridge.readText()))
        val root = listOf("../../dashieapp_staging", "../../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map(::File).firstOrNull { File(it, "js/core/initialization/kid-tablet-boot.js").exists() } ?: return
        // 🔴 WHICH TREE (D-542, KS 11-20): the JS half is read at the web dev ref with `git show`, never the shared
        // clone's working tree, which lags and holds other threads' edits. A missing ref is RED, not a skip.
        fun show(path: String): String {
            val p = ProcessBuilder("git", "-C", root.path, "show", "$WEB_REF:$path").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "RED (not a skip): cannot read $WEB_REF:$path in $root - $out" }
            return out
        }
        val boot = show("js/core/initialization/kid-tablet-boot.js")
        assertTrue("installGlobal defines changeHouseholdPin", boot.contains("changeHouseholdPin: async (pin) =>"))
        val change = show("js/shared/kid-tablet/kid-pin-change.js")
        assertTrue(change.contains("export async function changeHouseholdPin(pin"))
        assertTrue(change.contains("saveHouseholdPin(pin"))
        assertTrue(change.contains("return { ok: true, queued: false, reason: '' }"))
        // O ruling (c), KS 11-20: the ONE reason Kotlin reads. Mutation: rename either side => red.
        assertTrue("the page answers reason '${HouseholdPinChange.QUEUED_REASON}' when the cloud write was queued",
            change.contains("return { ok: true, queued: true, reason: '${HouseholdPinChange.QUEUED_REASON}' }"))
    }

    // O ruling (c). Mutation: show SAVED_TOAST for a queued change => red.
    @Test fun `a queued change is told the truth - saved on this tablet, not changed everywhere`() {
        assertEquals(HouseholdPinChange.QUEUED_TOAST, HouseholdPinChange.toastFor(queued = true))
        assertEquals(HouseholdPinChange.SAVED_TOAST, HouseholdPinChange.toastFor(queued = false))
        assertTrue(HouseholdPinChange.QUEUED_TOAST.contains("this tablet"))
    }
}
