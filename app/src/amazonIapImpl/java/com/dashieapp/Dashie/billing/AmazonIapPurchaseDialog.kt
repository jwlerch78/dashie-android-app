package com.dashieapp.Dashie.billing

import android.app.Activity
// 🔴 androidx, NOT android.app. `android.app.AlertDialog.Builder(activity)` inherits the
// ACTIVITY's theme, which is how this dialog came to wear the dashboard's window styling.
// `Theme_Dashie_Dialog` is what MusicPlayerCard and MusicSettings already use — this dialog
// was the odd one out, so it JOINS them rather than being hand-tuned (standing rule 1).
//
// ⚠️ 8be5a646 WAS A PARTIAL FIX, AND THE SPLIT IS THE WHOLE DIAGNOSIS. John looked at it on
// `1.1.1b` (vc212, amazon flavor, sole Dashie process, `8be5a646` proved an ancestor of the
// build's `3b16ce0f`) and reported, per symptom:
//     transparency — calendar reading through the body ..... ✅ FIXED
//     no elevation / no shadow ............................. ✅ FIXED
//     buttons the wrong colour ............................. 🔴 NOT FIXED
// ⇒ the WINDOW half of that diagnosis was right and the builder theme delivered it: the
//   dialog now gets its own Material window, which is what killed the see-through body and
//   restored the drop shadow. `setBackgroundDrawableResource(android.R.color.transparent)`
//   below is therefore NOT the culprit and is deliberately LEFT ALONE — the layout root is
//   opaque (`@color/settings_container_bg`), so it fills the body regardless, and the
//   measured outcome says this line is harmless. (An earlier reading of mine blamed it. The
//   device refuted that before it was committed.)
// ⇒ the COLOUR half never reached the buttons, and THAT is what this change fixes.
//
// 🔴 THE COLOUR HALF IS NOT A THEME PROBLEM, AND TWO BUILDS WERE SPENT PROVING THAT.
// `54924698` (mine) inflated from `dialog.layoutInflater` on the theory that it carries the
// AppCompat/Material view factory. **Falsified on `1.1.1c`, by the marker that change added:**
//     AmazonIapDialog: dialog inflated by Button factory
// Not `MaterialButton`, not even `AppCompatButton` — a RAW `android.widget.Button`. An
// AppCompatDialog installs its view factory when its CONTENT is created, which has not
// happened at the moment `dialog.layoutInflater` is read. The comment I wrote asserting the
// opposite was confident and wrong; the log line settled it in twelve seconds.
//
// ⇒ THE FIX LIVES IN THE LAYOUT, and it is the share we should have made first. Every other
// Dashie modal paints its own buttons with `@drawable/button_primary` / `@drawable/button_border`
// — including `view_trial_expired.xml`, the exact surface John pointed at when he said "we
// have a lot of other similar modals, we need to use the same UI for these". This dialog was
// the only one trying to get its colours from a theme. See that layout's comment block.
//
// 📌 THE LESSON, now with three data points and it is not about themes:
//     8be5a646 — argued from the theme definition ......... window fixed, colours not
//     54924698 — argued from the inflater's contract ...... nothing fixed
//     this one — read what the neighbouring modal ACTUALLY DOES
// Twice in a row the reasoning was about how Android is *supposed* to resolve a colour, and
// twice the answer was in a sibling file doing the job plainly. When a codebase already solves
// something four times over, the convention is the evidence — go and read it before theorising.
import androidx.appcompat.app.AlertDialog
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R

/**
 * The in-app purchase surface for the Amazon build — the thing whose ABSENCE was the
 * 08-31 rejection. Amazon's policy allows charging for in-app content only through their
 * IAP, so this dialog (not a web page, not a QR code) is the compliant path.
 *
 * 🔴 D-PAD IS AN ACCEPTANCE CONSTRAINT HERE, not a nicety. The same rejection's second
 * finding was a control a Fire TV remote could not reach, and this dialog ships to those
 * same remotes. Three real Buttons, focusable, and the primary takes focus on show — the
 * failure mode we are avoiding is a purchase screen a reviewer cannot operate, which
 * would convert a monetization rejection into a functional one.
 */
class AmazonIapPurchaseDialog(private val activity: Activity) {

