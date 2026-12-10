package com.dashieapp.Dashie.webview.injectors

/**
 * The ONE walk from `document` down to Home Assistant's `hui-root` shadow root, and the ONE
 * observer that keeps it armed.
 *
 * ## Why this exists
 * The chain `home-assistant → home-assistant-main → partial-panel-resolver → panel → hui-root`
 * was hand-written **six times** across three live injectors — twice in each, once for the
 * synchronous "style it now" path and once for the subview observer. Every fix to it has so far
 * been applied to some copies and not others:
 *  · **D-074** taught the walk HA's newer `ha-panel-home` — and reached the FIRST chain in all
 *    three files and the second in none.
 *  · **D-043** then fixed a one-shot observer that never re-armed — in one file.
 * The copy running on John's Fire TV was an unfixed one. Three half-fixes, three rows, one walk.
 *
 * ## ⚠️ How to tell a COPY of this walk from something that merely looks like one
 * **A focus-finder and a hiding rule traverse identical HA internals with opposite intents.**
 * `WebViewJsInjector` walks `ha-drawer` / `hui-view` / `hui-root` to find the next d-pad focus
 * target on an HA login page; it is NOT a copy of this and must not be folded in. Selector
 * overlap is not the signature — **traversal chain plus hiding intent** is. Derived 2026-09-24
 * while building this file: a `ha-sidebar` grep returned exactly one file and it was the wrong
 * one, and an exact-block detector had already missed a real copy by being too strict. The next
 * person to sweep this chain will start from selectors, as I did.
 *
 * ## Two shapes, because the callers genuinely need two
 * The six sites were not six copies of one function — they were three of each of:
 *  · a **synchronous** resolve-or-null, for "style whatever is on screen right now"
 *    (`KioskCssInjector.getHuiRootShadow`);
 *  · a **retrying arm**, which waits for HA to finish building the panel and then observes it
 *    (`HaUiHidingInjector.startSubviewObserver`).
 * Collapsing them into one shape would have made one of the two callers wrong, so both are here
 * and both use the same walk.
 *
 * ## ⚠️ One of the six sites is deliberately NOT migrated, and that is not unfinished work
 * `HaUiHidingInjector`'s walk stays hand-written (A, 2026-09-28). Two of the three injectors were
 * migrated that day because they armed once and were stranded when HA replaced `hui-root`; that
 * file already re-arms on its own (`_lovelaceObserver`), so the justification never applied to it.
 *
 * 🔴 **AMENDMENT (A, 2026-10-18): THAT SENTENCE CLAIMS MORE THAN THE CODE DOES, AND HA WAS RIGHT TO
 * FLAG IT.** "Already re-arms on its own" is true of two paths and false of a third. Measured by reading
 * every reference to the re-arm hook rather than reasoning about the shape:
 *  · `hui-root` replaced under the panel → re-arms. `_lovelaceObserver` watches
 *    `ha-panel-lovelace.shadowRoot` (`HaUiHidingInjector.kt:486`) and is disconnected + rebound on every
 *    pass (`:469-470`), so it does not strand itself.
 *  · a navigation → re-arms. The `location-changed` listener calls `window._dashieArmSubviewObserver()`
 *    after 300 ms (`:415`), which is the ONLY caller of that hook in the repo (the other four references
 *    are two definitions and a test).
 *  · 🔴 `ha-panel-lovelace` ITSELF replaced with no `location-changed` → **nothing re-arms.** The
 *    observer is left on a detached shadow root and the hand-written walk never runs again.
 * ⇒ X's hypothesis (via HA) that `_lovelaceObserver` is stranded across a panel swap is **too strong as
 * stated** — a navigation does rebind it — but the gap it names is real, and it is exactly the reporter's
 * "after further idle" with no navigation (D-043, AkimboDadz). **REASONED FROM SOURCE, NOT MEASURED**, by
 * X and O; I verified the reader count and the three paths, not the DOM behaviour.
 * ⚠️ So this exemption rests on a premise that is now OPEN, and whether to migrate after all is **O's
 * call as part of D-043's fix**, not a comment to tidy afterwards. Do not read the paragraph above as
 * settled while this amendment stands.
 *
 * 🔴 **AND A LARGER DOUBT ABOUT WHETHER THIS FILE RUNS AT ALL ON THE REPORTER'S PATH — found by HA,
 * verified here, REASONED not measured.** `connection.hasAddonUrl` is a hardcoded `get() = true`
 * (`ConnectionPreferences.kt:288-290`, KDoc: "Always true now that overlay is bundled in APK"), so the
 * gate at `DashieWebViewClient.kt:1113` reduces to `ALLOW_URL_CONFIG && !isShellPageUrl(url)` → return.
 * `isShellPageUrl` matches ONLY `<ha-origin>/kiosk-shell` (`OverlayInjector.kt:103-111`), and
 * `ALLOW_URL_CONFIG` is `true` on every flavour but one (`build.gradle.kts`). ⇒ `injectHaUiHidingCss`
 * (`:1194`) runs only when the finished URL **is** the shell page; a Lovelace dashboard load takes the
 * early return. In the shell architecture that is correct and intended (the dashboard is an iframe and
 * `KioskCssInjector` styles it) — but `hasAddonUrl` was once a real per-device condition, false for a
 * plain HA connection, and on that path this gate used to fall through and run the injector.
 * ⇒ **if the reporter's device is not on the shell path, none of the D-043 work in this file executes
 * there.**
 *
 * 🔴 **RETRACTED, SAME DAY (A, 2026-10-18), AND IT WAS TRAP 336 WITH MY OWN PROSE AS THE SOURCE.** The
 * sentence here said the symptom would then belong to `KioskCssInjector`, "the SYNCHRONOUS resolve-or-null
 * caller [with] no observer at all". **That is false. HA caught it; I verified the correction at source.**
 * `KioskCssInjector:649` calls [script] and therefore arms BOTH observers — `_dashieSubviewObserver`
 * (`:160-162`) and `_dashiePanelObserver` on `r.panel.shadowRoot` (`:168-173`). Its `getHuiRootShadow`
 * (`:936`) is a one-line wrapper around the shared walk, kept for readability, and its own comment says
 * *"This WAS the synchronous copy its KDoc names"* — past tense.
 * 📌 **How I got it wrong: I read the §"two shapes" list at the top of THIS file — my own month-old prose
 * — and inferred that file's present state from it.** The list describes one call site, not the file's
 * observer story, and the file changed afterwards. A doc comment is a claim about intent, never evidence
 * of present state; that is the exact sub-rule trap 336 exists for, and the KDoc I trusted was mine.
 * ⇒ `KioskCssInjector`'s real D-043 defect was narrower and is already FIXED (2026-10-07): the observers
 * were armed but `tryInject()` was missing from its re-apply callback, so a replaced `hui-root` came back
 * unstyled with nothing to restore it (its own note, `KioskCssInjector:649-661`). A callback-content bug,
 * not an absent observer. **The shell path is covered; do not go looking there on my say-so.**
 *
 * 📌 **The measurement that settles whether THIS file runs, refined by HA:** `injectHaUiHidingCss` ends
 * with `Log.i(TAG, "Halite: Injected HA kiosk CSS (…)")`. ⚠️ On a shell build that line appearing on the
 * **shell page** load and NOT on dashboard loads is the EXPECTED-PASS shape, since a dashboard URL can
 * never reach `:1194` — so "absent on a dashboard load" is not evidence of a fault, and reading it as one
 * was the next mistake waiting to happen. **The discriminator is whether it appears AT ALL.** Nobody has
 * taken that reading; until someone does, neither this exemption nor its premise is the thing standing
 * between the reporter and a fix.
 *
 * 🔴 **AND THE GAP IS WIDER ON THE PATHS THAT SERVE DASHBOARDS, NOT NARROWER (source-reasoned,
 * A 2026-10-18; nobody's row yet).** All three paths have a `location-changed` listener, but **only one of
 * them RE-ARMS**, and presence is not re-arming:
 *  · `HaUiHidingInjector:415` → calls `window._dashieArmSubviewObserver()` after 300 ms. **The only
 *    navigation re-arm in the repo.**
 *  · `KioskCssInjector:1045` → `tryInject(); updateHeaderForSubview(); updateBackButton();` after 150 ms.
 *    **Re-applies, never re-arms.**
 *  · `MainHaKioskCssInjector:422` → `applyKioskStyles()` twice. **Re-applies, never re-arms.**
 * Their only calls to `dashieArmSubviewObserver` are the t=3 s INITIAL arms (`KioskCssInjector:1079`,
 * `MainHaKioskCssInjector:441`), 34 and 19 lines below their listeners respectively.
 * ⇒ on those two paths a replaced panel strands `_dashiePanelObserver` **with no second trigger at all**,
 * where this file would still recover on the next navigation. So the no-`location-changed` panel swap is
 * the narrow case HERE and the **general** case there — and `KioskCssInjector` is the copy that serves
 * dashboards on a shell build.
 * ⚠️ I nearly missed this twice over: my first grep was for the GLOBAL name
 * (`_dashieArmSubviewObserver`) and would never have found a local call, and the local calls that exist
 * turned out to be initial arms rather than re-arms. **A grep for one symbol answers about that symbol,
 * not about the behaviour.**
 *
 * 🔑 **Related seam, same read:** `window._dashieArmSubviewObserver` has **two writers** — [script]
 * (`:230`; I first cited `:214`, which is a CALL SITE — O caught it and I verified the assignment's line)
 * and `HaUiHidingInjector:495` — and one caller. Last writer wins, so which copy's observers a
 * navigation re-arms depends on injection order, and the file owning the only re-arm trigger is the one
 * the `:1113` gate restricts to the shell page. Not asserted as a bug; recorded because it reads as
 * working until two injectors run in the other order.
 * And its walk reports **eleven** distinct `logWaitOnce` failure messages naming the step that
 * failed, where [script]'s `dashieResolveHuiRoot` returns **null silently** — so migrating it would
 * trade eleven specific diagnostics for one silent null, in the one copy with no bug. That is a
 * standing-rule-2 loss, not a tidiness gain.
 *
 * ⇒ **Five of six sites is the intended end state**, not a job half done. Revisit only if this file
 * grows an optional per-step reporter; until then a duplicate walk that reports beats a shared walk
 * that does not. The decision is recorded at the walk itself as well, because that is where someone
 * will be standing when they consider finishing it.
 *
 * ## What is deliberately parameterised
 * The console tag (`[DashieLite]` in kiosk, `[Dashie]` in full mode) and the re-apply callback,
 * exactly as [HaParentBridgeScript] parameterises its own. Nothing else: the walk itself is
 * identical in all six sites and any future difference between them is a bug, not a variant.
 */
