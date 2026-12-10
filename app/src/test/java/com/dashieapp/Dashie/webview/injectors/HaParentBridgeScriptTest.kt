package com.dashieapp.Dashie.webview.injectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The HA-chrome parent-bridge core, and the two wiring paths that must both use it.
 *
 * ## What this protects
 * `HaParentBridgeScript.navigationCore()` patches `history.pushState` / `replaceState` and
 * listens for `popstate` / `location-changed`. **That is the code that owns HA's client-side
 * routing** — the surface an external tester reported dead (dashie-android-app#1: sidebar
 * destinations and view tabs highlight but do not navigate until a WebView refresh). It was
 * duplicated verbatim across `KioskCssInjector` (kiosk/HA-direct) and `MainHaKioskCssInjector`
 * (full/linked), so the two modes ran independently-drifting copies of the routing hooks.
 *
 * ## ⚠️ Why the assertions are LITERAL and not "both callers match the shared source"
 * The obvious test — assert each caller's script contains `navigationCore(...)`'s output — is
 * **vacuous by construction**: both sides derive from the same function, so a mutation changes
 * the expectation and the actual together and the test still passes. That is the
 * cannot-fail shape this repo keeps shipping. Every hook below is therefore spelled out here,
 * independently of the implementation, so deleting one from the shared block reds this file.
 */
class HaParentBridgeScriptTest {

    /** Every navigation path HA can take. Losing any one is a route that stops reporting. */
    private val requiredHooks = listOf(
        "function reportUrl()",
        "history.pushState=function()",
        "history.replaceState=function()",
        "addEventListener('popstate'",
        "addEventListener('location-changed'",
    )

    private fun source(relative: String): File {
        for (prefix in listOf("", "app/", "../app/")) {
            val f = File("$prefix$relative")
            if (f.isFile) return f
        }
        fail("BLIND: cannot locate $relative from ${File("").absolutePath} — nothing was compared, which is NOT a pass")
        error("unreachable")
    }

    // ── the shared core itself ───────────────────────────────────────
    @Test
    fun theCoreCarriesEveryNavigationHook() {
        val js = HaParentBridgeScript.navigationCore("DashieLite")
        for (hook in requiredHooks) {
            assertTrue(
                "the shared HA-chrome core is missing `$hook` — that is one of HA's navigation " +
                    "paths no longer reporting, in BOTH modes at once",
                js.contains(hook)
            )
        }
    }

    @Test
    fun theConsoleTagIsPerCallerAndNotUnified() {
        // The two injectors shipped different tags. Unifying them would be a behaviour change
        // smuggled in under a refactor, and would break anyone grepping device logs for one.
        assertTrue(HaParentBridgeScript.navigationCore("DashieLite").contains("[DashieLite] eval error:"))
        assertTrue(HaParentBridgeScript.navigationCore("Dashie").contains("[Dashie] eval error:"))
    }

    @Test
    fun theCorePatchesRatherThanReplacesTheHistoryApi() {
        // `origPush.apply` is what makes this a wrapper rather than a hijack: HA's own
        // pushState must still run, and must run FIRST, or navigation breaks outright.
        val js = HaParentBridgeScript.navigationCore("X")
        assertTrue("pushState must delegate to the original", js.contains("origPush.apply(this,arguments)"))
        assertTrue("replaceState must delegate to the original", js.contains("origReplace.apply(this,arguments)"))
        assertTrue(
            "reportUrl must swallow its own failures — a URL report must never be able to " +
                "break the navigation it is reporting on",
            js.contains("function reportUrl(){try{")
        )
    }

