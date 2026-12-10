package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy.Decision.ALLOW
import com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy.Decision.REFUSE
import com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy.Outbound
import com.dashieapp.Dashie.halite.lock.PinState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-441: the ONE decision both WebView hooks consult in Dashie Kids. Mutations: drop the `!kidsApp` early return -> the
 * family CONTROL reds; allow any https host -> the maps/example legs red; ASK on NONE -> the no-PIN leg reds.
 * FLOOR: the table only. NOT proof the hooks call it (the walk's L6 probes on the Fire: KIDSLINK refused, Kids resumed).
 */
class KidsOutboundPolicyTest {
    private val app = "dev.dashieapp.com"
    private fun kids(url: String?) = KidsOutboundPolicy.decide(url, app, kidsApp = true)

    @Test fun `the app's own pages stay in the app`() {
        assertEquals(ALLOW, kids("https://dev.dashieapp.com/kid/app.html"))
        assertEquals(ALLOW, kids("https://DEV.dashieapp.com/js/widgets/calendar/calendar.html?x=1"))
        assertEquals(ALLOW, kids("/kid/app.html"))
        assertEquals(ALLOW, kids("about:blank"))
        assertEquals(ALLOW, kids("data:text/html,x"))
    }

    @Test fun `everything else is refused in Kids - the two measured probes, other schemes, junk`() {
        assertEquals(REFUSE, kids("https://www.google.com/maps/search/?api=1&query=x"))   // the onCreateWindow probe
        assertEquals(REFUSE, kids("https://example.com/?ks-toplevel-probe"))             // the top-level probe
        assertEquals(REFUSE, kids("http://dashieapp.com/"))                              // the marketing site: another host
        assertEquals(REFUSE, kids("https://app.dashieapp.com/"))                         // prod host on a staging build
        assertEquals(REFUSE, kids("tel:+15551234"))
        assertEquals(REFUSE, kids("intent://scan/#Intent;scheme=zxing;end"))
        assertEquals(REFUSE, kids("market://details?id=x"))
        // The scheme rule on its own: these carry the APP'S host, so only the scheme stops them (mutant M4 survived without).
        assertEquals(REFUSE, kids("intent://dev.dashieapp.com/#Intent;scheme=https;end"))
        assertEquals(REFUSE, kids("ftp://dev.dashieapp.com/x"))
        assertEquals(REFUSE, kids("https://"))
        assertEquals(REFUSE, KidsOutboundPolicy.decide("https://x.com", null, kidsApp = true))
    }

    @Test fun `CONTROL - a family build is never refused, whatever the URL`() {
        for (u in listOf("https://example.com/", "tel:1", "intent://x", "https://www.google.com/maps")) {
            assertEquals(u, ALLOW, KidsOutboundPolicy.decide(u, app, kidsApp = false))
        }
    }

    @Test fun `openExternal - SET asks every time, no PIN denies with the prompt (John 10-23), not received denies`() {
        assertEquals(Outbound.ASK, KidsOutboundPolicy.outboundFor(PinState.SET))
        assertEquals(Outbound.DENY_NO_PIN, KidsOutboundPolicy.outboundFor(PinState.NONE))
        assertEquals(Outbound.DENY_NOT_RECEIVED, KidsOutboundPolicy.outboundFor(PinState.NOT_RECEIVED))
        assertEquals("A parent PIN is needed — set one in Dashie on your phone.", KidsOutboundPolicy.NO_PIN_PROMPT)
    }

    @Test fun `only an https page may be opened externally`() {
        assertTrue(KidsOutboundPolicy.openableExternally("https://dashieapp.com/console#account"))
        for (u in listOf("http://dashieapp.com", "intent://x#Intent;end", "javascript:alert(1)", "file:///sdcard/x", "", null)) {
            assertFalse(u.toString(), KidsOutboundPolicy.openableExternally(u))
        }
    }

    @Test fun `the app host comes from DASHIE_URL`() {
        assertEquals("dev.dashieapp.com", KidsOutboundPolicy.appHostOf("https://dev.dashieapp.com"))
        assertEquals("app.dashieapp.com", KidsOutboundPolicy.appHostOf("https://app.dashieapp.com/"))
    }

    // D-512 (d). Mutation: return false -> the Kids leg reds; return true -> the family CONTROL reds.
    @Test fun `D-512 - Kids refuses a URL handed in from outside, the family app keeps its chooser feature`() {
        assertTrue(KidsOutboundPolicy.refusesIncomingUrl(kidsApp = true))
        assertFalse("CONTROL: the family dashboard still opens a chosen link", KidsOutboundPolicy.refusesIncomingUrl(kidsApp = false))
    }

    // D-512 (e). Mutations: drop `kidsApp &&` -> the family CONTROL reds; always true -> the "ok" leg reds.
    @Test fun `D-512 - Back on a page without the kid handler returns to the kid entry, in Kids only`() {
        assertTrue(KidsOutboundPolicy.backNeedsKidEntry(kidsApp = true, jsResult = "\"no-handler\""))
        assertFalse("the kid page handled it", KidsOutboundPolicy.backNeedsKidEntry(kidsApp = true, jsResult = "\"ok\""))
        assertFalse("no answer is not a reason to navigate", KidsOutboundPolicy.backNeedsKidEntry(kidsApp = true, jsResult = null))
        assertFalse("CONTROL: the family app never redirects", KidsOutboundPolicy.backNeedsKidEntry(kidsApp = false, jsResult = "\"no-handler\""))
    }

    @Test fun `B10 - the deletion page is the Console's Account page on the build's own host, and openExternal can open it`() {
        val u = KidsOutboundPolicy.deleteAccountUrl("https://dev.dashieapp.com/")
        assertEquals("https://dev.dashieapp.com/console#account", u)
        assertTrue(KidsOutboundPolicy.openableExternally(u))
    }
}
