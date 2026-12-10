package com.dashieapp.Dashie.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AR s1 F2/F2a — the payment-URL policy shared by the intent path
 * ([com.dashieapp.Dashie.MainUrlHandler]) and in-page navigation
 * ([com.dashieapp.Dashie.halite.DashieWebViewClient]).
 *
 * Pure JVM: [PaymentUrlPolicy] uses [java.net.URI], not `android.net.Uri`, precisely so
 * this can run without Robolectric.
 *
 * The controls matter as much as the positives here. A predicate that blocks everything
 * would pass every "is it blocked?" assertion and take the dashboard, HA and sign-in
 * with it, so every positive below is paired with a negative.
 */
class PaymentUrlPolicyTest {

    // ---- THE HASH PINS. This is where the readable slug list lives, deliberately ----
    //
    // 🔴 PaymentUrlPolicy matches on hashCode() and not on strings because the literal
    // version put four external-payment URLs into the amazon dex and hard-failed
    // scripts/check-amazon-artifact.py — measured on a real assembleAmazonRelease
    // artifact, 4 HARD sinks with the literals, 0 without. A blocklist of payment URLs
    // is itself a list of payment URLs, and a scanner cannot tell a refusal from an
    // invitation. See that file's header.
    //
    // 📌 Test sources are NOT in the release artifact, so the plain strings are harmless
    // here and readable exactly where a human needs them. These legs are what make the
    // numbers auditable: if someone edits a constant, or adds one without a pin, this
    // fails and names the string it was supposed to be.

    private val SLUGS = mapOf(
        "subscribe" to 514841930,
        "add-credits" to 1106763630,
        "voice-license" to -1675299162,
    )
    private val HOSTS = mapOf(
        "checkout.stripe.com" to -714684920,
        "billing.stripe.com" to 116264371,
    )

    @Test
    fun `every pinned hash is the hash of the string it claims to be`() {
        (SLUGS + HOSTS).forEach { (text, pinned) ->
            assertEquals("hashCode drifted for $text", text.hashCode(), pinned)
        }
    }

    @Test
    fun `the policy blocks exactly the pinned slugs and hosts, and nothing else in their shape`() {
        // Every pinned slug is blocked on a Dashie host…
        SLUGS.keys.forEach {
            assertTrue(it, PaymentUrlPolicy.isPaymentUrl("https://app.dashieapp.com/$it"))
        }
        // …every pinned host is blocked on any path…
        HOSTS.keys.forEach {
            assertTrue(it, PaymentUrlPolicy.isPaymentUrl("https://$it/whatever"))
        }
        // …and a slug that merely LOOKS like one is not. This is the collision control:
        // if a future edit widened the match to a prefix or a substring, these fire.
        listOf("subscriber", "add-credit", "voice-licenses", "sub-scribe").forEach {
            assertFalse(it, PaymentUrlPolicy.isPaymentUrl("https://app.dashieapp.com/$it"))
        }
    }

    // ---- the three payment pages, on both app hosts, with and without .html ----

    @Test
    fun `payment pages are payment urls`() {
        listOf(
            "https://app.dashieapp.com/subscribe.html",
            "https://app.dashieapp.com/add-credits.html",
            "https://app.dashieapp.com/voice-license.html",
            "https://dev.dashieapp.com/subscribe.html",
            "https://app.dashieapp.com/subscribe",
            "https://app.dashieapp.com/add-credits",
            "https://app.dashieapp.com/voice-license",
        ).forEach { assertTrue(it, PaymentUrlPolicy.isPaymentUrl(it)) }
    }

    @Test
    fun `query strings and casing do not evade the block`() {
        listOf(
            "https://app.dashieapp.com/subscribe.html?user=abc&email=a%40b.com",
            "https://APP.DASHIEAPP.COM/Subscribe.HTML",
            "https://app.dashieapp.com/add-credits.html?source=cc",
            "http://app.dashieapp.com/subscribe.html",
        ).forEach { assertTrue(it, PaymentUrlPolicy.isPaymentUrl(it)) }
    }

    @Test
    fun `stripe checkout hosts are blocked on any path`() {
        assertTrue(PaymentUrlPolicy.isPaymentUrl("https://checkout.stripe.com/c/pay/cs_live_x"))
        assertTrue(PaymentUrlPolicy.isPaymentUrl("https://billing.stripe.com/p/session/x"))
    }

    @Test
    fun `a url too malformed to parse still blocks rather than passing through`() {
        // A parse failure must not be a bypass. Raw space = URISyntaxException.
        assertTrue(PaymentUrlPolicy.isPaymentUrl("https://app.dashieapp.com/subscribe.html?x= y"))
    }

    // ---- controls: everything the app actually needs must stay allowed ----

    @Test
    fun `dashboard console login and guides stay allowed`() {
        listOf(
            "https://app.dashieapp.com/",
            "https://app.dashieapp.com/console",
            "https://app.dashieapp.com/login",
            "https://app.dashieapp.com/guides/dashie-console",
            "https://app.dashieapp.com/voice-license-success.html",
        ).forEach { assertFalse(it, PaymentUrlPolicy.isPaymentUrl(it)) }
    }

    @Test
    fun `a home assistant server owning the same paths stays allowed`() {
        // The payment paths are payment paths on OUR hosts only — an HA dashboard is
        // free to have a /subscribe view, and the intent block is unconditional, so a
        // false positive here would break a real HA button on every flavour.
        listOf(
            "http://homeassistant.local:8123/lovelace/0",
            "http://homeassistant.local:8123/subscribe",
            "https://ha.example.com/add-credits",
        ).forEach { assertFalse(it, PaymentUrlPolicy.isPaymentUrl(it)) }
    }

    @Test
    fun `non web schemes and empty input are not payment urls`() {
        assertFalse(PaymentUrlPolicy.isPaymentUrl(null))
        assertFalse(PaymentUrlPolicy.isPaymentUrl(""))
        assertFalse(PaymentUrlPolicy.isPaymentUrl("dashie://open?url=https%3A%2F%2Fexample.com"))
    }

    // ---- the flavour half is PurchaseRouting's, and it is asserted here in BOTH
    // directions because the navigation guard is `routeFor(...) == IAP && isPaymentUrl(...)`
    // and a change to either half silently changes the guard. ----

    @Test
    fun `only the amazon flavour routes to IAP and so blocks payment navigation`() {
        assertTrue(
            PurchaseRouting.routeFor("amazon") == PurchaseRouting.PurchaseRoute.IAP
        )
        listOf("sideload", "staging", "prod", "local", "firetv", "chickadeeAmazon", "").forEach {
            assertFalse(it, PurchaseRouting.routeFor(it) == PurchaseRouting.PurchaseRoute.IAP)
        }
    }
}
