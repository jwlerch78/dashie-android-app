package com.dashieapp.Dashie.halite.ha

import java.net.URI

/**
 * Which HA box a relayed `hassTokens` blob belongs to, and whether native may store it.
 *
 * Contract row "HA TOKEN RELAY" (.reference/JS_KOTLIN_CONTRACTS.md): tokens written into native prefs must belong to
 * native's own HA box. The web panel's HA URL is a separate setting, so a relay from a panel on box A must not land
 * against native's box B (measured on the Samsung vc384: the mint then sent A's token to B, `Live token HTTP 401`).
 * HA's own hassTokens carry `hassUrl`, and so does the blob native builds (ConnectionPreferences.buildHassTokensJson).
 */
object HaTokenOrigin {
    sealed class Verdict {
        object Store : Verdict()
        /** No HA box configured natively yet: nothing to mismatch. */
        object StoreNoNativeBox : Verdict()
        data class Refuse(val marker: String, val detail: String) : Verdict()
    }

    /** scheme://host[:port], lowercased, default port dropped ("http://ip:80" == "http://ip"). Null if unparseable. */
    fun origin(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val u = URI(url.trim())
            val scheme = u.scheme?.lowercase() ?: return null
            val host = u.host?.lowercase() ?: return null
            val port = u.port
            val default = when (scheme) { "http" -> 80; "https" -> 443; else -> -1 }
            if (port == -1 || port == default) "$scheme://$host" else "$scheme://$host:$port"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The OUTBOUND half: may native's pending hassTokens blob be injected into the HA page at [pageUrl]? Only when the
     * blob's own hassUrl is that page's origin. `isHaUrl` admits any :8123 page, so without this a household that moved
     * boxes offered the new box's token to the old box's page (VH, Samsung vc385, 10-12).
     */
    fun decideInject(tokenJson: String?, pageUrl: String?): Verdict {
        val hassUrl = try { tokenJson?.let { org.json.JSONObject(it).optString("hassUrl", "").ifEmpty { null } } } catch (_: Exception) { null }
        val tokens = origin(hassUrl)
            ?: return Verdict.Refuse("DROP: ha-tokens-inject-no-origin", "page=${origin(pageUrl)}")
        val page = origin(pageUrl)
        return if (tokens == page) Verdict.Store
        else Verdict.Refuse("DROP: ha-tokens-inject-origin-mismatch", "tokens=$tokens page=$page (kept pending)")
    }

    fun decide(hassUrl: String?, nativeAuthOrigin: String?): Verdict {
        val native = origin(nativeAuthOrigin) ?: return Verdict.StoreNoNativeBox
        val incoming = origin(hassUrl)
            ?: return Verdict.Refuse("DROP: ha-tokens-no-origin", "hassUrl=${hassUrl ?: "<absent>"} native=$native")
        return if (incoming == native) Verdict.Store
        else Verdict.Refuse("DROP: ha-tokens-origin-mismatch", "hassUrl=$incoming native=$native")
    }
}
