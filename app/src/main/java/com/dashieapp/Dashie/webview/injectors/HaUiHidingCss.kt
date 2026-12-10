package com.dashieapp.Dashie.webview.injectors

/**
 * The CSS rules that hide Home Assistant's own chrome, for the parts where all three injectors
 * already agree.
 *
 * ## What this is, and what it deliberately is not
 * `KioskCssInjector`, `HaUiHidingInjector` and `MainHaKioskCssInjector` each carry their own copy
 * of this CSS. Measured rule by rule on 2026-09-24 (D-123): **40 rules, 10 unique to a single
 * file, and of the 18 that appear in more than one, 10 are byte-identical and 8 differ.** This
 * file holds **only those 10**, verbatim, so adopting it is provably not a behavior change.
 *
 * ## ⚠️ The 8 that differ are NOT here, on purpose
 * They form two coherent clusters, and each is a real decision rather than drift to be tidied:
 *  · **drawer** — `:host`, `#drawer`, `.mdc-drawer`, `aside`, `.mdc-drawer-app-content`
 *  · **header** — `.mdc-top-app-bar`, `app-header`, `#view`
 * The header cluster is not even the same MECHANISM in each file: kiosk interpolates a width
 * computed in Kotlin, while the other two read a CSS custom property. Collapsing either cluster
 * would change what at least one mode renders, and this chain has already shipped three half-fixes
 * (D-002, D-003a, D-043) precisely because changes to it landed in some copies and not others. So
 * the clusters stay per-caller until someone decides them deliberately, with the divergence
 * recorded in D-123 rather than lost.
 *
 * ## 📌 One rule here was nearly recorded as divergent, and was not
 * The two positional `ha-icon-button[slot="actionItems"]` rules read as DIFFERING across all three
 * files under a regex that collects quoted string literals — because kiosk builds its bodies as
 * `'sel{' + HIDE_BUTTON_RULES + '}'` and the variable is not inside the quotes. They are
 * identical. Anything that measures CSS or JS held as Kotlin strings has to resolve the
 * concatenation first; a source-grep fails on a string-concatenating source before it fails
 * anywhere else.
 *
 * What kiosk genuinely has and the other two lack is the DEFENSIVE half of those selectors —
 * `[label*="Search" i]`, `[aria-label*=…]`, `[title*=…]` and the element-name forms. That is a
 * fourth half-fix, not a variant, and it is adopted in its own separately-revertable commit.
 */
object HaUiHidingCss {

    /** The rule body every "hide this toolbar button" rule uses. Byte-identical in all three. */
    const val HIDE_BUTTON_RULES: String =
        "display:none !important;visibility:hidden !important;width:0 !important;" +
            "height:0 !important;overflow:hidden !important;opacity:0 !important;" +
            "pointer-events:none !important;"

    /**
     * Zeroes the drawer-width custom properties everywhere, including for custom cards.
     *
     * ⚠️ `--mdc-drawer-width` is load-bearing for **Bubble Card**, which reads it to centre its
     * popups (`left: calc(var(--mdc-drawer-width, 0px) / 2 + 50% - …)`). Without these the popups
     * sit off-centre whenever the sidebar is hidden — a rule that looks cosmetic and is not.
     * Present in kiosk and hiding; `mainha` has never carried it.
     */
    const val DRAWER_WIDTH_VARS: String =
        "*{--mdc-drawer-width:0px !important;--app-drawer-width:0px !important;}" +
            ":root, html, body, home-assistant{--mdc-drawer-width:0px !important;" +
            "--app-drawer-width:0px !important;}" +
            ".bubble-pop-up, .bubble-pop-up-container, .bubble-backdrop, [class*=\"bubble\"]" +
            "{--mdc-drawer-width:0px !important;--app-drawer-width:0px !important;}" +
            ".bubble-pop-up{left:50% !important;transform:translateX(-50%) !important;}"

