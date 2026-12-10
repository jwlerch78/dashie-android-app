package com.dashieapp.Dashie.billing

/**
 * Types shared by BOTH sides of the Amazon-IAP seam, so they live in `main` where every
 * flavor compiles them. The seam object itself is per-flavor (see AmazonIapSeam.kt in
 * src/amazonIapImpl and src/amazonIapStub) — same shape as the speaker-ID impl/stub pair
 * that build.gradle.kts already wires, and for the same reason: a class cannot be
 * "overridden" by source set, so the two sides must be parallel files with one API.
 *
 * WHY A SEAM AT ALL: the Appstore SDK is an `amazonImplementation` dependency, so it does
 * not exist on local/staging/prod/firetv/sideload/chickadee*. Code in src/dashie (which
 * every non-chickadee flavor compiles — SubscribeUi, TrialExpiredOverlayManager) must be
 * able to CALL the purchase flow without importing anything Amazon.
 */
sealed class AmazonIapResult {
    /**
     * Purchase completed and the receipt was verified by our server.
     *
     * [entitlementJson] is the verify response VERBATIM when it carries the entitlement payload
     * (row 196), and `null` when it does not — an older server, i.e. prod before row 126's deploy.
     *
     * 🔴 **Verbatim on purpose: the device must not own a field list.** `SubscriptionPreferences
     * .importFromJson` reads only the keys it knows and ignores the rest, so handing the whole
     * body through means the server's shape is the only shape — nothing here to rename, nothing to
     * drift, and the `granted`/`renewal_at` keys riding along are harmless. The moment this carried
     * a parsed subset, that subset would be a second definition of contract #108 living on the
     * client.
     */
    data class Granted(
        val renewalAtIso: String?,
        val entitlementJson: String? = null,
    ) : AmazonIapResult()

    /** The customer backed out. Not an error — no toast, no log noise. */
    object Canceled : AmazonIapResult()

    /**
     * Refused for a reason the customer needs to READ, not a code they need to decode:
     * an active Stripe subscription on the account, or an Amazon account already linked
     * to a different Dashie account (server amendment ① — see amazon-iap-verify).
     */
    data class Refused(val message: String) : AmazonIapResult()

    /**
     * Something failed that a retry might fix (network, RVS inconclusive, our own
     * misconfiguration). ⚠️ Distinct from Refused ON PURPOSE: the server answers 503 with
     * `retry: true` for "we do not know", and telling a paying customer their purchase was
     * declined when we simply could not verify it yet is both wrong and unrecoverable UX.
     */
    data class Retryable(val message: String) : AmazonIapResult()

    /** The SDK is not present or the store is unavailable (a non-amazon build). */
    object Unsupported : AmazonIapResult()
}

/** Product shown in the purchase surface. Price is ALWAYS the SDK's formatted string —
 *  never a literal (amendment ③): prices vary by marketplace and change without us, and a
 *  hardcoded price is exactly the kind of literal a monetization scan reads. */
data class AmazonIapProduct(
    val sku: String,
    val title: String,
    val formattedPrice: String,
    val description: String?,
)
