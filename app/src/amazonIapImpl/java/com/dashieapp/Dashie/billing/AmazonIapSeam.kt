package com.dashieapp.Dashie.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.amazon.device.iap.PurchasingListener
import com.amazon.device.iap.PurchasingService
import com.amazon.device.iap.model.FulfillmentResult
import com.amazon.device.iap.model.Product
import com.amazon.device.iap.model.ProductDataResponse
import com.amazon.device.iap.model.PurchaseResponse
import com.amazon.device.iap.model.PurchaseUpdatesResponse
import com.amazon.device.iap.model.UserDataResponse

/**
 * REAL side of the Amazon-IAP seam — compiled ONLY into the `amazon` flavor.
 *
 * The Appstore SDK is callback-driven and singleton-shaped: you register ONE listener on
 * PurchasingService and every response arrives there, correlated by RequestId. That does
 * not fit a `suspend fun purchase()` shape, so this object keeps a small map of pending
 * requests rather than pretending the API is synchronous.
 *
 * 🔴 FULFILMENT IS DELIBERATELY DEFERRED UNTIL OUR SERVER SAYS YES. `notifyFulfillment`
 * is what tells Amazon the customer got what they paid for. Calling it on PurchaseResponse
 * (the natural place — the receipt is right there) would mark the purchase fulfilled even
 * when our own verify refused or could not answer, and the receipt would then stop being
 * re-delivered by getPurchaseUpdates. The customer would have paid, we would have granted
 * nothing, and the one mechanism that would have healed it is the one we just switched off.
 * So: verify first, fulfil only on a definite grant, and leave it UNFULFILLED on a
 * retryable failure precisely so Amazon re-delivers it on the next getPurchaseUpdates.
 */
object AmazonIapSeam {
    private const val TAG = "AmazonIapSeam"

    /**
     * Reads the Supabase JWT at CALL time. A provider rather than a string because the
     * token rotates — capturing one at start() would fail precisely on the slow purchases,
     * where the customer spent a while in Amazon's UI. Set by the host in start().
     */
    private var jwtProvider: (() -> String)? = null

    private var currentUserId: String? = null
    private val productCallbacks = mutableMapOf<String, (Map<String, AmazonIapProduct>) -> Unit>()
    private val purchaseCallbacks = mutableMapOf<String, (AmazonIapResult) -> Unit>()
    private var pendingPurchaseCallback: ((AmazonIapResult) -> Unit)? = null

    /** Row 211's shape on the PURCHASE path — see [AmazonIapPurchaseWatch]. The watch decides
     *  the attempt exactly once; whoever loses the race delivers nothing. */
    private var pendingPurchaseWatch: AmazonIapPurchaseWatch.Watch? = null
    private val purchaseHandler = Handler(Looper.getMainLooper())

    fun isSupported(): Boolean = true

    /** Set the first time anything gives us a Context, so entry points WITHOUT an Activity
     *  parameter (loadProducts, restorePurchases) can still start the SDK rather than throw. */
    private var appContext: Context? = null
    private var started = false

    /**
     * 🔴 THE GUARD THIS UNIT SHIPPED WITHOUT, and its absence crashed the app on a Fire TV
     * on 2026-09-04: `PurchasingService.getProductData` throws
     * `IllegalStateException: You must register a PurchasingListener before invoking this
     * operation`, on the main thread, inside a broadcast receiver — so pressing the ONE
     * button we offer a trial-expired Amazon customer killed the process.
     *
     * The cause was not a wrong call: it was that [start] — which registers the listener,
     * asks who is signed in, and re-delivers unfulfilled receipts — **had no callers at all**.
     * Wiring it into an init site would have fixed that one path; making every entry point
     * ensure it fixes the CLASS, which is what standing rule 1 asks for. `AmazonIapStartupTest`
     * fails if a future entry point forgets.
     *
     * Returns false when it genuinely cannot start (no Context yet). Callers must then refuse
     * LOUDLY — never call the SDK anyway, and never fail silently (standing rule 2).
     */
    private fun ensureStarted(context: Context?): Boolean {
        if (started) return true
        val ctx = context?.applicationContext ?: appContext
        if (ctx == null) {
            Log.e(TAG, "DROP: SDK entry point reached with no Context — refusing to call the " +
                "Appstore SDK before registerListener (this is the 2026-09-04 crash)")
            return false
        }
        // The JWT is read LIVE at call time, never captured: it rotates, and a stale one
        // would make verify fail with "unauthorized" long after sign-in looked fine.
        return startInternal(ctx) { ConnectionPreferences(ctx).supabaseJwt }
    }

