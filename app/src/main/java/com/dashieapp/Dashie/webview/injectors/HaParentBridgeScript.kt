package com.dashieapp.Dashie.webview.injectors

/**
 * The ONE implementation of the parent-bridge core injected into HA's HTML.
 *
 * ## Why this exists (standing rule 1, found while diagnosing row 158)
 * This block was **duplicated verbatim** in two live injectors:
 *  · `halite/KioskCssInjector` — the kiosk / HA-direct path
 *  · `MainHaKioskCssInjector` — the full / linked path (instantiated at `MainActivity.kt:702`)
 *
 * Both patch `history.pushState` / `history.replaceState` and listen for `popstate` /
 * `location-changed`. That is **the code that owns HA's client-side routing** — the exact
 * surface an external beta tester reported dead (GitHub dashie-android-app#1: HA sidebar
 * destinations and view tabs highlight but do not navigate until a WebView refresh). Two
 * independently-drifting copies of the routing hooks is the seam the standing rule forbids,
 * and it also made the bug harder to reason about: a control run in one mode says nothing
 * about the other, because it is literally different code.
 *
 * ## ⚠️ What is deliberately NOT shared
 * The two scripts were **not identical**, and collapsing them naively would have been a
 * behaviour change rather than a refactor:
 *  · the kiosk copy additionally relays the **ingress_session cookie** and **hassTokens** to
 *    the parent, and polls localStorage every 5 s. The full/linked copy does none of that,
 *    and must not start — pushing HA tokens to the parent in a mode that does not expect
 *    them is not a no-op.
 *  · the console tags differ (`[DashieLite]` vs `[Dashie]`), so the tag is a parameter and
 *    each caller keeps the string it had.
 *
 * So this object owns the **navigation + eval core only**. Each caller appends its own
 * extras, and `HaParentBridgeScriptTest` asserts the kiosk-only relays stay out of the
 * full-mode script.
 */
object HaParentBridgeScript {

    /**
     * The shared core: the `dashie-parent` postMessage handler (dispatch-event + eval) and
     * the URL-reporting hooks on every navigation path HA can take.
     *
     * Returned WITHOUT the enclosing `(function(){ … })();` so callers can append their own
     * statements inside the same IIFE, exactly as they did when the block was inline.
     *
     * @param logTag console prefix, e.g. `DashieLite` — preserved per caller, not unified.
     *
     * The capture-phase POINTERDOWN listener is the D-001 probe.
     *
     * ⚠️ It listened for `click` until 2026-09-20 and that was WRONG ON TOUCH, which is every device
     * this bug has been reported on. Device-proven on the Fire tablet: a tap that demonstrably
     * navigated HA (`HA_NAV: url /home/areas-boys_room` came from the hook three lines above, in the
     * same script, in the same document) produced NO click line at all. HA's cards drive their own
     * gesture handling off pointer events and suppress the synthesized `click`, so a `click`
     * listener is silent on precisely the hardware we need it on. `pointerdown` fires for mouse and
     * touch alike and cannot be suppressed by a later `preventDefault`.
     *
     * It reads `composedPath()[0]` rather than `e.target` because a composed event RETARGETS to the
     * shadow host: device-proven the same evening, `e.target` reported `home-assistant<body<html` for
     * every tap anywhere in HA — true, useless, and indistinguishable between a view tab and a card.
     * `composedPath()[0]` is the element actually under the finger, which is the whole question for
     * D-001 (did they tap a TAB, and did navigation follow). Falls back to `e.target` where
     * `composedPath` is unavailable. It reports only the TAG CHAIN of what
     * was clicked (at most four levels, crossing shadow boundaries via getRootNode().host) — never
     * text, ids, entity names or URLs, because these logs get attached to PUBLIC GitHub issues.
     * It is capture-phase so it still sees a click that something downstream swallows, which is
     * the whole point: a click with no `ha-url-changed` after it is the reported failure, and
     * without it the failing state and an idle screen look identical in an upload.
     */
    fun navigationCore(logTag: String): String = """
window.addEventListener('message',function(e){if(!e.data||e.data.source!=='dashie-parent')return;if(e.data.type==='dispatch-event'){var evt=e.data.detail?new CustomEvent(e.data.event,{detail:e.data.detail}):new CustomEvent(e.data.event);window.dispatchEvent(evt);}else if(e.data.type==='eval'){try{new Function(e.data.script)();}catch(ex){console.error('[$logTag] eval error:',ex);}}});
function reportUrl(){try{parent.postMessage({type:'ha-url-changed',url:location.href},'*');}catch(e){}}
var origPush=history.pushState;history.pushState=function(){origPush.apply(this,arguments);reportUrl();};
var origReplace=history.replaceState;history.replaceState=function(){origReplace.apply(this,arguments);reportUrl();};
window.addEventListener('popstate',function(){reportUrl();});
window.addEventListener('location-changed',function(){reportUrl();});
reportUrl();
document.addEventListener('pointerdown',function(e){try{var p=e.composedPath&&e.composedPath();var t=(p&&p.length)?p[0]:e.target,c=[],n=0;while(t&&n<4){c.push((t.tagName||'?').toLowerCase());t=t.parentElement||(t.getRootNode&&t.getRootNode().host);n++;}parent.postMessage({type:'ha-nav-click',detail:c.join('<')},'*');}catch(ex){}},true);
""".trimStart('\n') + legacyNavShims()