    /**
     * The 2026.6+ drawer. **This is the D-003a fix and it is SHARED deliberately.**
     *
     * Home Assistant replaced `ha-drawer`'s internals between frontend `20260429.4` (MDC:
     * `#drawer`, `.mdc-drawer`, `aside`, `.mdc-drawer-app-content`, sized by
     * `--mdc-drawer-width`) and `20260527.0` (Web Awesome). The docked tree is now
     * `.layout > .sidebar-shell > slot` plus `.app-content`, sized by `--ha-sidebar-width`;
     * the narrow/modal case renders a `<wa-drawer>`. Read from the tagged sources, not inferred.
     *
     * So on any HA at or above 2026.6 the MDC drawer rules in all three injectors match NOTHING:
     * the style element injects, reports success, and the sidebar stays on screen. That is
     * D-003a, still open on a reporter's Fire TV through 1.1.5, and the `haSidebarEffect` probe
     * names it exactly — `injectedStyles:"sidebar"` + `sidebarRenderedWidth:255` + `display:flex`.
     *
     * ## ⚠️ Why this one is shared when the drawer cluster above is explicitly NOT
     * The eight divergent drawer rules stay per-caller because each difference is a real decision
     * with history. These four have no history: they are new, and identical in all three by
     * construction. Copying them into three files would manufacture exactly the divergence D-123
     * exists to stop, and would be a fourth half-fix on the chain that has already shipped three.
     *
     * ## 📌 The MDC rules are KEPT, not replaced
     * Anyone below 2026.6 still needs them — including John's own box at core 2026.5.4, whose
     * served `app.js` greps `mdc-drawer` x2 and `wa-drawer` x0. That version gap is why two
     * "cannot reproduce" verdicts on D-003a were both honest and both useless.
     */
    const val MODERN_DRAWER_HIDE: String =
        ":host{--ha-sidebar-width:0px !important;}" +
            ".sidebar-shell{display:none !important;width:0 !important;" +
            "border-inline-end:none !important;}" +
            "wa-drawer{display:none !important;}" +
            ".app-content{padding-inline-start:0 !important;width:100% !important;}"

    /**
     * `--ha-sidebar-width` zeroed in the LIGHT DOM, for custom cards that read it.
     *
     * 🔴 **This is not decoration and it must not be folded into [MODERN_DRAWER_HIDE].** That one
     * is injected into `ha-drawer`'s shadow root, and a `:host` declaration there is invisible to
     * anything resolving the property out in the document — which is where custom cards live.
     *
     * **Bubble Card is the concrete case.** It used to read `--mdc-drawer-width`, which is what
     * [DRAWER_WIDTH_VARS] above exists for. It does not any more: its shipped bundle has **zero**
     * `var(--mdc-drawer-width…)` reads, and its own comment says the token is *"deliberately gone
     * from this chain: HA drops `--ha-sidebar-width` when the sidebar is hidden, and the legacy
     * token then re-adds a sidebar that is not on screen, pushing this pop-up off to the side"*.
     * Its live chain is `var(--bubble-content-inline-start, var(--ha-sidebar-width, 0px))`.
     *
     * ⇒ the moment D-003a actually hides the sidebar, a still-readable `--ha-sidebar-width` insets
     * popups for a sidebar that is no longer there — verbatim the defect Bubble Card cites as its
     * own issue #2537, caused by us instead of by the legacy token.
     *
     * ⚠️ **So the acceptance test for D-003a is a popup's RENDERED POSITION, not the sidebar's
     * width.** An unread custom property is indistinguishable from a working one at every layer
     * except the pixels: nothing in the injector, the CSS, or the logs can tell you it stopped
     * mattering. `DRAWER_WIDTH_VARS` has been a silent no-op for exactly that reason and no
     * instrument we had could have gone red for it.
     */
    const val MODERN_SIDEBAR_WIDTH_VARS: String =
        "*{--ha-sidebar-width:0px !important;}" +
            ":root, html, body, home-assistant{--ha-sidebar-width:0px !important;}"