    // ── both wiring paths must go through it ─────────────────────────
    /**
     * The "exercises both wiring paths" half. A mutation to the shared block reds the tests
     * above; a caller quietly reverting to its own inline copy reds this one.
     */
    @Test
    fun bothInjectorsUseTheSharedCore() {
        val kiosk = source("src/main/java/com/dashieapp/Dashie/halite/KioskCssInjector.kt").readText()
        val full = source("src/main/java/com/dashieapp/Dashie/MainHaKioskCssInjector.kt").readText()

        // BLIND guards: prove we are reading the files we think we are.
        assertTrue("BLIND: KioskCssInjector.kt has no buildParentBridgeScript — the anchor moved",
            kiosk.contains("fun buildParentBridgeScript()"))
        assertTrue("BLIND: MainHaKioskCssInjector.kt has no buildParentBridgeScript — the anchor moved",
            full.contains("fun buildParentBridgeScript()"))

        for ((name, src) in listOf("KioskCssInjector" to kiosk, "MainHaKioskCssInjector" to full)) {
            assertTrue(
                "$name no longer calls HaParentBridgeScript.navigationCore — HA's routing hooks " +
                    "have been duplicated again, which is what standing rule 1 forbids and what " +
                    "made row 158 hard to reason about",
                src.contains("HaParentBridgeScript.navigationCore(")
            )
            assertFalse(
                "$name has re-inlined the pushState patch instead of using the shared core",
                src.contains("var origPush=history.pushState")
            )
        }
    }

    // ── the no-behaviour-change guard ────────────────────────────────
    /**
     * 🔴 The mistake a careless share would have made. The two scripts were NOT identical: the
     * kiosk copy also relays the ingress_session cookie and hassTokens to the parent and polls
     * localStorage every 5 s. Collapsing them into one script would have started pushing HA
     * tokens to the parent in full/linked mode — not a no-op, and not something a refactor is
     * allowed to do.
     */
    @Test
    fun theKioskOnlyRelaysDoNotLeakIntoFullMode() {
        // ⚠️ Strip comment lines before matching, and use CODE-shaped needles. The first draft
        // searched for the bare words and failed on this file's own comment explaining that full
        // mode must NOT relay them — a predicate matching the defect's NAME instead of the
        // defect. The comment is the right thing to keep; the test had to get smarter.
        fun code(f: File) = f.readLines()
            .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
            .joinToString("\n")

        val full = code(source("src/main/java/com/dashieapp/Dashie/MainHaKioskCssInjector.kt"))
        val kiosk = code(source("src/main/java/com/dashieapp/Dashie/halite/KioskCssInjector.kt"))

        for (kioskOnly in listOf("relayHaTokens(", "'ingress_session='", "getItem('hassTokens')")) {
            assertTrue(
                "BLIND: `$kioskOnly` is not in KioskCssInjector either — this test is asserting " +
                    "the absence of something that no longer exists anywhere, which proves nothing",
                kiosk.contains(kioskOnly)
            )
            assertFalse(
                "$kioskOnly leaked into the full/linked injector. That mode does not relay HA " +
                    "credentials to the parent and must not start doing so under a refactor.",
                full.contains(kioskOnly)
            )
        }
    }

    @Test
    fun theCoreIsSelfContainedAndNotWrappedInItsOwnIife() {
        // Callers append their own statements inside one shared IIFE, exactly as when the block
        // was inline. If the core started closing its own function the extras would land outside
        // it and `reportUrl` would be undefined for them.
        val js = HaParentBridgeScript.navigationCore("X")
        assertFalse("the core must not open its own IIFE", js.trimStart().startsWith("(function()"))

        // ⚠️ RELAXED 2026-09-21, deliberately, and the reason is recorded because relaxing an
        // assertion to admit new code is exactly how a guard rots.
        // It used to read `0 == js.split("})();").size - 1` — no `})();` anywhere. The D-001
        // shim block is a SELF-CONTAINED IIFE: it opens and closes its own function, which is
        // safe, while the old assertion banned it by spelling rather than by effect.
        // The real invariant was never "no closes" — it is "do not NET-CLOSE the caller's
        // IIFE", because callers append their own statements after this string inside one
        // shared function. That is what is asserted now.
        // Fault-injected before being trusted: appending a bare `})();` to the core makes this
        // red, and appending a balanced `(function(){})();` leaves it green — so it still
        // catches the fault the original was written for.
        // An IIFE opener STARTS a statement. Anchoring on that is what separates it from a
        // callback like `setTimeout(function(){…},GAP)`, which opens a function and is closed
        // with `},GAP)` — counting those was the first version's bug (opens=2, closes=1).
        val opens = Regex("""(^|[\n;])\(function\(\)\{""").findAll(js).count()
        val closes = js.split("})();").size - 1
        assertEquals("the core must not net-close the caller's IIFE (opens=$opens closes=$closes)",
            opens, closes)
    }

