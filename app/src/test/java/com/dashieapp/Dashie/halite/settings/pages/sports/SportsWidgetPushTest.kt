package com.dashieapp.Dashie.halite.settings.pages.sports

import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The sports WIDGET toggle's write decision (John 2026-11-21).
 *
 * 🔴 WHY THIS EXISTS AS A TEST RATHER THAN A DEVICE READING. The row's failure path needs
 * `SettingsActivity.webViewProvider` to return null — Settings open with no dashboard WebView behind
 * it. That is a PARAMETER, not a state a household reaches, so proving it on a device would have cost
 * a force-stop of a live dashboard to manufacture a situation users never hit. O ruled it a unit test
 * (2026-11-21) and the branch is covered better here than one tap could: a device reading would show
 * the toast once; these pin the contract.
 *
 * ⚠️ **WHAT THE RETURN VALUE MEANS, because it is the whole point.** `false` is what makes the
 * interceptor call `cancel()`, which snaps the optimistically-flipped Switch back and leaves NOTHING
 * written. The adapter flips the Switch before the interceptor runs, and `SchemaSettingsFragment`
 * skips the rebind when DiffUtil sees no model change — so without `cancel()` the row would show a
 * value that was never saved. A `true` that should have been `false` is therefore a silent data loss,
 * not a cosmetic bug.
 *
 * 📌 **The Event Theme row this was copied from has NO equivalent test.**
 * `SettingsWebViewProviderTest` pins the PROVIDER's nullability (a null provider yields null) but
 * nothing asserts what an interceptor DOES about it, and no test in this module names
 * `eventTheme.enabled` at all. Reported as a gap in shipped code, 2026-11-21.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportsWidgetPushTest {

    private fun webView() = WebView(ApplicationProvider.getApplicationContext<android.content.Context>())

    @After
    fun tearDown() { SettingsActivity.webViewProvider = null }

    @Test
    fun `CONTROL - a live WebView lets the push go out, so the refusals below are not vacuous`() {
        val wv = webView()
        SettingsActivity.webViewProvider = { wv }
        assertTrue(
            "a reachable dashboard must dispatch; if this is false every refusal leg passes for the wrong reason",
            pushSportsWidgetFlagToJs(false)
        )
    }

    @Test
    fun `🔴 NO PROVIDER - refuses without writing, so the interceptor cancels`() {
        SettingsActivity.webViewProvider = null
        assertFalse(pushSportsWidgetFlagToJs(false))
        assertFalse("the value must not change the answer", pushSportsWidgetFlagToJs(true))
    }

    /**
     * The Debbie Elmer shape (Fire TV, 2026-08-29): a provider that EXISTS and yields null, which is
     * the memory-tight case `SettingsWebViewProviderTest` exists for. A `?:` that swallowed this is
     * what made calendar toggles silently never land.
     */
    /**
     * ⚠️ NO EMOJI IN THIS METHOD NAME, and it is not a style slip. Kotlin names a lambda's compiled
     * class after its enclosing method, and Robolectric's `SandboxClassLoader` builds a resource URL
     * from that class name — which `sun.net.www.ParseUtil.decode` then fails to decode when the name
     * contains an emoji, throwing `IllegalArgumentException: Error decoding percent encoded
     * characters` before the test body runs. Measured 2026-11-21: the legs here with an emoji and NO
     * lambda pass, and the lambda leg with no emoji passes; only the combination breaks.
     * 📌 Worth knowing beyond this file — the 🔴 test-name convention is used widely in this module
     * (e.g. `AlphaSurfacesWiringPinTest`), so any such test that later gains a lambda will fail this
     * way, with a stack that points at the classloader and names no code of yours.
     */
    @Test
    fun `PROVIDER YIELDING NULL - also refuses, not just an absent provider`() {
        SettingsActivity.webViewProvider = { null }
        assertFalse(pushSportsWidgetFlagToJs(false))
    }

    /**
     * SOURCE PIN for the wiring, in the same style as `AlphaSurfacesWiringPinTest`: the test above
     * proves what the decision function ANSWERS; this proves the interceptor ASKS it and branches on
     * it. Without this, the function could be correct and uncalled — the authored-but-unreached shape.
     *
     * ⚠️ MATCHES, NOT BEHAVIOUR. It reads source text. That the Switch row reaches the interceptor at
     * all is `lint:settings` Check E (schema items cross-checked against the callback registry).
     */
    @Test
    fun `🔴 SEAM - the interceptor asks pushSportsWidgetFlagToJs and branches proceed-cancel`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/SettingsCallbackWiring.kt").readText()
        assertTrue("run from the app module", src.isNotEmpty())
        // The block is bounded by the NEXT interceptor registration, not by a character count, so a
        // later edit that grows this interceptor cannot push its own body out of the window.
        val start = src.indexOf("registerToggleInterceptor(\"sports.widgetEnabled\")")
        assertTrue("no interceptor registered for sports.widgetEnabled", start >= 0)
        val next = src.indexOf("registerToggleInterceptor(", start + 30)
        val block = if (next > start) src.substring(start, next) else src.substring(start)
        // 🔴 COMMENTS STRIPPED BEFORE ASSERTING, and this is not tidiness. The window runs to the NEXT
        // registration, so it swallows that interceptor's leading comment — and those comments discuss
        // `cancel()` in prose. Measured 2026-11-23: the raw window contains `cancel()` TWICE, once as
        // the call and once as prose, so deleting the real call left this leg GREEN. Found while trying
        // to build a fault injection that would red it, which could not be constructed: the assertion
        // was satisfied by a neighbouring comment about the thing it was checking.
        val code = block.lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        assertTrue("the interceptor does not call the push", code.contains("pushSportsWidgetFlagToJs"))
        assertTrue("no proceed() on success", code.contains("proceed()"))
        assertTrue("no cancel() on failure — the Switch would stay flipped over an unsaved value", code.contains("cancel()"))
        assertTrue("no toast telling the user nothing was saved", code.contains("Couldn't reach the dashboard"))
    }

    /**
     * CONTROL for the pin above: the same read finds the Event Theme interceptor, so a failure of the
     * leg means the sports wiring is missing rather than the file being unreadable or renamed.
     */
    @Test
    fun `CONTROL - the same source read sees the Event Theme interceptor too`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/SettingsCallbackWiring.kt").readText()
        assertTrue(src.contains("registerToggleInterceptor(\"eventTheme.enabled\")"))
    }
}