    /**
     * **The D-003a recurrence fix (2026-10-06). Pins `--ha-sidebar-width` on `home-assistant-main`
     * ITSELF, where neither a document rule nor a lost shadow style can be the single point of
     * failure.**
     *
     * ## Why this exists when [MODERN_DRAWER_HIDE] already hides the drawer
     * `MODERN_DRAWER_HIDE` is injected into `ha-drawer`'s shadow root — and on 2026-10-06 John's
     * Samsung (`vc327`, which demonstrably CONTAINS `df7c39fa`) was found with **that style gone
     * from `ha-drawer.shadowRoot` and the sidebar back at 256 px**, 18 h 28 m into an uptime. The
     * styles injected into `hui-root` by the SAME pass were all still present, so this is not a
     * general re-render wipe; only the drawer's copy was lost. **Nothing re-applies it**: the
     * injector clears its retry interval on first success, and a `MutationObserver` on
     * `home-assistant.shadowRoot` cannot see mutations inside the nested `ha-drawer.shadowRoot`.
     *
     * ## Why pinning on the ANCESTOR is immune rather than merely reparative
     * HA sizes the drawer with `.sidebar-shell{width:var(--ha-sidebar-width)}`. That variable is
     * re-declared INSIDE `home-assistant-main`'s own shadow root
     * (`:host([expanded]){--ha-sidebar-width:calc(256px + …)}`), which is why
     * [MODERN_SIDEBAR_WIDTH_VARS] — a document-level rule — provably cannot reach it: a document
     * stylesheet does not match an element inside a shadow root. An **inline** declaration on the
     * host beats that `:host` rule, inherits through the boundary, and **lives on an ancestor
     * OUTSIDE `ha-drawer`, so a drawer replacement cannot carry it away.**
     *
     * ## 📐 Device-proven against a MANUFACTURED fault, not a healthy page
     * On the live Samsung over CDP: baseline `0px` → delete the style from `ha-drawer.shadowRoot`
     * (exactly what the bug does) → **`256px`** (the negative control CAN fail, and did) → apply
     * this pin with the fault still present → **`0.667px`** → remove the pin → **`256px`** again.
     * An earlier probe that skipped the fault injection measured four greens on an already-healthy
     * page and proved nothing; do not repeat that.
     *
     * ## ⚠️ This is NOT the whole fix, and the residue is deliberate
     * `0.667px`, not `0`, is `.sidebar-shell`'s `border-inline-end` painting under
     * `box-sizing:border-box`. Only a rule inside `ha-drawer`'s shadow root can remove it —
     * [MODERN_DRAWER_HIDE] already carries `border-inline-end:none` — and zeroing `--divider-color`
     * from out here would hit every divider in HA. **So this and the shadow style are
     * COMPLEMENTARY, not alternatives:** this one guarantees the LAYOUT is right even when the
     * shadow style is gone; the shadow style removes the hairline.
     *
     * Written as a self-contained function expression so each caller can pass whatever it happens
     * to name its `home-assistant-main` local (`main` in two copies, `haMain` in the third) rather
     * than depending on a variable name.
     */
    const val ANCESTOR_SIDEBAR_WIDTH_PIN: String =
        "(function(el){" +
            "try{" +
            "if(!el){console.log('[DashieLite] DROP: sidebar-width pin - no home-assistant-main');return;}" +
            "if(el.style.getPropertyValue('--ha-sidebar-width')==='0px')return;" +
            "el.style.setProperty('--ha-sidebar-width','0px','important');" +
            "console.log('[DashieLite] D-003a: pinned --ha-sidebar-width on home-assistant-main');" +
            "}catch(e){console.log('[DashieLite] DROP: sidebar-width pin failed: '+e.message);}" +
            "})"

    /** The hamburger. All three agree; kiosk additionally hides `ha-button-menu` (its own rule). */
    const val MENU_BUTTON: String = "ha-menu-button{display:none !important;}"

    /** Toolbar geometry once the menu button is gone. Identical in all three. */
    const val TOOLBAR: String =
        ".toolbar{width:100% !important;margin-left:0 !important;padding-left:16px !important;}"

    /** The header bar itself. Identical in all three. */
    const val HEADER_CHROME: String =
        ".header{display:none !important;}app-toolbar{display:none !important;}"

    /** The search button, by its usual slot position. Identical in all three. */
    val SEARCH_BY_POSITION: String =
        "ha-icon-button[slot=\"actionItems\"]:first-of-type{$HIDE_BUTTON_RULES}"

    /** The assistant button, by its usual slot position. Identical in all three. */
    val ASSISTANT_BY_POSITION: String =
        "ha-icon-button[slot=\"actionItems\"]:nth-of-type(2){$HIDE_BUTTON_RULES}"
}