    // ── D-001: the two legacy-frontend navigation shims ────────────────────────

    /** Both wiring paths must carry the shims — they are one shared block, not a hand-mirror. */
    @Test
    fun `both callers carry both D-001 shims`() {
        for (tag in listOf("Dashie", "DashieLite")) {
            val js = HaParentBridgeScript.navigationCore(tag)
            assertTrue("$tag: tab shim missing", js.contains("shim TAB "))
            assertTrue("$tag: sidebar shim missing", js.contains("shim SIDEBAR "))
            assertTrue("$tag: tab shim must dispatch location-changed",
                js.contains("new CustomEvent('location-changed')"))
            assertTrue("$tag: sidebar shim must do a real navigation",
                js.contains("location.href=href"))
        }
    }

    /**
     * 🔑 The anti-loop guard has to OUTLIVE the reload the sidebar shim causes.
     * A `var` is wiped by the page load, so a latch kept in one would be no guard at all —
     * this is the assertion that would have caught that mistake.
     */
    @Test
    fun `the anti-loop latch is in sessionStorage, not a variable`() {
        val js = HaParentBridgeScript.navigationCore("X")
        assertTrue("latch must READ from sessionStorage", js.contains("sessionStorage.getItem(KEY)"))
        assertTrue("latch must WRITE to sessionStorage", js.contains("sessionStorage.setItem(KEY"))
        assertTrue("a latched repeat must be refused", js.contains("if(latched(href))"))
        // and the write must happen BEFORE the navigation, or the reload outruns it
        val write = js.indexOf("latch(href)")
        val nav = js.indexOf("location.href=href")
        assertTrue("the latch must be written before navigating (write=$write nav=$nav)",
            write in 1 until nav)
    }

    /** Every other guard John asked for, pinned individually so losing one is visible. */
    @Test
    fun `the shim refuses to fire in each unsafe case`() {
        val js = HaParentBridgeScript.navigationCore("X")
        assertTrue("must ignore untrusted (programmatic) clicks", js.contains("if(!e.isTrusted)return;"))
        assertTrue("must do nothing when HA routed itself",
            js.contains("if(location.pathname!==before)return;"))
        // 2026-09-24: this used to read `js.contains("Date.now()-last<RATE_MS")` -- ONE shared
        // limit. That single number was 2000 ms, and user report `9d36ea92` showed it swallowing
        // 35 of 81 real tab taps (43%). The limits are now per-shim, so asserting the old
        // spelling would have been asserting the defect. Rather than just re-spell it, the
        // numeric relationship is pinned, because THAT is the thing that must stay true.
        assertTrue("the tab shim must rate-limit", js.contains("Date.now()-last<TAB_RATE_MS"))
        assertTrue("the sidebar shim must rate-limit", js.contains("Date.now()-last<NAV_RATE_MS"))
        val nums = Regex("(GAP|TAB_RATE_MS|NAV_RATE_MS)=(\\d+)").findAll(js)
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
        for (k in listOf("GAP", "TAB_RATE_MS", "NAV_RATE_MS")) {
            assertTrue("BLIND: `$k` was not found in the script -- nothing was compared", nums.containsKey(k))
        }
        assertTrue(
            "the tab limit (${nums["TAB_RATE_MS"]}) must stay at or above 2x the settle gap " +
                "(${nums["GAP"]}) -- below that the shim can race its own 'did HA route itself' check",
            nums["TAB_RATE_MS"]!! >= 2 * nums["GAP"]!!
        )
        assertTrue(
            "the tab limit (${nums["TAB_RATE_MS"]}) must stay well under the sidebar limit " +
                "(${nums["NAV_RATE_MS"]}): the sidebar RELOADS THE DOCUMENT and is where the loop " +
                "risk lives, so only the tab path is allowed to be fast",
            nums["TAB_RATE_MS"]!! < nums["NAV_RATE_MS"]!!
        )
        assertTrue(
            "the tab limit (${nums["TAB_RATE_MS"]}) must clear the shortest real dropped tap " +
                "measured in the field (393 ms, report 9d36ea92) or the fix does not fix it",
            nums["TAB_RATE_MS"]!! <= 400
        )
        assertTrue("must not re-navigate to the current path (tab)", js.contains("shim DROP tab-same"))
        assertTrue("must not re-navigate to the current path (sidebar)", js.contains("shim DROP sidebar-same"))
    }