    /**
     * Register the Appstore listener. **Call this from `MainActivity.onCreate` and nowhere else.**
     *
     * ## 🔴 WHEN this runs IS the purchase-hang fix (2026-09-09)
     *
     * `PurchasingService.purchase()` does **not** start Amazon's `PurchaseActivity` inline. It
     * resolves the intent, logs `found intent`, and then **enqueues** the start on the SDK's
     * FOREGROUND task pipeline, which drains only while the SDK believes an Activity is resumed.
     * The SDK learns that from an `ActivityLifecycleCallbacks` it installs **inside
     * `registerListener()`**.
     *
     * Until 2026-09-09 this object registered **lazily**, on the first SDK call — i.e. at press
     * time, from a `MainActivity` that was **already resumed**. No `onActivityResumed` ever
     * followed registration, the SDK's `currentActivity` stayed null, and the start was parked:
     * ```
     * ForegroundTaskPipeline: … No UI visible to execute task: …a.h.a$1@…,
     *     placing into pending queue until task is visible
     * ```
     * Measured on the Live-App-Testing capture — the REAL Appstore, vc216 `1.1.1f`, dex
     * `da299e902` — one millisecond after `found intent`. Not a sandbox, not DevTest.
     *
     * 🎯 **It is also the only account that ever explained the SUCCESSES**, which is why it is the
     * answer and the three that preceded it were not (our dialog covering Amazon's window; an
     * SDK 3.0.9 defect; a DevTest artifact — all explained every failure and no success). John,
     * 2026-09-09: *"as soon as i hit the back button after selecting monthly the purchase screen
     * shows. then it shows even without that the next time."* Back **resumes** MainActivity → the
     * queue drains → Amazon's screen appears; and the next press works because `currentActivity`
     * is finally set. That sentence sat unexplained for four hours.
     *
     * ## The three traps, all of which look like improvements
     *
     * 1. ⚠️ **`onResume` is wrong.** `Activity.onResume()` itself dispatches the resume, so
     *    registering after `super.onResume()` misses the very resume that matters and works only
     *    from the SECOND one — which looks fixed to anyone who backgrounds the app once.
     * 2. ⚠️ **Never register per-resume.** The `d.i().a(ctx, listener)` half throws *"Resource
     *    already registered"*. Not needed anyway: `AppstoreSDK.a(Context)` is
     *    double-checked-locked, so `registerActivityLifecycleCallbacks` runs once per process —
     *    a single call here is sufficient and repeat calls are harmless.
     * 3. ⚠️ **Never pair this with [stop].** `stop()` clears the callbacks but never clears
     *    `started`, and nothing can un-install the lifecycle callbacks — the pairing leaves a
     *    seam that believes it is started and is not.
     *
     * ## Device oracle — three conditions, never the bare absence
     *
     * A naive "`No UI visible` is gone" grep is satisfiable four ways (the pipeline was never
     * reached; registration happened somewhere with no Activity; an incidental
     * background→foreground drained the queue; or the grep shape missed). A pass needs **all
     * three in one press window**: `found intent` PRESENT · `No UI visible to execute task`
     * ABSENT · `ContextManagerImplV3` visibility marker PRESENT **before** the press (it is
     * currently 0 hits, which makes it the strongest before/after). And **no Back press, no app
     * switch, no screen-off** between the press and the purchase screen — any of them drains the
     * queue and fakes a pass.
     *
     * 📌 Bonus, from the same bytecode read: `ModifySubscriptionCommandBase` has the
     * byte-identical shape. We do not call `modifySubscription` today; if we ever do, it is fixed
     * by this change and broken without it.
     *
     * 📌 This function existed and had **zero production call sites** for eight days — written for
     * exactly this and never wired. Third instance in a week of "correct code that nothing calls"
     * (cf. `planDisplay()`, s13 cont.7). Root cause found by thread NN from 3.0.9's bytecode;
     * confirmed by N against the LAT capture and against this file.
     */
    fun start(activity: Activity, jwtProvider: () -> String) =
        startInternal(activity.applicationContext, jwtProvider)

