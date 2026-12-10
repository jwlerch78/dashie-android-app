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
 * D-674 — the Event Theme row's "dashboard unreachable" branch, which had NEVER been exercised.
 *
 * 🔴 WHY THIS IS A GAP IN *SHIPPED* CODE RATHER THAN NEW COVERAGE. The Event Theme row shipped first
 * and `sports.widgetEnabled` was copied FROM it — so the tested row was the copy and the original had
 * nothing. `SettingsWebViewProviderTest` pins the PROVIDER's nullability (a null provider yields
 * null); **nothing asserted what an interceptor DOES when handed one**, and no test in this module
 * named `eventTheme.enabled` at all.
 *
 * 🔑 **THE NEAR-MISS IS THE REUSABLE PART.** A reader checking "is the null-provider case covered?"
 * finds a test with exactly the right name beside exactly the right subject, and stops. The
 * provider's contract and an interceptor's behaviour under that contract are two different
 * assertions, and only the first existed. ⇒ *"copy the existing test"* is a free audit of whether the
 * existing test exists — it costs nothing, because you were going to go and look anyway.
 *
 * ⚠️ **WHAT THE RETURN VALUE MEANS.** `false` is what makes the interceptor call `cancel()`, which
 * snaps the optimistically-flipped Switch back and leaves NOTHING written. The adapter flips the
 * Switch before the interceptor runs and `SchemaSettingsFragment` skips the rebind when DiffUtil sees
 * no model change — so without `cancel()` the row shows a value that was never saved. A `true` that
 * should have been `false` is silent data loss, not a cosmetic bug.
 *
 * 📌 Mirrors `SportsWidgetPushTest` deliberately, leg for leg, so the two rows cannot drift: a future
 * change to one interceptor that is not made to the other now reds here.
 *
 * ⚠️ **NO EMOJI IN ANY METHOD NAME WHOSE BODY CONTAINS A LAMBDA** — not a style choice. Kotlin names a
 * lambda's compiled class after its enclosing method, Robolectric's `SandboxClassLoader` builds a
 * resource URL from that name, and `sun.net.www.ParseUtil.decode` then throws
 * `IllegalArgumentException: Error decoding percent encoded characters` BEFORE the body runs, with a
 * stack naming none of your code. Measured 2026-11-21: emoji alone passes, lambda alone passes, only
 * the combination breaks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemePushTest {

    private fun webView() = WebView(ApplicationProvider.getApplicationContext<android.content.Context>())

    @After
    fun tearDown() { SettingsActivity.webViewProvider = null }

    @Test
    fun `CONTROL - a live WebView lets the push go out, so the refusals below are not vacuous`() {
        val wv = webView()
        SettingsActivity.webViewProvider = { wv }
        assertTrue(
            "a reachable dashboard must dispatch; if this is false every refusal leg passes for the wrong reason",
            pushGameDayFlagToJs(false)
        )
    }

    @Test
    fun `🔴 NO PROVIDER - refuses without writing, so the interceptor cancels`() {
        SettingsActivity.webViewProvider = null
        assertFalse(pushGameDayFlagToJs(false))
        assertFalse("the value must not change the answer", pushGameDayFlagToJs(true))
    }

    /**
     * The Debbie Elmer shape (Fire TV, 2026-08-29): a provider that EXISTS and yields null — the
     * memory-tight case `SettingsWebViewProviderTest` exists for. A `?:` that swallowed this is what
     * made calendar toggles silently never land.
     */
    @Test
    fun `PROVIDER YIELDING NULL - also refuses, not just an absent provider`() {
        SettingsActivity.webViewProvider = { null }
        assertFalse(pushGameDayFlagToJs(false))
    }

    /**
     * SOURCE PIN: the leg above proves what the decision function ANSWERS; this proves the
     * interceptor ASKS it and branches on it. Without it the function could be correct and uncalled —
     * the authored-but-unreached shape.
     *
     * ⚠️ MATCHES, NOT BEHAVIOUR. It reads source text. That the Switch row reaches the interceptor at
     * all is `lint:settings` Check E.
     */
    @Test
    fun `🔴 SEAM - the interceptor asks pushGameDayFlagToJs and branches proceed-cancel`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/SettingsCallbackWiring.kt").readText()
        assertTrue("run from the app module", src.isNotEmpty())
        // Bounded by the NEXT registration rather than a character count, so a later edit that grows
        // this interceptor cannot push its own body out of the window.
        val start = src.indexOf("registerToggleInterceptor(\"eventTheme.enabled\")")
        assertTrue("no interceptor registered for eventTheme.enabled", start >= 0)
        val next = src.indexOf("registerToggleInterceptor(", start + 30)
        val block = if (next > start) src.substring(start, next) else src.substring(start)
        // 🔴 COMMENTS STRIPPED BEFORE ASSERTING, and this is not tidiness. The window runs to the NEXT
        // registration, so it swallows that interceptor's leading comment — and those comments discuss
        // `cancel()` in prose. Measured 2026-11-23: the raw window contains `cancel()` TWICE, once as
        // the call and once as prose, so deleting the real call left this leg GREEN. Found while trying
        // to build a fault injection that would red it, which could not be constructed: the assertion
        // was satisfied by a neighbouring comment about the thing it was checking.
        val code = block.lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        assertTrue("the interceptor does not call the push", code.contains("pushGameDayFlagToJs"))
        assertTrue("no proceed() on success", code.contains("proceed()"))
        assertTrue("no cancel() on failure — the Switch would stay flipped over an unsaved value", code.contains("cancel()"))
        assertTrue("no toast telling the user nothing was saved", code.contains("Couldn't reach the dashboard"))
    }

    /**
     * CONTROL for the pin above, and the mirror of the one in `SportsWidgetPushTest`: the same read
     * finds the OTHER interceptor, so a red above means this wiring is missing rather than the file
     * having been renamed or made unreadable.
     */
    @Test
    fun `CONTROL - the same source read sees the sports widget interceptor too`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/SettingsCallbackWiring.kt").readText()
        assertTrue(src.contains("registerToggleInterceptor(\"sports.widgetEnabled\")"))
    }
}