    /** Standing rule 2 — a refusal that says nothing is a refusal nobody can debug. */
    @Test
    fun `every refusal announces itself`() {
        val js = HaParentBridgeScript.navigationCore("X")
        val drops = Regex("shim DROP ").findAll(js).count()
        assertTrue("expected every early return to log a DROP, found $drops", drops >= 5)
    }

    /**
     * The specific silence that shipped D-001 half-broken, pinned by name.
     *
     * 1.1.5 walked for `ha-md-list-item` only. On the reporter's frontend the sidebar rows are
     * `ha-list-item-button`, so the walk fell through to a BARE `return` -- and his upload showed
     * 21 sidebar clicks with zero shim events of any kind, successes and drops alike. "The shim
     * does not recognise this element" and "nobody touched the sidebar" were indistinguishable,
     * and the string tests in this very file were all green while it happened.
     *
     * Note what is deliberately NOT asserted: that every unmatched click logs. It must not --
     * logging every click in the document would drown the channel it reports on. The invariant
     * is narrower and is the one that matters: a click that DID reach a recognised nav container
     * and still could not be resolved has to say so.
     *
     * Behavioural coverage (does the selector actually FIRE against these DOM shapes) lives in
     * `test-rig/js/nav-shim-harness.js`, which runs this script for real. A string test cannot
     * catch a selector that does not match; that is precisely how this defect shipped.
     */
    @Test
    fun `a nav click that resolves to nothing is not allowed to be silent`() {
        val js = HaParentBridgeScript.navigationCore("X")
        assertTrue(
            "the unresolvable-nav-row path must announce itself -- this is the exact silence " +
                "that cost D-001 a release",
            js.contains("shim DROP nav-no-href")
        )
        assertFalse(
            "the sidebar walk must no longer be hard-wired to a single frontend's element name",
            js.contains("if(g==='ha-md-list-item'){item=p[i];break;}")
        )
        for (el in listOf("ha-md-list-item", "ha-list-item-button")) {
            assertTrue("the walk must recognise `$el` as a sidebar row", js.contains("'$el':1"))
        }
        for (nav in listOf("ha-sidebar", "ha-list-nav")) {
            assertTrue("the walk must recognise `$nav` as a sidebar container", js.contains("'$nav':1"))
        }
    }

    /**
     * Seam rule: the shim reports through the channel that already exists
     * (`ha-nav-click` -> `reportKioskUi` -> PersistentLog). A new postMessage type would be a
     * new cross-boundary contract and a new `DashieJSBridge` budget line for nothing.
     */
    @Test
    fun `the shim adds no new parent message type`() {
        val js = HaParentBridgeScript.navigationCore("X")
        val types = Regex("""type\s*:\s*'([a-z-]+)'""").findAll(js).map { it.groupValues[1] }.toSet()
        assertEquals("the script must post only its two existing types, found $types",
            setOf("ha-url-changed", "ha-nav-click"), types)
    }
}