    /**
     * Register with the Appstore SDK. Returns false — never throws — when the SDK refuses.
     *
     * ## The second Fire TV crash, 2026-09-04 22:23:52 (U7a re-walk, vc201)
     *
     * The first fix worked and moved the failure one layer deeper. vc199 died at
     * `getProductData` ("must register a PurchasingListener first"); vc201 reached
     * `registerListener` — and the SDK threw from inside itself:
     *
     *     java.lang.NullPointerException: throw with null exception
     *         at com.amazon.android.framework.h.h.e        ← THROW SITE, Amazon's framework
     *         at ...PurchasingService.registerListener
     *         at ...SubscribeUi.showPurchaseSubscriptionFlow(SourceFile:57)   ← our caller
     *
     * 🔴 The stack was misread once: `showPurchaseSubscriptionFlow` is the CALLER (R8 inlined
     * `ensureStarted` into it), not the throw site, and `"throw with null exception"` is ART's
     * wording for `throw null` — an obfuscated SDK assertion. **No nullable of ours is on that
     * path**, so auditing our own nullables would have produced a green test proving nothing.
     *
     * Why the SDK refused: `.41` is a SIDELOADED build with no App Tester
     * (`com.amazon.venezia` present; `com.amazon.sdktestclient` and
     * `/sdcard/amazon.sdktester.json` both absent) — nothing for it to bind to.
     *
     * ⚠️ **That environment is not ours to control, and neither is Amazon's reviewer's.** So
     * this must degrade, not die: a loud `DROP:` (standing rule 2) and `false`, which every
     * caller already turns into an `AmazonIapResult.Retryable` message.
     *
     * 🔴 And `started` is now set ONLY after the SDK accepts. It used to be set BEFORE the
     * call, so a throw left it `true` — the next press skipped registration entirely and went
     * straight to `getProductData`, landing back on vc199's crash. **The retry failed
     * DIFFERENTLY from the first press**, which is exactly how this stayed confusing.
     */
    private fun startInternal(appCtx: Context, jwtProvider: () -> String): Boolean {
        this.appContext = appCtx
        this.jwtProvider = jwtProvider
        try {
            PurchasingService.registerListener(appCtx, listener)
            // Only now is the seam genuinely usable.
            this.started = true
        } catch (t: Throwable) {
            // Throwable, not Exception, and deliberately: the SDK throws a NULL Throwable
            // here, and an obfuscated assertion can surface as an Error just as easily.
            this.started = false
            Log.e(TAG, "DROP: the Amazon Appstore SDK refused registerListener — no purchase " +
                "path on this device. Usually a sideloaded build with no App Tester, or an " +
                "Appstore in a bad state. Refusing loudly instead of calling the SDK anyway.", t)
            return false
        }
        // Best-effort follow-ups. Registration SUCCEEDED, so a failure here must not undo
        // `started` — it would force a pointless re-registration on the next press.
        try {
            // Ask who is signed in to the Appstore. The userId is half of the RVS lookup key,
            // so nothing can be verified until this returns.
            PurchasingService.getUserData()
            // Re-deliver anything bought but never fulfilled — the healing path the note above
            // depends on (a purchase that failed verification last time comes back here).
            PurchasingService.getPurchaseUpdates(false)
        } catch (t: Throwable) {
            Log.w(TAG, "DROP: registered, but getUserData/getPurchaseUpdates threw — the " +
                "purchase dialog still opens; verification and receipt-healing may lag.", t)
        }
        Log.i(TAG, "Amazon IAP listener registered")
        return true
    }

    /** ⚠️ Has no callers today — the same shape as `start()` before the 2026-09-04 crash.
     *  Kept correct rather than deleted, and the restore run is torn down through the normal
     *  finish path so its callback still fires exactly once. */
    fun stop() {
        productCallbacks.clear()
        purchaseCallbacks.clear()
        pendingPurchaseCallback = null
        synchronized(this) { restore?.ledger?.abandon() }
    }

    /** One round trip for every SKU the surface offers — the SDK takes a set, and asking
     *  twice would race two callbacks into the same dialog. */
    fun loadProducts(skus: Set<String>, onResult: (Map<String, AmazonIapProduct>) -> Unit) {
        if (!ensureStarted(null)) { onResult(emptyMap()); return }
        val req = PurchasingService.getProductData(skus)
        productCallbacks[req.toString()] = onResult
    }