    private companion object {
        const val TAG = "AmazonIapDialog"

        /**
         * ⚠️ OPERATOR PREREQUISITE — and it is the CHILD TERM SKU, not the parent.
         *
         * An Amazon subscription is a PARENT item ("Add Single IAP" → Subscription, with
         * its own SKU) plus one or more TERMS (Monthly, Annually, …), each with its own
         * **Term SKU**. Amazon's docs are explicit that the app passes the **term** SKU to
         * `purchase()`; passing the parent is a plausible-looking mistake that surfaces as
         * INVALID_SKU on a device, after a build and an upload. Verified 2026-09-01 against
         * developer.amazon.com/docs/in-app-purchasing/iap-create-and-submit-iap-items.html
         * rather than assumed, because the two SKUs sit one field apart in the same dialog.
         *
         * It is the ONE hardcoded commerce string in the flow — price, title and
         * description all come from the SDK's product data (amendment ③) — because a SKU is
         * an identifier, not a displayed value.
         *
         * Setup steps: .reference/AMAZON_IAP_SETUP.md in dashieapp_staging.
         *
         * ✅ REAL SKUs, created by John 2026-09-01. BOTH terms are offered: the annual
         * price landed, which was the only thing the picker was waiting on.
         */
        const val SKU_MONTHLY = "DashieCoreAmazonMonthly"
        const val SKU_ANNUAL = "DashieCoreAmazonAnnual"
    }

