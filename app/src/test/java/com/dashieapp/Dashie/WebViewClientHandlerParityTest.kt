package com.dashieapp.Dashie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * GitHub `dashie-android-app` #21 item ③ (gohamstergo) — `onPageLoadComplete` is wired in TWO
 * places and the second copy drifted.
 *
 * `MainWebViewBootstrap` wires it for normal boot; `MainWebViewRecreation` wires it again for the
 * WebView that replaces the old one after a memory recreate. The recreate copy re-applied the zoom
 * and **never re-synced the native sidebar**, so every automatic refresh brought a hidden sidebar
 * back. Nobody noticed because the copy is 80 lines away in another file and both compile.
 *
 * 🔑 **This test exists because the fix is a SECOND HAND-MIRROR, not an elimination.** CLAUDE.md
 * standing rule 1 says: share the first copy, or — if you truly cannot — add a gate in the same
 * change, never a bare hand-mirror. Sharing means restructuring boot-path wiring, which was
 * deliberately deferred past the 1.1.9 cut (John, 2026-10-16). **This is that gate**, and it is the
 * only thing standing between the two copies and the next silent divergence.
 *
 * ⚠️ WHAT IT IS: it reads the SOURCE. It proves the two handler bodies call the same things; it
 * does NOT prove either one runs. The runtime half needs a KIOSK-MODE device — and that is not a
 * footnote: both the sidebar re-sync and the dark-mode push are guarded on `!showsDashboard`, so a
 * Dashie-account tablet skips them in BOTH copies and **cannot produce the red at all**.
 */
class WebViewClientHandlerParityTest {

    private val bootstrap = File("src/main/java/com/dashieapp/Dashie/MainWebViewBootstrap.kt")
    private val recreation = File("src/main/java/com/dashieapp/Dashie/MainWebViewRecreation.kt")

    /**
     * Calls present in the BOOTSTRAP copy that the RECREATE copy deliberately does not make.
     *
     * 🔴 Adding a name here is a DECISION, not a way to make this test pass. Each one is a thing
     * that does not happen after a memory recreate.
     *  - `push` — `DarkModeWebViewNotify.push`. The recreate path already builds a fresh
     *    `MainDarkModeHandler` and calls `enableSystemDarkModeSupport` before this handler is
     *    wired, so pushing again unexamined risks double-applying. Unresolved, not absent by
     *    accident.
     */
    private val knownOnlyInBootstrap = setOf("push", "isSystemDarkMode")

    @Test
    fun `the recreate copy re-syncs the sidebar, which is the reported bug`() {
        val calls = callsIn(recreation)
        assertTrue(
            "MainWebViewRecreation's onPageLoadComplete must call applySidebarVisibility(). " +
                "Without it, every automatic WebView refresh (warning/critical/scheduled/api — " +
                "they all pass isCritical=true and destroy the WebView) brings a hidden sidebar " +
                "back. That is GitHub #21 item ③ and it is why this file was touched.",
            calls.contains("applySidebarVisibility")
        )
    }

    @Test
    fun `both copies still restore the dashboard zoom`() {
        assertTrue("bootstrap lost applyInitialDashboardZoom", callsIn(bootstrap).contains("applyInitialDashboardZoom"))
        assertTrue("recreate lost applyInitialDashboardZoom", callsIn(recreation).contains("applyInitialDashboardZoom"))
    }

    @Test
    fun `the two copies have not drifted apart again`() {
        val boot = callsIn(bootstrap)
        val recr = callsIn(recreation)
        val missing = boot - recr - knownOnlyInBootstrap
        assertEquals(
            "MainWebViewBootstrap's onPageLoadComplete calls something that " +
                "MainWebViewRecreation's does not: $missing. These are TWO HAND-WRITTEN COPIES of " +
                "one handler — that is exactly how #21 item ③ happened, and this gate exists to " +
                "stop it happening twice. Either add the call to MainWebViewRecreation.kt, or add " +
                "its name to knownOnlyInBootstrap WITH a reason saying what does not happen after " +
                "a WebView recreate. Do not add it silently.",
            emptySet<String>(), missing
        )
    }

    @Test
    fun `the known-difference list has not quietly grown`() {
        // A gate whose allowlist can be extended freely is not a gate. Pinning the SIZE means
        // widening it is a visible edit in the diff rather than one more line nobody reads.
        assertEquals(
            "knownOnlyInBootstrap changed. Each entry is a thing that does NOT happen after a " +
                "WebView recreate — adding one is a product decision, so it must be deliberate.",
            2, knownOnlyInBootstrap.size
        )
    }

    // ── extraction, with a control that fails loudly ────────────────────────

    /** Method names called inside that file's `onPageLoadComplete = { … }` body. */
    private fun callsIn(file: File): Set<String> {
        assertTrue("${file.name} not found at ${file.absolutePath}", file.exists())
        val body = handlerBody(stripComments(file.readText()), file.name)
        // 🔴 CONTROL: both bodies call the zoom restore. If the extractor or the comment stripper
        // over-matched and returned an empty or wrong region, every assertion above would pass
        // vacuously — a gate measuring nothing reads exactly like a gate that is satisfied.
        assertTrue(
            "extraction produced a body with no applyInitialDashboardZoom call in ${file.name} — " +
                "the extractor or the stripper is broken, so the other assertions mean nothing",
            body.contains("applyInitialDashboardZoom")
        )
        val raw = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*\(""").findAll(body)
            .map { it.groupValues[1] }
            .filter { it !in setOf("if", "when", "for", "while", "return", "catch") }
            .toSet()
        // 🔴 NORMALIZE AWAY PLUMBING, and this correction matters more than the rule it fixes.
        // The first version of this gate compared RAW call names and reported four differences,
        // of which THREE were not differences at all: the two copies reach the same collaborators
        // by different accessors (`kioskControllerProvider()` here, `callbacks.getKioskController()`
        // there) and `Log.i(` contributes a call named `i`.
        // ⇒ a gate at that granularity fails on every refactor and tempts the next person to
        // silence it by widening `knownOnlyInBootstrap` — which would bury a REAL divergence in a
        // list of fake ones. The question this gate asks is "does the recreate copy perform the
        // same EFFECTS", not "does it reach them by the same route".
        return raw
            .filterNot { it.endsWith("Provider") }                      // accessor, not an effect
            .filterNot { it.length <= 2 }                               // Log.i / Log.d / Log.w / Log.e
            .filterNot { it.startsWith("get") && it.length > 3 && it[3].isUpperCase() }
            .toSet()
    }

    /** The balanced `{ … }` following `onPageLoadComplete = `. */
    private fun handlerBody(src: String, name: String): String {
        val key = "onPageLoadComplete = {"
        val at = src.indexOf(key)
        assertTrue("no `$key` found in $name", at >= 0)
        var depth = 0
        var i = at + key.length - 1
        val start = i
        while (i < src.length) {
            when (src[i]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return src.substring(start, i + 1) } }
            i++
        }
        throw AssertionError("unbalanced braces after `$key` in $name")
    }

    // A LINE comment on purpose: Kotlin block comments NEST, and these handler bodies now quote
    // the very method names this test diffs. Leaving comments in would make the diff meaningless —
    // the fix's own explanation would satisfy the gate that checks the fix.
    private fun stripComments(src: String): String =
        src.replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .lines().joinToString("\n") { it.substringBefore("//") }
}