    /**
     * "RESTORE MY PURCHASE" — the customer-facing recovery path.
     *
     * ## ROW 211 (2026-09-07, found by John on the tablet): this used to be unable to
     * ## restore a completed purchase, and it hung forever afterwards.
     *
     * It called `getPurchaseUpdates(false)` and took no callback. Both halves were wrong,
     * independently:
     *
     * **① `reset=false` asks the wrong question.** MEASURED in the linked SDK (3.0.9,
     * `PurchasingService.SDK_VERSION` 2.10.9.0), on BOTH request paths, from the bytecode:
     * `PurchaseUpdatesCommandBase.h()` (production) and `SandboxRequestHandler` (App Tester)
     * each send `cursor = null` when reset is TRUE and `cursor = <the stored per-user
     * cursor>` when it is FALSE. So `false` returns only what arrived after the cursor, and a
     * receipt already delivered — the ONLY state a customer presses Restore in — sits behind
     * it forever. The device log said so in Amazon's own words:
     * `reset flag:false, local cursor:1788729555359` → `Offset for
     * PurchaseUpdatesResponse:1788729555359`, and nothing came back.
     *
     * **② There was no result path at all.** No callback, so a SUCCESSFUL restore looked
     * exactly like a hang. This is not a missing timeout; it was a missing answer.
     *
     * @param onResult always invoked exactly once — on a grant, on an empty history, on an
     *   SDK failure, and on the watchdog. A restore that says nothing is the defect.
     */
    fun restorePurchases(onResult: (AmazonIapResult) -> Unit) {
        if (!ensureStarted(null)) {
            // Used to be a bare `return`: the SDK-unavailable case was itself a silent dead
            // end on the recovery path (standing rule 2).
            onResult(AmazonIapResult.Retryable("The Amazon Appstore is not ready yet. Please try again in a moment."))
            return
        }
        if (joinActiveRestore(onResult)) {
            Log.i(TAG, "restore already in flight — joining it rather than asking Amazon twice")
            return
        }
        // 🔴 TRUE, and it is the fix. See ① above; `false` here is the row-211 defect.
        val req = PurchasingService.getPurchaseUpdates(true)
        beginRestore(req.toString(), onResult)
        Log.i(TAG, "restore requested (full purchase history, reset=true) req=$req")
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // ROW 211 — one restore in flight, and the bookkeeping that lets it ANSWER.
    //
    // ⚠️ The board's number for this defect is 211. My s10 status and the first commit call
    // it "207"; 207 is the theme-picker row (O, 09-07 10:35). Carry 211.
    //
    // The SEQUENCING lives in AmazonIapRestore.Ledger, not here, and deliberately: receipts
    // verify over the network in parallel on OkHttp threads while pages arrive on the main
    // thread, so "the run is over" is a race rather than a line of code — and a race is
    // exactly the thing a source-scanning test cannot see. Extracted, it is drivable from a
    // JVM test; what is left here is "hand the ledger what the SDK just said".
    // ─────────────────────────────────────────────────────────────────────────────

    private class RestoreRun(first: (AmazonIapResult) -> Unit) {
        val callbacks = mutableListOf(first)
        val requestIds = mutableSetOf<String>()
        /** Kept VERBATIM rather than re-built: it carries row 196's entitlement payload. */
        var grantedResult: AmazonIapResult.Granted? = null
        /** Kept verbatim too — its message is the server's own text, naming the support path. */
        var refusedResult: AmazonIapResult.Refused? = null
        lateinit var ledger: AmazonIapRestore.Ledger
    }

    private var restore: RestoreRun? = null
    private val restoreHandler = Handler(Looper.getMainLooper())
    private val restoreWatchdog = Runnable { synchronized(this) { restore?.ledger?.timedOut() } }

    @Synchronized
    private fun joinActiveRestore(onResult: (AmazonIapResult) -> Unit): Boolean {
        val run = restore ?: return false
        if (run.ledger.isFinished) return false
        run.callbacks += onResult
        return true
    }

    @Synchronized
    private fun beginRestore(requestId: String, onResult: (AmazonIapResult) -> Unit) {
        val run = RestoreRun(onResult)
        run.requestIds += requestId
        run.ledger = AmazonIapRestore.Ledger { decision -> deliverRestore(run, decision) }
        restore = run
        restoreHandler.removeCallbacks(restoreWatchdog)
        restoreHandler.postDelayed(restoreWatchdog, AmazonIapRestore.TIMEOUT_MS)
    }

    @Synchronized
    private fun isRestoreRequest(requestId: String?): Boolean {
        val run = restore ?: return false
        return !run.ledger.isFinished && requestId != null && requestId in run.requestIds
    }

    /** Every receipt Amazon returned, canceled ones included — a canceled subscription is a
     *  refusal to report, not an absence. */
    @Synchronized
    private fun noteRestorePage(count: Int) { restore?.ledger?.page(count) }

    @Synchronized
    private fun noteRestoreFailed() { restore?.ledger?.failed() }

    /** A `hasMore` continuation is in flight; the run stays open across it. */
    @Synchronized
    private fun noteRestorePaging(requestId: String) {
        restore?.let { it.requestIds += requestId; it.ledger.paging() }
    }

    @Synchronized
    private fun sealRestorePage() { restore?.ledger?.sealPage() }

    @Synchronized
    private fun noteRestoreResult(result: AmazonIapResult) {
        val run = restore ?: return
        val kind = when (result) {
            is AmazonIapResult.Granted -> {
                if (run.grantedResult == null) run.grantedResult = result
                AmazonIapRestore.ResultKind.GRANT
            }
            is AmazonIapResult.Refused -> {
                if (run.refusedResult == null) run.refusedResult = result
                AmazonIapRestore.ResultKind.REFUSAL
            }
            // Neither Canceled nor Unsupported can arrive from verifyReceipt; counted as
            // "we do not know" rather than dropped, because a silent miscount would decide
            // the customer's answer.
            else -> AmazonIapRestore.ResultKind.RETRYABLE
        }
        run.ledger.result(kind)
    }

    /** The ledger has decided. Turn that into the thing the customer sees. */
    private fun deliverRestore(run: RestoreRun, decision: AmazonIapRestore.Decision) {
        if (restore === run) restore = null
        restoreHandler.removeCallbacks(restoreWatchdog)

        val result: AmazonIapResult = when (decision) {
            // Verbatim, so row 196's entitlement payload survives the restore path too.
            AmazonIapRestore.Decision.GRANTED ->
                run.grantedResult ?: AmazonIapResult.Granted(null, null)
            AmazonIapRestore.Decision.REFUSED ->
                run.refusedResult ?: AmazonIapResult.Refused(AmazonIapRestore.message(decision))
            // ⚠️ Retryable, not Refused, and DELIBERATELY: the dialog's Refused branch disables
            // both term buttons. Telling someone "you own nothing here" and then taking away
            // their ability to buy would be a second dead end on the same screen. Retryable is
            // the transport for "show this and leave the purchase alive"; if the dialog ever
            // grows a neutral info state, this is the line that should move to it.
            AmazonIapRestore.Decision.NOTHING_FOUND,
            AmazonIapRestore.Decision.RETRY,
            AmazonIapRestore.Decision.TIMED_OUT ->
                AmazonIapResult.Retryable(AmazonIapRestore.message(decision))
        }
        Log.i(TAG, "restore finished: $decision")
        run.callbacks.forEach { it(result) }
    }

    /** The only entry point shared code uses: src/dashie callers must not know the dialog
     *  class exists, because it is compiled into the amazon flavor alone. */
    fun showPurchaseDialog(activity: Activity, onFinished: (AmazonIapResult) -> Unit) {
        // The FIRST thing, before the dialog exists: the dialog calls loadProducts the
        // instant it opens, and that is the call that threw.
        if (!ensureStarted(activity)) {
            onFinished(AmazonIapResult.Retryable("The Amazon Appstore is not ready yet. Please try again in a moment."))
            return
        }
        if (!signedIn()) {
            // 🔴 Do not OFFER a sale we cannot deliver. See [requireSignedIn].
            Log.w(TAG, "DROP: purchase dialog requested with no Dashie sign-in — refusing to " +
                "show a Subscribe surface whose purchase could not be attached to an account")
            onFinished(AmazonIapResult.Refused(NOT_SIGNED_IN_MESSAGE))
            return
        }
        AmazonIapPurchaseDialog(activity).show(onFinished)
    }

    /**
     * 🔴 CHARGE-WITHOUT-ENTITLEMENT GUARD (2026-09-09).
     *
     * Found by John's question rather than by a crash: *"how would it even know which account
     * to purchase a license for in this state?"* It would not. `MainBroadcastManager` routes
     * `ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE` straight into the purchase flow with **no auth
     * guard at all**, and `AmazonIapVerifier` proves the consequence at its own entry:
     * `if (jwt.isEmpty())` → *"DROP: verify called with no JWT — the purchase cannot be
     * attached to an account"*.
     *
     * So without this, the reachable sequence is: **Amazon charges → verification drops → no
     * entitlement lands anywhere.** It drops loudly, which is right, but the customer has
     * already paid. Re-delivery can heal it later (`8a7fe628`) and only if the same person
     * signs in on the same device with the same Amazon account — not a guarantee, and never
     * explained to them at the moment they were charged.
     *
     * The verifier already refuses this state; the SURFACE must not offer the sale. Guarded at
     * BOTH entry points on purpose: [showPurchaseDialog] is the UX half (never show a button
     * that cannot work) and [launchPurchase] is the money half (a future caller reaching the
     * SDK directly still cannot spend the customer's money).
     */
    private fun signedIn(): Boolean = jwtProvider?.invoke()?.isNotEmpty() == true

    private val NOT_SIGNED_IN_MESSAGE =
        "Sign in to Dashie first — a subscription has to be attached to your Dashie account, " +
            "and we can't do that until you're signed in. You have not been charged."

    fun launchPurchase(activity: Activity, sku: String, onResult: (AmazonIapResult) -> Unit) {
        if (!ensureStarted(activity)) {
            onResult(AmazonIapResult.Retryable("The Amazon Appstore is not ready yet. Please try again in a moment."))
            return
        }
        val userId = currentUserId
        if (userId == null) {
            // Not a refusal of the purchase — we simply do not know the Appstore user yet.
            Log.w(TAG, "DROP: launchPurchase before getUserData returned — asking again")
            PurchasingService.getUserData()
            onResult(AmazonIapResult.Retryable("Still connecting to the Amazon Appstore. Please try again in a moment."))
            return
        }
        if (!signedIn()) {
            // The money half of the guard — see [signedIn].
            Log.w(TAG, "DROP: launchPurchase with no Dashie sign-in — refusing to spend the " +
                "customer's money on an entitlement that would have nowhere to land")
            onResult(AmazonIapResult.Refused(NOT_SIGNED_IN_MESSAGE))
            return
        }
        // 🔴 ARM THE WATCHDOG BEFORE THE SDK CALL, not after: `purchase()` is what can fail to
        // come back, so a watch armed afterwards would miss the window it exists to guard.
        val watch = AmazonIapPurchaseWatch.Watch { decision ->
            when (decision) {
                AmazonIapPurchaseWatch.Decision.TIMED_OUT -> {
                    // ✏️ This said "Amazon took the foreground and then never answered". MEASURED
                    // FALSE on vc215, 2026-09-09: at the 8 s probe of the very press that produced
                    // this DROP, `activityHasWindowFocus=false` while our dialog was HIDDEN and
                    // `dumpsys activity` showed NO Amazon PurchaseActivity in the stack at all.
                    // Amazon had not taken the foreground; it had not started an activity. The
                    // line asserted the one thing the instrument was least able to see.
                    Log.w(TAG, "DROP: no PurchaseResponse within ${AmazonIapPurchaseWatch.TIMEOUT_MS}ms " +
                        "— Amazon never answered, and was never observed taking the foreground " +
                        "(a customer is waiting on this)")
                    onResult(AmazonIapResult.Retryable(AmazonIapPurchaseWatch.TIMEOUT_MESSAGE))
                }
                AmazonIapPurchaseWatch.Decision.NEVER_HANDED_OFF -> {
                    // ⚠️ CURRENTLY UNREACHABLE BY CONSTRUCTION — the deadline below no longer
                    // routes here (John's call, 2026-09-09). Kept wired so re-arming is one
                    // line once an observable exists that can actually tell "Amazon never
                    // started" from "Amazon started behind our window".
                    //
                    // ✏️ The old text ended "…so nothing was charged. This is the 1.1.1d hang
                    // John hit." Both halves are now false: the hang is Amazon's screen sitting
                    // BEHIND our dialog, which is a state in which a charge is perfectly
                    // possible. A log line that asserts a billing outcome is how the next
                    // debugger inherits this session's wrong answer.
                    Log.w(TAG, "DROP: Amazon not observed taking the foreground within " +
                        "${AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS}ms — claiming nothing about " +
                        "whether a charge occurred")
                    onResult(AmazonIapResult.Retryable(AmazonIapPurchaseWatch.NEVER_HANDED_OFF_MESSAGE))
                }
                AmazonIapPurchaseWatch.Decision.ANSWERED -> Unit
            }
        }
        // 🔴 CANCEL THE PREVIOUS ATTEMPT'S WATCHDOG BEFORE ARMING THIS ONE — measured on a real
        // device twice, 2026-09-09, on BOTH builds:
        //     vc214  13:41:59.842 requested → 13:44:59.841 DROP   (press 2 was live from 13:44:51)
        //     vc215  13:58:53.648 requested → 14:01:53.656 DROP   (press 2 was live from 14:00:09)
        // Each DROP is its OWN press's 180 s deadline landing +180.008 s later — i.e. an
        // abandoned attempt's watchdog firing in the middle of a LATER attempt. A retry is the
        // normal thing a customer does when nothing happens, so this is the common path, not a
        // corner.
        //
        // 🔴 IT BECAME A REAL HAZARD THE MOMENT `AmazonIapPresence` LANDED, and that is why it is
        // fixed here rather than filed. The stale watch delivers `Retryable` to the PREVIOUS
        // dialog's callback; that dialog was HIDDEN by `buy()`, not dismissed, so its `closed`
        // latch is false and `forResult(Retryable)` = VISIBLE now calls `show()` on it —
        // resurrecting a purchase dialog the customer has already walked away from, on top of
        // whatever they are doing. Before the presence fix the same delivery was invisible
        // (the dialog was already on screen), so this fix would have introduced the symptom.
        //
        // `purchaseHandler` carries nothing but these two deadlines (its only other use is the
        // post below), so clearing it cancels exactly the stale attempt and nothing else.
        pendingPurchaseWatch?.let { prior ->
            if (!prior.isFinished) {
                Log.w(TAG, "DROP: superseding a purchase attempt Amazon never answered — " +
                    "cancelling its watchdog so it cannot decide this one")
            }
        }
        purchaseHandler.removeCallbacksAndMessages(null)
        pendingPurchaseWatch = watch
        // 🔴 THE 8 s DEADLINE IS DISARMED AS A DECIDER — John's call, 2026-09-09. It now only
        // MEASURES, and it is deliberately an instrument rather than a fix.
        //
        // Its premise was: "our activity still has window focus at the deadline ⇒ Amazon never
        // fronted ⇒ NEVER_HANDED_OFF". The 09-09 finding falsifies exactly that inference —
        // Amazon's PurchaseActivity IS started and sits behind our own dialog window, which is
        // *precisely* a state in which our activity still has focus. On the real failure path
        // this branch would have fired a false failure while Amazon's purchase screen was live
        // one Back-press away. `handedOff` was NAMED for "Amazon fronted its dialog" and
        // MEASURES "we stopped holding the window"; those coincide only when our own window is
        // not the problem — i.e. never, on this path.
        //
        // ⚠️ AND THE READING IS SUSPECT IN THE OTHER DIRECTION TOO, which is why this logs the
        // raw value instead of branching on it: showing a Dialog takes window focus AWAY from
        // the Activity, so `activity.hasWindowFocus()` may have been false on every press for a
        // reason that has nothing to do with Amazon — in which case the deadline was silently
        // reporting "Amazon took the foreground" every single time and NEVER_HANDED_OFF was
        // unreachable. That is a one-press device question and it has NOT been answered. Do not
        // re-arm this leg on either reading until it has been.
        //
        // What survives, unchanged: the 180 s backstop below, John's NEVER_HANDED_OFF wording,
        // and the whole of AmazonIapPurchaseWatch. Nothing is deleted — re-arming is one line.
        purchaseHandler.postDelayed({
            // ⚠️ ONE read, used twice — two calls can disagree, and a probe whose log line and
            // whose branch saw different values is worse than no probe.
            val focused = activity.hasWindowFocus()
            Log.i(TAG, "PURCHASE_HANDOFF_PROBE at ${AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS}ms: " +
                "activityHasWindowFocus=$focused " +
                "(measuring only — this deadline no longer decides the attempt)")
            if (!focused) watch.handedOff()
        }, AmazonIapPurchaseWatch.HANDOFF_TIMEOUT_MS)
        purchaseHandler.postDelayed({ watch.timedOut() }, AmazonIapPurchaseWatch.TIMEOUT_MS)

        pendingPurchaseCallback = onResult
        val req = PurchasingService.purchase(sku)
        purchaseCallbacks[req.toString()] = onResult
        Log.i(TAG, "purchase requested sku=$sku req=$req")
    }

    private val listener = object : PurchasingListener {
        override fun onUserDataResponse(response: UserDataResponse) {
            currentUserId = when (response.requestStatus) {
                UserDataResponse.RequestStatus.SUCCESSFUL -> response.userData?.userId
                else -> {
                    Log.w(TAG, "DROP: getUserData ${response.requestStatus} — purchases cannot be verified without a userId")
                    null
                }
            }
        }

        override fun onProductDataResponse(response: ProductDataResponse) {
            val cb = productCallbacks.remove(response.requestId.toString())
            if (cb == null) {
                Log.w(TAG, "DROP: product data for an unknown request ${response.requestId}")
                return
            }
            if (response.requestStatus != ProductDataResponse.RequestStatus.SUCCESSFUL) {
                Log.w(TAG, "DROP: product data ${response.requestStatus} — the purchase surface has no price to show")
                cb(emptyMap())
                return
            }
            // ⚠️ `unavailableSkus` is a SUCCESSFUL response's way of saying "that one does not
            // exist here" — a SKU typo or a term not published in this marketplace lands here,
            // not in an error branch. Logged loudly because the visible symptom would otherwise
            // be one silently missing button.
            response.unavailableSkus?.forEach { Log.w(TAG, "DROP: SKU unavailable in this marketplace: $it") }
            // Amendment ③: the price is whatever the SDK says, formatted for the customer's
            // marketplace. We never format or store one ourselves.
            val products = response.productData.orEmpty().mapValues { (_, p: Product) ->
                AmazonIapProduct(p.sku, p.title ?: "Dashie", p.price ?: "", p.description)
            }
            cb(products)
        }

        override fun onPurchaseResponse(response: PurchaseResponse) {
            val cb = purchaseCallbacks.remove(response.requestId.toString()) ?: pendingPurchaseCallback
            pendingPurchaseCallback = null
            // 🔴 The watchdog may already have answered this customer (Amazon can come back
            // after minutes of silence — that is the very case the watch exists for). If it
            // won, this response must change NOTHING the customer sees, or we would overwrite
            // a shown outcome with a stale one. Row 196's re-delivery path picks up a genuine
            // grant on the next launch, so nothing is lost by staying quiet here.
            val watch = pendingPurchaseWatch
            pendingPurchaseWatch = null
            if (watch != null && !watch.answered()) {
                Log.w(TAG, "DROP: PurchaseResponse ${response.requestStatus} arrived AFTER the " +
                    "watchdog already answered — not re-delivering (re-delivery will heal a grant)")
                return
            }
            when (response.requestStatus) {
                PurchaseResponse.RequestStatus.SUCCESSFUL -> verifyThenFulfil(response, cb)
                PurchaseResponse.RequestStatus.ALREADY_PURCHASED -> {
                    // 🔴 ROW 211, THE OTHER HALF. This is the state John's tablet was in on
                    // 2026-09-07: Amazon said "You are already subscribed to this item", we
                    // answered "restoring it now" — and then re-asked with the INCREMENTAL
                    // cursor, which by definition cannot return a receipt Amazon has already
                    // delivered. The customer was told a restore was happening and nothing
                    // ever was. Same defect as the Restore button, reached without pressing it.
                    //
                    // It now goes through the SAME full-history path, and the customer's
                    // callback rides it, so they get a real answer instead of a promise.
                    Log.i(TAG, "ALREADY_PURCHASED — restoring from the full purchase history")
                    if (cb != null) restorePurchases(cb) else restorePurchases { }
                }
                PurchaseResponse.RequestStatus.INVALID_SKU -> {
                    Log.e(TAG, "DROP: INVALID_SKU — the SKU is not published for this marketplace")
                    cb?.invoke(AmazonIapResult.Refused("This subscription is not available in your Amazon marketplace."))
                }
                else -> {
                    Log.w(TAG, "purchase ${response.requestStatus}")
                    cb?.invoke(AmazonIapResult.Canceled)
                }
            }
        }

        override fun onPurchaseUpdatesResponse(response: PurchaseUpdatesResponse) {
            // Is a customer watching a "Checking your Amazon purchases…" spinner on this one?
            // Every branch below has to answer them; the startup heal path (row 211 ①'s other
            // caller) legitimately has nobody waiting and answers nobody.
            val mine = isRestoreRequest(response.requestId?.toString())

            if (response.requestStatus != PurchaseUpdatesResponse.RequestStatus.SUCCESSFUL) {
                // Was a bare `return` — the single most consequential silent drop in this file
                // (standing rule 2): the restore hang produced no line of OURS at all, so the
                // whole diagnosis had to be read out of Amazon's log.
                Log.w(TAG, "DROP: purchase updates ${response.requestStatus} — no receipts to " +
                    "re-verify" + if (mine) " (a customer is waiting on this restore)" else "")
                if (mine) noteRestoreFailed()
                return
            }

            // Anything Amazon considers ours comes back here — everything since the cursor on
            // the incremental calls, the FULL history on a restore (reset=true). Re-verify each.
            val receipts = response.receipts.orEmpty()
            if (mine) noteRestorePage(receipts.size)
            for (receipt in receipts) {
                if (receipt.isCanceled) {
                    Log.i(TAG, "DROP: receipt ${receipt.receiptId} is canceled — not restoring it")
                    if (mine) noteRestoreResult(AmazonIapResult.Refused(
                        "That Amazon subscription has been cancelled."))
                    continue
                }
                val userId = response.userData?.userId ?: currentUserId
                if (userId == null) {
                    Log.w(TAG, "DROP: purchase update with no Amazon userId — receipt " +
                        "${receipt.receiptId} cannot be verified")
                    if (mine) noteRestoreResult(AmazonIapResult.Retryable(
                        "Still connecting to the Amazon Appstore. Please try again in a moment."))
                    continue
                }
                verifyReceipt(receipt.receiptId, userId) { result ->
                    if (result is AmazonIapResult.Granted) {
                        PurchasingService.notifyFulfillment(receipt.receiptId, FulfillmentResult.FULFILLED)
                    }
                    if (mine) noteRestoreResult(result)
                }
            }

            if (response.hasMore()) {
                // 🔴 FALSE HERE, AND IT MUST STAY FALSE, including inside a reset=true restore.
                // This is the CONTINUATION of a paged reply: the previous page moved the cursor,
                // so `false` fetches the next page. `true` would restart from the beginning and
                // page forever. The two calls look identical and mean opposite things.
                val next = PurchasingService.getPurchaseUpdates(false)
                if (mine) noteRestorePaging(next.toString())
            } else if (mine) {
                sealRestorePage()
            }
        }
    }

    // Guarded like the rest, though in practice a PurchaseResponse can only arrive after
    // registration: the test asserts the CLASS, and an exemption here would be a hole
    // maintained by an argument rather than by the code.
    private fun verifyThenFulfil(response: PurchaseResponse, cb: ((AmazonIapResult) -> Unit)?) {
        if (!ensureStarted(null)) return
        val receiptId = response.receipt?.receiptId
        val userId = response.userData?.userId ?: currentUserId
        if (receiptId == null || userId == null) {
            Log.e(TAG, "DROP: SUCCESSFUL purchase with no receiptId/userId — cannot verify")
            cb?.invoke(AmazonIapResult.Retryable("We could not confirm that purchase yet. It will be restored automatically."))
            return
        }
        verifyReceipt(receiptId, userId) { result ->
            if (result is AmazonIapResult.Granted) {
                // Only now. See the class note on why this is not done above.
                PurchasingService.notifyFulfillment(receiptId, FulfillmentResult.FULFILLED)
            }
            cb?.invoke(result)
        }
    }

    /**
     * 🔴 ROW 196 — every path that can produce a `Granted` goes through here, and that is why the
     * entitlement write is attached at this point rather than at either caller.
     *
     * The two callers are [verifyThenFulfil] (the purchase DIALOG) and [onPurchaseUpdatesResponse]
     * (RE-DELIVERY and RESTORE). Until 2026-09-08 only the first ever reached a prefs write, via
     * `SubscribeUi.applyEntitlement` — so a customer who pressed Restore, or whose purchase was
     * re-delivered on app start, was billed and marked FULFILLED with Amazon while the device stayed
     * on `ha_only`. Attaching the write to the choke point makes that class of miss impossible: a
     * future third caller of `verifyReceipt` inherits it without knowing it exists.
     *
     * The decision itself lives in [EntitlementApplier] in `main`, NOT here, because this source set
     * needs the Amazon SDK on the test classpath and nothing in it can be unit-tested. This file
     * contributes the call; the rule-9 legs drive the applier.
     */
    private fun verifyReceipt(receiptId: String, userId: String, onResult: (AmazonIapResult) -> Unit) {
        val provider = jwtProvider
        if (provider == null) {
            // start() was never called. Refusing beats fulfilling: an unverified purchase
            // that we mark FULFILLED stops being re-delivered, and the customer has paid.
            Log.e(TAG, "DROP: no JWT provider wired — refusing to fulfil an unverified purchase")
            onResult(AmazonIapResult.Retryable("We could not confirm that purchase yet."))
            return
        }
        val ctx = appContext
        if (ctx == null) {
            // Cannot happen after a successful start() (startInternal assigns appContext before
            // registering), but a silent skip here would resurrect row 196 exactly — the purchase
            // would verify, fulfil, and never reach the prefs. Standing rule 2.
            Log.w(TAG, "DROP: no appContext — a granted purchase will NOT reach the subscription " +
                "prefs (row 196). Verification continues so the customer is not blocked.")
            AmazonIapVerifier.verify(provider, receiptId, userId, onResult)
            return
        }
        AmazonIapVerifier.verify(
            provider,
            receiptId,
            userId,
            EntitlementApplier.writingEntitlement(ctx, onResult),
        )
    }
}