object HaUiTraversal {

    /** Every panel element that can host a `hui-root`. */
    private const val PANELS = "ha-panel-lovelace, ha-panel-home"

    /**
     * JS defining the shared traversal. Returned WITHOUT an enclosing IIFE so callers can append
     * it inside the one they already have, like [HaParentBridgeScript].
     *
     * Defines:
     *  · `dashieResolveHuiRoot()` → `{panel, huiRoot, shadow}` or `null` — one pass, no retry.
     *  · `dashieHuiRootShadow()` → the `hui-root` shadow root or `null` (the synchronous callers).
     *  · `dashieArmSubviewObserver()` → retries until the panel exists, observes it, and re-arms
     *    when `hui-root` is replaced. Also published as `window._dashieArmSubviewObserver`,
     *    because the navigation handlers call it after a panel swap.
     *
     * @param tag console prefix, e.g. `[DashieLite]`.
     * @param onChange a JS statement re-applying the caller's styles, e.g. `applyKioskStyles();`.
     *   Must be idempotent — it is called on every mutation.
     */
    fun script(tag: String, onChange: String): String = """
        // ── Shared HA traversal (HaUiTraversal.kt) ──────────────────────────────
        function dashieResolveHuiRoot() {
            try {
                const ha = document.querySelector('home-assistant');
                if (!ha || !ha.shadowRoot) return null;
                const main = ha.shadowRoot.querySelector('home-assistant-main');
                if (!main || !main.shadowRoot) return null;
                const pp = main.shadowRoot.querySelector('partial-panel-resolver');
                if (!pp) return null;
                // BOTH panel names. ha-panel-home is HA's newer default, and querying only
                // ha-panel-lovelace is how D-074/D-043 stayed half-fixed: the code was authored
                // and simply never reached on the panel most users are actually on.
                const panel = pp.querySelector('$PANELS');
                if (!panel || !panel.shadowRoot) return null;
                const huiRoot = panel.shadowRoot.querySelector('hui-root');
                if (!huiRoot || !huiRoot.shadowRoot) return null;
                return { panel: panel, huiRoot: huiRoot, shadow: huiRoot.shadowRoot };
            } catch (e) { return null; }
        }

        function dashieHuiRootShadow() {
            const r = dashieResolveHuiRoot();
            return r ? r.shadow : null;
        }

        var _dashieSubviewObserver = null;
        var _dashiePanelObserver = null;
        var _dashieArmWaits = 0;
        var _dashieArmThrows = 0;
        function dashieArmSubviewObserver() {
            try {
                const r = dashieResolveHuiRoot();
                if (!r) {
                    // Standing rule 2 — this retry used to be SILENT. A loop that can spin
                    // forever with no output makes "still waiting for hui-root", "throwing
                    // every second" and "armed fine but the log rolled" observationally
                    // identical, which is the file's own diagnostic job failing. Logged on the
                    // first pass and every 30th after, so a stuck loop stays visible without
                    // becoming the noise that rolls the buffer.
                    _dashieArmWaits++;
                    if (_dashieArmWaits === 1 || _dashieArmWaits % 30 === 0) {
                        console.log('$tag Subview observer waiting — hui-root not resolved after ' + _dashieArmWaits + ' attempt(s)');
                    }
                    setTimeout(dashieArmSubviewObserver, 1000); return;
                }
                _dashieArmWaits = 0;

                if (_dashieSubviewObserver) _dashieSubviewObserver.disconnect();
                _dashieSubviewObserver = new MutationObserver(function() { $onChange });
                _dashieSubviewObserver.observe(r.shadow, { childList: true, subtree: true });

                // Re-arm when hui-root itself is swapped out. Rebound on every pass, or a
                // replaced panel strands this observer too — the second half of D-043, and the
                // half that is invisible until someone changes dashboards twice.
                if (_dashiePanelObserver) _dashiePanelObserver.disconnect();
                _dashiePanelObserver = new MutationObserver(function() {
                    console.log('$tag hui-root replaced under the panel — re-applying and re-arming');
                    $onChange
                    dashieArmSubviewObserver();
                });
                _dashiePanelObserver.observe(r.panel.shadowRoot, { childList: true });

                console.log('$tag Subview observer armed on hui-root');
            } catch (e) {
                // Also previously silent, and worse than the wait above: this one means the
                // traversal is THROWING, not merely early. Same once-then-periodic shape.
                _dashieArmThrows++;
                if (_dashieArmThrows === 1 || _dashieArmThrows % 30 === 0) {
                    console.log('$tag Subview observer failed to arm (attempt ' + _dashieArmThrows + '): ' + (e && e.message ? e.message : e));
                }
                setTimeout(dashieArmSubviewObserver, 1000);
            }
        }
        // The navigation handlers re-arm through this after a panel swap.
        window._dashieArmSubviewObserver = dashieArmSubviewObserver;
    """.trimIndent()
}