    /**
     * Board D-001: make HA's LEGACY (`frontend_es5`) build navigate again.
     *
     * ## The defect, and it is not ours
     * On the legacy bundle HA's `ha-tab-group` (a Shoelace `sl-tab-group`) **never emits its
     * activation event**, so `hui-root` is never told to route: the tab flips `aria-selected`
     * — local, cosmetic state — while `location.pathname` does not move and `location-changed`
     * fires **0 times**. Sidebar destinations show the identical signature — on a modern
     * frontend they are `ha-md-list-item`, `type=link`, with an `href` PROPERTY and no `<a>`;
     * ⚠️ **that is one frontend's spelling, not the contract** — see the 09-24 note below, where
     * assuming it was universal is exactly what left half of D-001 broken. Same app, same device, same
     * injections: `frontend_latest` navigates and `frontend_es5` does not.
     *
     * ## Why there are TWO shims and not one
     * Measured on the device before any of this was written:
     *  · **tab** — the router is healthy and was simply not told. `pushState` +
     *    `location-changed` re-rendered the view (50.1% of pixels). **No reload.**
     *  · **sidebar** — the same nudge moves the URL and the highlight and **the panel does not
     *    change**: `partial-panel-resolver` still held the old panel after 8 s with **zero JS
     *    requested**, i.e. it never attempted to resolve. There is nothing to nudge, so only a
     *    real navigation works (80.2% of pixels).
     * ⇒ shipping the tab shim and assuming the sidebar followed would have left the sidebar
     * broken while the log said we navigated.
     *
     * ## Why it cannot loop (John's question, 2026-09-21)
     * The trigger is a **click**, never a load, so a reload cannot re-fire it on its own. On top
     * of that, and in this order:
     *  1. `e.isTrusted` — a programmatic `element.click()` is ignored.
     *  2. the ~200 ms gate — if HA routed itself, we do nothing at all, so this is inert on
     *     every healthy build and there is no flavor gate to get wrong.
     *  3. same-path checks — we never navigate to where we already are.
     *  4. 🔑 **a latch in `sessionStorage`, not a variable.** The sidebar shim reloads the
     *     document, which **wipes every in-memory guard** — so the guard has to outlive it.
     *     Re-navigating to the same target inside [LATCH_MS] is refused. This is the one that
     *     makes a loop structurally impossible rather than merely unlikely.
     *  5. a rate limit — **per shim, and they are not the same number** (see below).
     *
     * Every refusal announces itself (`shim DROP …`, standing rule 2) through the **existing**
     * `ha-nav-click` channel — deliberately not a new bridge method, so this adds no contract
     * and no `DashieJSBridge` budget (seam rule: share the first copy).
     *
     * ## 🔴 2026-09-24 — what 1.1.5 got wrong, from the reporter's own upload
     * 1.1.5 shipped and the reporter (dashie-android-app#1) came back the same evening with
     * *"fixes this for view tabs but not for sidebar destinations"*. Report `9d36ea92` says why,
     * and **both defects were in this block**:
     *
     * **(a) The sidebar walk matched an element his frontend does not render.** His build's
     * sidebar rows are **`ha-list-item-button` inside `ha-list-nav`**; this code looked only for
     * `ha-md-list-item`. 21 sidebar clicks in that upload produced **zero sidebar shim events —
     * not one success and not one DROP**, because the walk fell through to a bare `return`. The
     * tab half worked only because `ha-tab-group-tab` happens to be spelled the same on both
     * frontend generations. ⇒ the walk now resolves an href from **either** item element, or
     * from an `<a>` **when the path also contains a sidebar container** — an href is what a
     * destination actually IS, so this stops tracking one frontend's spelling. The container
     * requirement is what keeps an ordinary content link from being shimmed.
     * ⚠️ `ha-md-list-item` alone still counts WITHOUT a container in the path: that is the
     * shipped, field-confirmed modern path, and making it newly conditional on finding
     * `ha-sidebar` within 24 hops would have risked breaking the users it already works for.
     *
     * **(b) `RATE_MS` was one shared number and it was far too large for tabs.** The same upload:
     * **46 `shim TAB` against 35 `shim DROP rate-limited`** — 43% of his real tab taps swallowed,
     * which he noticed and reported independently (*"if I click on a view tab too soon after
     * clicking on another one it highlights but doesn't change the page"*). Shortest gap between
     * a navigation and a dropped tap was **393 ms**, median 1335 ms. ⇒ **[TAB_RATE_MS] = 400**,
     * still 2× the 200 ms settle, while the sidebar keeps **[NAV_RATE_MS] = 2000** plus its
     * latch — that path reloads the document and is where the loop risk actually lives.
     * The rate check also moved BELOW the same-path checks so a `tab-same` is reported as
     * `tab-same` rather than being masked by the throttle.
     *
     * ## ⚠️ The diagnostic lesson, stated precisely
     * The bare `return` above was a standing-rule-2 violation: an unmatched element and a
     * sidebar nobody touched looked identical. It is now `shim DROP nav-no-href` — but **only
     * when the click was inside a recognised nav container**, because logging every click in the
     * document would drown the channel it reports on. A click that reaches no nav container at
     * all still returns silently, and that is deliberate.
     * 📌 What actually found this was the **pointerdown tag-chain probe** (see `navigationCore`),
     * which logs the composed path of every click. Note the honest chronology: that probe
     * shipped in **1.1.5, alongside these shims** — it was NOT in his 1.1.3/1.1.4 uploads, so
     * this could not have been caught earlier from logs we already had. It named the element in
     * the very first upload that carried it.
     *
     * ⚠️ Relief for our users, **not the repair** — the defect belongs upstream in HA's legacy
     * frontend and should be reported there. And the affected population GROWS on its own: the
     * bundle floor rises with every HA release, so a wall panel crosses the line on an update
     * it did not choose.
     */
    private fun legacyNavShims(): String = """
(function(){
var GAP=200,LATCH_MS=10000,TAB_RATE_MS=400,NAV_RATE_MS=2000,KEY='dashie-nav-shim',last=0;
var ITEMS={'ha-md-list-item':1,'ha-list-item-button':1},NAVS={'ha-sidebar':1,'ha-list-nav':1};
function say(d){try{parent.postMessage({type:'ha-nav-click',detail:d},'*');}catch(e){}}
function latched(t){try{var v=JSON.parse(sessionStorage.getItem(KEY)||'null');return !!(v&&v.t===t&&(Date.now()-v.at)<LATCH_MS);}catch(e){return false;}}
function latch(t){try{sessionStorage.setItem(KEY,JSON.stringify({t:t,at:Date.now()}));}catch(e){}}
function hrefOf(el){try{var h=el.getAttribute&&el.getAttribute('href');if(typeof h!=='string'&&typeof el.href==='string')h=el.href;return (typeof h==='string'&&h.charAt(0)==='/')?h:null;}catch(e){return null;}}
document.addEventListener('click',function(e){
if(!e.isTrusted)return;
var p=(e.composedPath&&e.composedPath())||[],tab=null,href=null,anchor=null,innav=false;
for(var i=0;i<p.length&&i<24;i++){var g=(p[i].tagName||'').toLowerCase();
if(g==='ha-tab-group-tab'){tab=p[i];break;}
if(NAVS[g]){innav=true;break;}
if(!href&&ITEMS[g])href=hrefOf(p[i]);
if(!anchor&&g==='a')anchor=hrefOf(p[i]);}
if(!tab){if(!href&&innav)href=anchor;if(!href&&!innav)return;}
var before=location.pathname;
setTimeout(function(){
if(location.pathname!==before)return;
if(tab){
var panel=tab.getAttribute('panel');
if(panel===null){say('shim DROP tab-no-panel');return;}
var seg=before.split('/').filter(Boolean);
if(!seg.length){say('shim DROP tab-no-dashboard');return;}
var target='/'+seg[0]+'/'+panel;
if(target===before){say('shim DROP tab-same');return;}
if(Date.now()-last<TAB_RATE_MS){say('shim DROP rate-limited tab');return;}
last=Date.now();say('shim TAB '+target);
history.pushState(null,'',target);
window.dispatchEvent(new CustomEvent('location-changed'));
return;}
if(!href){say('shim DROP nav-no-href');return;}
if(href===before){say('shim DROP sidebar-same');return;}
if(latched(href)){say('shim DROP latched '+href);return;}
if(Date.now()-last<NAV_RATE_MS){say('shim DROP rate-limited sidebar');return;}
latch(href);last=Date.now();say('shim SIDEBAR '+href);
location.href=href;
},GAP);
},true);
})();
""".trimStart('\n')
}
