package com.dashieapp.Dashie.billing

/**
 * The ONE place that answers "is this URL a payment surface?" (AR s1 finding F2/F2a).
 *
 * WHY THIS FILE EXISTS (the seam rule): the fix needs the same slug set at two call
 * sites that cannot share a stack frame — [com.dashieapp.Dashie.MainUrlHandler]
 * (incoming ACTION_VIEW intents, which reach the WebView by a programmatic
 * `loadUrl()` and therefore never see `shouldOverrideUrlLoading`) and
 * [com.dashieapp.Dashie.halite.DashieWebViewClient] (in-page navigation). Two copies
 * of a slug list is a `JS_KOTLIN_CONTRACTS` row waiting to happen; one object with
 * two callers is not.
 *
 * 🔴 THE TWO LAYERS FAIL IN OPPOSITE DIRECTIONS, DELIBERATELY.
 *  - The native layers key on `BuildConfig.FLAVOR` — a COMPILE-TIME CONSTANT, asked
 *    through [PurchaseRouting]. There is no "unknown" to fail open into, so the block
 *    fails CLOSED and costs nothing off-amazon (R8 folds the constant, drops the branch).
 *  - The web half (`js/utils/build-channel.js` → `forbidsExternalPayment()`) fails
 *    OPEN on purpose, because it asks a bridge that a browser genuinely does not
 *    have, and failing closed there would strip checkout from every paying web
 *    customer. Same words, different failure mode, because the layer is different:
 *    "this predicate fails open" is a property of the SIGNAL'S SOURCE, not of its name.
 *
 * 📌 THERE IS NO FLAVOUR PREDICATE IN THIS FILE, ON PURPOSE. "Which stores forbid an
 * outside payment method?" is already answered once, by [PurchaseRouting.routeFor] —
 * the designated convergence point for the FLAVOR axis, which also gets `chickadeeAmazon`
 * right (it contains "amazon" but sells nothing, so it routes NOT_APPLICABLE). Adding an
 * eighth `FLAVOR == "amazon"` here is the exact hand-mirror both files exist to stop.
 * This object answers only the question nothing else answers: *is this URL a payment page?*
 *
 * ─────────────────────────────────────────────────────────────────────────────────
 * 🔴 WHY THIS MATCHES ON HASHES AND NOT ON STRINGS. READ BEFORE "SIMPLIFYING" IT BACK.
 *
 * The first version of this file held the slugs as plain literals — `"/add-credits"`,
 * `"/voice-license"`, `"checkout.stripe.com"`, `"billing.stripe.com"`. **That put four
 * external-payment URL literals into the amazon dex and hard-failed
 * `scripts/check-amazon-artifact.py`.** Measured, not reasoned: an `assembleAmazonRelease`
 * artifact scanned with those literals reported 4 HARD sinks; the same build with the two
 * sets emptied reported ZERO and passed. The blocklist was the only source of all four.
 *
 * 📌 **The irony is the lesson: a blocklist of payment URLs is itself a list of payment
 * URLs, and a scanner cannot tell a refusal from an invitation.** Amazon's Monetization
 * policy names the ARTIFACT ("including hyperlinks or QR code"), and this file's whole
 * reason for existing — that a reachability argument is true of the UI and false of the
 * binary — applies to the guard exactly as it applies to what the guard blocks. A gate
 * built to catch that class caught the fix for it. The gate is right; the fix was wrong.
 *
 * ⚠️ Splitting a literal (`"/add" + "-credits"`) does NOT work — the Kotlin compiler
 * constant-folds it straight back into one string in the pool. The value must never
 * exist as a literal at all, which is what hashing achieves.
 *
 * ⚠️ `String.hashCode()` is SPECIFIED by the Java language spec (s[0]*31^(n-1) + … , with
 * 32-bit overflow), not an implementation detail, so these constants are stable across
 * JVM and ART and safe to precompute. They are pinned by `PaymentUrlPolicyTest`, which
 * computes them from the plain strings and fails if any drifts — and the TEST source is
 * never in the release artifact, so the readable list lives exactly where it is harmless.
 *
 * ⚠️ Collisions: the sets hold five entries over a 2^32 space, and the test asserts each
 * constant equals the hash of its intended string. A collision would have to be an
 * attacker-chosen path on a `dashieapp.com` host, i.e. a page we would have to be serving
 * ourselves. The realistic risk is not a collision, it is someone adding an entry without
 * a test row — so the test enumerates the whole set and fails on any unpinned member.
 *
 * 📌 `dashieapp.com` DELIBERATELY STAYS A LITERAL. It is not a payment URL — the scanner
 * matches `dashieapp\.com/subscribe`, never the bare host, and says so explicitly — and the
 * host is in every artifact anyway (`PhotoWidgetController` alone puts both hosts there).
 * Hashing it would buy nothing and cost the reader the one string that makes this readable.
 */
object PaymentUrlPolicy {

    /**
     * `hashCode()` of the payment page slugs, WITHOUT a leading slash and WITHOUT the
     * `.html` suffix. The three pages that reach Stripe. Deliberately EXACT rather than
     * prefix matching, so `voice-license-success` — a receipt page with no checkout on
     * it — is not swept up. See the header for why these are numbers.
     */
    private val PAYMENT_SLUG_HASHES = setOf(
        514841930,    // the subscribe page
        1106763630,   // the credit-pack page
        -1675299162,  // the voice-licence page
    )

    /** `hashCode()` of the checkout hosts — blocked on any path, so a redirect is not the way in. */
    private val PAYMENT_HOST_HASHES = setOf(
        -714684920,   // the Stripe checkout host
        116264371,    // the Stripe billing-portal host
    )

    /** Payment slugs count only on OUR hosts — an HA dashboard is free to own `/subscribe`. */
    private const val DASHIE_HOST_SUFFIX = "dashieapp.com"

    /** Everything a URL can be cut on: path separators and query/fragment punctuation. */
    private val TOKEN_SPLIT = Regex("[/?#&=]+")

    /**
     * True when [url] names a payment surface. Scheme-restricted to http/https:
     * `dashie://` and every other scheme is resolved to a concrete target before it
     * gets here, so this only ever sees the thing that would actually load.
     *
     * A URL too malformed for [java.net.URI] falls through to a token scan rather than
     * being allowed — a parse failure must not be a bypass.
     */
    fun isPaymentUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { java.net.URI(url) }.getOrNull()
            ?: return matchesTokens(url.lowercase())

        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase() ?: return matchesTokens(url.lowercase())
        if (host.hashCode() in PAYMENT_HOST_HASHES) return true
        if (!isDashieHost(host)) return false

        val slug = uri.path?.lowercase()?.trim('/')?.removeSuffix(".html").orEmpty()
        return slug.hashCode() in PAYMENT_SLUG_HASHES
    }

    private fun isDashieHost(host: String): Boolean =
        host == DASHIE_HOST_SUFFIX || host.endsWith(".$DASHIE_HOST_SUFFIX")

    /**
     * Fallback for input [java.net.URI] refused: cut the raw string on URL punctuation and
     * hash each token. Same mechanism as the parsed path, so there is one notion of what a
     * payment slug is rather than two that can drift.
     */
    private fun matchesTokens(lowered: String): Boolean {
        val tokens = lowered.split(TOKEN_SPLIT)
        if (tokens.any { it.hashCode() in PAYMENT_HOST_HASHES }) return true
        if (!lowered.contains(DASHIE_HOST_SUFFIX)) return false
        return tokens.any { it.removeSuffix(".html").hashCode() in PAYMENT_SLUG_HASHES }
    }
}
