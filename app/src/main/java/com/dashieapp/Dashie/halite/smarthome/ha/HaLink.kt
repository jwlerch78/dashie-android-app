package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.dashieapp.Dashie.halite.auth.HaOAuthClient

/**
 * This tablet's Home Assistant CONNECTION, made from Settings → Smart Home → Connections without turning on full HA
 * (John 11-11: "I don't want the user to have to enable home assistant fully for this type of functionality").
 * Structure HC-STRUCTURE-20261111_HOME_REFRESH_AND_HA_CONNECTION.md, Part B, O-approved 11-11.
 *
 * 🔴 WHY ITS OWN FILE, never `ConnectionPreferences.haBaseUrl` / `haAccessToken`: `haEnabled` DEFAULTS TRUE
 * (ConnectionPreferences.kt `haEnabled`), so an address written there makes [com.dashieapp.Dashie.halite.preferences.HaConfigured]
 * true on a tablet that never set HA up, which flips it to the HA dashboard (widget `replace_ha`, boot path, feeds).
 * A test pins that a link never touches those keys.
 *
 * 🔴 NEVER DUMP THIS FILE (O 11-11, condition 2). It holds a live HA access + refresh token pair, the same class as
 * `dashie_lite_prefs.xml`. Only [host] may reach a log, a BUGS row or a transcript. Local only: never synced.
 *
 * 🔴 SIGN-OUT KEEPS IT, DELIBERATELY (O-approved 11-11; flagged to John). Precedent: the HA token copy in `dashie_api_prefs`
 * is KEEP, and John's sign-out rule (09-16) clears only Dashie-ACCOUNT state. An HA connection belongs to the house the
 * tablet is in, not to whoever is signed in. KEEP is acceptable ONLY because Settings → Smart Home → Connections has a
 * Disconnect that [clear]s it. A test pins both (HaSourceTest), so a sweep reads this as a decision, not an omission.
 *
 * Precedence (O 11-11, condition 3): a FULL-HA tablet uses its dashboard's sign-in ([HaSource]), and a link is ignored.
 * When a linked tablet turns full HA on, the link is CLEARED at that moment ([HaSource.credentials] notices and calls
 * [clear]), so no live refresh token sits here with no reader.
 */
class HaLink(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The HA base URL, no path, no trailing slash; "" when not connected. */
    val url: String get() = prefs.getString(KEY_URL, "") ?: ""
    val signedIn: Boolean get() = url.isNotEmpty() && (prefs.getString(KEY_REFRESH, "") ?: "").isNotEmpty()

    /** The only field that may be logged. */
    val host: String get() = runCatching { java.net.URI(url).host }.getOrNull() ?: ""

    fun store(baseUrl: String, accessToken: String, refreshToken: String, expiresInSec: Long) {
        val base = normalise(baseUrl)
        require(base.isNotEmpty() && refreshToken.isNotEmpty()) { "an HA link needs an address and a refresh token" }
        prefs.edit().putString(KEY_URL, base).putString(KEY_ACCESS, accessToken).putString(KEY_REFRESH, refreshToken)
            .putLong(KEY_EXPIRY, now() + expiresInSec * 1000).commit()
        Log.i(TAG, "SMARTHOME_HA_LINK stored host=$host")
        TabletHa.forgetRegistries("ha_link_stored")
    }

    fun clear(reason: String) {
        if (url.isEmpty() && !prefs.contains(KEY_REFRESH)) return
        val h = host
        prefs.edit().clear().commit()
        Log.i(TAG, "SMARTHOME_HA_LINK cleared host=$h reason=$reason")
        TabletHa.forgetRegistries("ha_link_cleared")
    }

    /** Blocking (it may refresh over the network). (baseUrl, accessToken), or null when not connected or refused. */
    fun credentialsSync(refresh: (String, String) -> HaOAuthClient.Result = { b, r -> HaOAuthClient.refreshAccessToken(b, r) }): Pair<String, String>? {
        val base = url
        val refreshToken = prefs.getString(KEY_REFRESH, "") ?: ""
        if (base.isEmpty() || refreshToken.isEmpty()) return null
        val access = prefs.getString(KEY_ACCESS, "") ?: ""
        if (access.isNotEmpty() && now() < prefs.getLong(KEY_EXPIRY, 0L) - SKEW_MS) return base to access
        return when (val r = refresh(base, refreshToken)) {
            is HaOAuthClient.Result.Success -> {
                prefs.edit().putString(KEY_ACCESS, r.accessToken).putString(KEY_REFRESH, r.refreshToken.ifEmpty { refreshToken })
                    .putLong(KEY_EXPIRY, now() + r.expiresIn * 1000).commit()
                base to r.accessToken
            }
            is HaOAuthClient.Result.HttpError -> {
                // HA refused the refresh token (revoked in HA's profile page, or HA was reset): the link is dead.
                Log.w(TAG, "DROP: SMARTHOME_HA_LINK refresh refused host=$host code=${r.code} - reconnect in Settings")
                null
            }
            else -> { Log.w(TAG, "DROP: SMARTHOME_HA_LINK refresh failed host=$host (network)"); null }
        }
    }

    companion object {
        private const val TAG = "SmartHomeHa"
        /** Declared in SignOutScopeManifest. */
        const val FILE = "dashie_smart_home_ha_link"
        private const val KEY_URL = "url"
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_EXPIRY = "expiry_ms"
        private const val SKEW_MS = 60_000L

        /** "http://ha.local:8123/lovelace/0?x" → "http://ha.local:8123". "" when it is not an http(s) URL. */
        fun normalise(raw: String): String = runCatching {
            val u = java.net.URI(raw.trim())
            if (u.scheme !in setOf("http", "https") || u.host.isNullOrEmpty()) "" else
                "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}"
        }.getOrDefault("")
    }
}
