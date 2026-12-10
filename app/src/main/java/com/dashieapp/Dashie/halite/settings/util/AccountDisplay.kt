package com.dashieapp.Dashie.halite.settings.util

/**
 * How an account is LABELLED for a human — the Kotlin half of JS_KOTLIN_CONTRACTS row 116.
 *
 * 🔴 WHY THIS EXISTS. Apple's Hide My Email gives a real, routable, completely opaque address
 * (`d45pbw4z2y@privaterelay.appleid.com`). Rendered raw in Account or Family it identifies nobody,
 * and every Apple user who picks Hide My Email gets a different one.
 *
 * 🔴 WHY IT IS A CONTRACT AND NOT JUST A HELPER. Settings on Android is NATIVE (CLAUDE.md), so this
 * rule must exist here; it must also exist in the browser for web/desktop. Those are two copies of
 * one rule, and if they disagree a household member reads "Sam" on the tablet and `d45pbw…` on the
 * web — one person appearing as two. The JS copy is `js/data/auth/account-display.js`.
 *
 * ⚠️ THERE IS A THIRD COPY OF THE PREDICATE, and the contract row names it rather than pretending
 * there are two: `supabase/functions/jwt-auth/utils/provider-identity.ts:199-201`. That one is
 * SECURITY-ADJACENT — it decides whether an address may ever be used to recognise a human
 * (`chooseAccountMatch` refuses the email fallback for relay addresses). This one is cosmetic. They
 * must still agree about what a relay address IS.
 *
 * ⚠️ RELABEL, NOT CONCEAL. [accountDisplayLabel] chooses what to show FIRST; it never claims the
 * address does not exist. Surfaces with room show [formatAccountEmail] underneath, which describes
 * the relay rather than hiding it — a support conversation that cannot name the account is worse
 * than an ugly string.
 */
object AccountDisplay {

    /** Kept identical to the JS constant so the two can be compared by eye and by gate. */
    const val APPLE_HIDDEN_LABEL = "Apple ID (hidden email)"

    /** Shown when an account has no name and no address at all. */
    const val UNKNOWN_ACCOUNT_LABEL = "Dashie account"

    private const val APPLE_RELAY_SUFFIX = "@privaterelay.appleid.com"

    /**
     * Is this one of Apple's relay addresses?
     * Same rule as the server's `isApplePrivateRelay` and the JS copy, down to the lower-casing.
     * `endsWith`, never `contains` — `x@privaterelay.appleid.com.evil.test` is a different domain.
     */
    @JvmStatic
    fun isApplePrivateRelay(email: String?): Boolean =
        email != null && email.lowercase().endsWith(APPLE_RELAY_SUFFIX)

    /**
     * The best human label for an account. Precedence, matching the JS copy exactly:
     *   1. [displayName]  — a name a human chose. Always wins.
     *   2. [contactEmail] — an address the user gave us themselves (item 2 of the relay plan;
     *                       absent until that ships, accepted now so the rule need not change).
     *   3. a NON-relay [email] — meaningful for Google/Microsoft.
     *   4. a relay [email] → a description, never the raw string.
     *   5. nothing usable → a neutral label, NEVER an empty string. An empty label renders as a
     *      blank row, which reads as a broken list rather than as missing data.
     */
    @JvmStatic
    fun accountDisplayLabel(
        displayName: String? = null,
        contactEmail: String? = null,
        email: String? = null,
    ): String {
        // A relay address passed AS the name is not a name (U s16): sign-in paths store
        // `name = user.name || user.email`, so without this the relay string was shown raw.
        val name = displayName?.trim().orEmpty()
        if (name.isNotEmpty() && !isApplePrivateRelay(name)) return name

        val contact = contactEmail?.trim().orEmpty()
        if (contact.isNotEmpty()) return contact

        val addr = email?.trim().orEmpty()
        if (addr.isNotEmpty() && !isApplePrivateRelay(addr)) return addr
        if (addr.isNotEmpty()) return APPLE_HIDDEN_LABEL

        return UNKNOWN_ACCOUNT_LABEL
    }

    /**
     * How to render the ADDRESS itself where one is shown (under a name, in account details).
     * An absent address renders EMPTY rather than as a placeholder — inventing one here would put
     * "Dashie account" into a field meant to hold an email.
     */
    @JvmStatic
    fun formatAccountEmail(email: String?): String {
        val addr = email?.trim().orEmpty()
        if (addr.isEmpty()) return ""
        if (!isApplePrivateRelay(addr)) return addr
        return "$APPLE_HIDDEN_LABEL · $addr"
    }
}