    fun show(onFinished: (AmazonIapResult) -> Unit) {
        // The builder theme stays — it is the half that WORKED (window, corners, elevation,
        // measured by John on 1.1.1b). The inflater is back to the activity's, because the
        // button colours no longer depend on it: they are painted by explicit drawables in
        // `dialog_amazon_subscribe.xml`, the same way every other Dashie modal paints its own.
        // See that layout's comment for the two device runs that ruled out the theme route.
        val view = activity.layoutInflater.inflate(R.layout.dialog_amazon_subscribe, null)
        val dialog = AlertDialog.Builder(activity, R.style.Theme_Dashie_Dialog)
            .setView(view).setCancelable(true).create()
        val body = view.findViewById<TextView>(R.id.textAmazonSubBody)
        val status = view.findViewById<TextView>(R.id.textAmazonSubStatus)
        val monthly = view.findViewById<Button>(R.id.buttonAmazonSubscribeMonthly)
        val annual = view.findViewById<Button>(R.id.buttonAmazonSubscribeAnnual)
        val restore = view.findViewById<Button>(R.id.buttonAmazonRestore)
        val cancel = view.findViewById<Button>(R.id.buttonAmazonCancel)

        body.text = "Dashie Cloud keeps your calendar, photos, tasks and family sharing in sync. " +
            "Billing is handled by Amazon on your Amazon account."

        // 🔎 KEPT, AND ITS JOB HAS CHANGED — it is now a CRASH TRIPWIRE, not a colour check.
        // It earned its keep immediately: on `1.1.1c` it printed `Button`, which is how we
        // learned in twelve seconds that `54924698`'s inflater theory was wrong (a raw
        // `android.widget.Button`, so no view factory had run at all). The colours are no
        // longer its business — drawables settle those.
        // What it watches now: the layout sets `android:background`, and `MaterialButton`
        // THROWS on that attribute. `Button` is safe and is what the layout pins with a fully
        // qualified name. `MaterialButton` here would mean something re-enabled Material
        // substitution and the purchase dialog is one inflate away from crashing — which, in
        // the one flow that takes money, is worth a loud line nobody has to go looking for.
        if (monthly.javaClass.simpleName == "MaterialButton") {
            Log.w(TAG, "DROP: purchase dialog inflated MaterialButton — it throws on the " +
                "android:background this layout sets. Something re-enabled Material substitution.")
        } else {
            Log.i(TAG, "dialog inflated ${monthly.javaClass.simpleName} (safe for android:background)")
        }

        // LEFT EXACTLY AS IT WAS, on purpose. It looks like the cause of the see-through body
        // and it is not: John's `1.1.1b` look measured transparency and elevation both FIXED
        // with this line present, because the layout root is opaque and fills the window. It is
        // named here so the next reader does not "fix" a line the device has already cleared.
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        // ── FOCUS RESCUE (N s5) ────────────────────────────────────────────────────
        // Every enablement change routes through here. The reason is the refusal and the
        // purchase launch: both disable the term buttons at the exact moment one of them
        // is FOCUSED, because the customer just pressed it. Android drops focus from a
        // view that can no longer take it, and a dialog with no focused child cannot be
        // driven by a remote — the same class of defect Amazon rejected us for, arriving
        // dynamically rather than statically. The decision lives in AmazonIapFocus so it
        // is unit-testable; this is only "apply what it returned".
        fun focusedTarget(): AmazonIapFocus.Target? = when {
            monthly.hasFocus() -> AmazonIapFocus.Target.MONTHLY
            annual.hasFocus() -> AmazonIapFocus.Target.ANNUAL
            restore.hasFocus() -> AmazonIapFocus.Target.RESTORE
            cancel.hasFocus() -> AmazonIapFocus.Target.CANCEL
            else -> null
        }
        fun syncFocus() {
            val want = AmazonIapFocus.rescue(
                AmazonIapFocus.Controls(monthly.isEnabled, annual.isEnabled, restore.isEnabled, cancel.isEnabled),
                focusedTarget(),
            )
            val target = when (want) {
                AmazonIapFocus.Target.MONTHLY -> monthly
                AmazonIapFocus.Target.ANNUAL -> annual
                AmazonIapFocus.Target.RESTORE -> restore
                AmazonIapFocus.Target.CANCEL -> cancel
                AmazonIapFocus.Target.NONE -> null
            }
            if (target == null) {
                // Unreachable while Cancel is enabled (pinned by a test), so if this ever
                // fires the dialog has become unoperable by remote and we want to know.
                Log.w(TAG, "DROP: no focusable control in the purchase dialog — a remote cannot operate it")
                return
            }
            if (!target.hasFocus()) target.post { target.requestFocus() }
        }

        // Price is unknown until the SDK answers. The button stays DISABLED until then:
        // a purchase button that can be pressed before we know what it costs is exactly
        // the surface a reviewer flags, and the customer deserves the number first.
        monthly.isEnabled = false
        annual.isEnabled = false
        AmazonIapSeam.loadProducts(setOf(SKU_MONTHLY, SKU_ANNUAL)) { products ->
            activity.runOnUiThread {
                // Each term is enabled INDEPENDENTLY. If one SKU is unavailable in this
                // marketplace the other still sells — an all-or-nothing gate here would turn
                // one mis-published term into "Dashie cannot be bought at all".
                products[SKU_MONTHLY]?.let { monthly.text = "Monthly — ${it.formattedPrice}"; monthly.isEnabled = true }
                products[SKU_ANNUAL]?.let { annual.text = "Annual — ${it.formattedPrice}"; annual.isEnabled = true }
                if (products.isEmpty()) {
                    status.visibility = View.VISIBLE
                    status.text = "Pricing is unavailable right now. Please try again shortly."
                    Log.w(TAG, "DROP: no product data for either term — both buttons stay disabled")
                }
                // One focus path for every enablement change, including this one.
                syncFocus()
            }
        }

        // ── PRESENCE (N s16) ───────────────────────────────────────────────────────
        // Whether this dialog is on screen is now a DECISION, taken in AmazonIapPresence where
        // the JVM can drive it, and applied here. See that file for John's finding — Amazon's
        // purchase screen was behind this dialog the whole time — and for what the change does
        // NOT yet claim.
        //
        // 🔴 `closed` is the exactly-once latch, and it is the hazard `hide()` introduces:
        // `Dialog.show()` after a `dismiss()` will happily resurrect a dialog the customer
        // already closed, so a restore callback arriving after a Back press would put a
        // purchase screen back on top of them. Once this dialog is gone it stays gone.
        var closed = false
        fun applyPresence(presence: AmazonIapPresence.Presence) {
            if (closed) return
            when (presence) {
                AmazonIapPresence.Presence.VISIBLE -> dialog.show()
                // NOT `if (!isShowing)` — `hide()` leaves `isShowing` true (it only sets the
                // decor GONE), so a guarded show would never bring the dialog back.
                AmazonIapPresence.Presence.HIDDEN -> dialog.hide()
                AmazonIapPresence.Presence.DISMISSED -> { closed = true; dialog.dismiss() }
            }
        }

        fun finish(result: AmazonIapResult) {
            activity.runOnUiThread {
                // Back on screen BEFORE the status text is written, so the message has a window
                // to render into. Refused and Retryable are still shown IN PLACE rather than
                // replaced: the customer may have just paid, and closing the only screen that
                // explains what happened is how a recoverable state becomes a support ticket.
                applyPresence(AmazonIapPresence.forResult(result))
                when (result) {
                    is AmazonIapResult.Granted -> onFinished(result)
                    is AmazonIapResult.Refused -> {
                        status.visibility = View.VISIBLE; status.text = result.message
                        monthly.isEnabled = false; annual.isEnabled = false
                        syncFocus()
                    }
                    is AmazonIapResult.Retryable -> {
                        status.visibility = View.VISIBLE; status.text = result.message
                        monthly.isEnabled = true; annual.isEnabled = true
                        syncFocus()
                    }
                    AmazonIapResult.Canceled -> {
                        status.visibility = View.GONE
                        monthly.isEnabled = true; annual.isEnabled = true
                        syncFocus()
                    }
                    AmazonIapResult.Unsupported -> onFinished(result)
                }
            }
        }

        // Both terms go through one handler: two copies of a purchase launch is two places
        // for the disable/status/verify sequence to drift apart.
        fun buy(sku: String) {
            monthly.isEnabled = false
            annual.isEnabled = false
            status.visibility = View.VISIBLE
            status.text = "Opening Amazon…"
            syncFocus()
            // 🔴 HIDE BEFORE THE SDK CALL, NOT AFTER, and the ordering is the bug rather than a
            // preference: `launchPurchase` answers SYNCHRONOUSLY on three of its paths (store
            // not started, no Appstore userId, no Dashie sign-in). Hiding afterwards would run
            // `finish()` → show → and then hide the very refusal it had just put on screen —
            // the customer's whole answer, wiped by the line meant to get out of Amazon's way.
            applyPresence(AmazonIapPresence.whileLaunching())
            AmazonIapSeam.launchPurchase(activity, sku) { finish(it) }
        }
        monthly.setOnClickListener { buy(SKU_MONTHLY) }
        annual.setOnClickListener { buy(SKU_ANNUAL) }

        // "Restore" is not decoration: a purchase whose verification failed earlier — or one
        // Amazon has already delivered and we never granted — is recovered here. This is the
        // customer-facing half of the deferred-fulfilment design in AmazonIapSeam.
        //
        // 🔴 ROW 211: this used to fire and forget. `restorePurchases()` took no callback, so
        // the status below was the LAST thing that ever happened on this screen — on success
        // as much as on failure. The button is now disabled while the call is in flight (one
        // press, one answer) and re-enabled by finish(), and every outcome routes through the
        // same finish() the purchase buttons use.
        restore.setOnClickListener {
            status.visibility = View.VISIBLE
            status.text = "Checking your Amazon purchases…"
            restore.isEnabled = false
            syncFocus()
            AmazonIapSeam.restorePurchases { result ->
                activity.runOnUiThread { restore.isEnabled = true }
                finish(result)
            }
        }

        // One close path, so "the dialog went away" and "the caller was told" cannot come apart.
        fun close(result: AmazonIapResult) {
            if (closed) return
            applyPresence(AmazonIapPresence.Presence.DISMISSED)
            onFinished(result)
        }
        cancel.setOnClickListener { close(AmazonIapResult.Canceled) }

        // 🔴 A SILENT DROP, found while reading this file for the presence fix — and it is on
        // the exact path John used to discover the window defect. `setCancelable(true)` with no
        // cancel listener means BACK removed the dialog and `onFinished` was NEVER CALLED: no
        // refresh, no `window.dashieSyncSubscription()` (row 217), no answer of any kind to the
        // caller. Two ways out of the same screen, one of them wired and one of them not — the
        // dismiss/notify pair had simply never been made whole (standing rule 2).
        //
        // ⚠️ NOT a double-delivery with the Cancel button above: `dismiss()` does not fire this
        // listener, only `cancel()` does — and `close()` latches regardless.
        dialog.setOnCancelListener {
            Log.i(TAG, "purchase dialog cancelled with BACK — reporting Canceled to the caller")
            close(AmazonIapResult.Canceled)
        }

        dialog.show()
        // A remote must land somewhere useful immediately, before prices arrive — otherwise
        // the first D-pad press goes nowhere. Same decision as every later change: with the
        // terms still disabled this resolves to Restore, and the product callback moves it
        // to a term button once one is actually buyable.
        syncFocus()
    }
}
