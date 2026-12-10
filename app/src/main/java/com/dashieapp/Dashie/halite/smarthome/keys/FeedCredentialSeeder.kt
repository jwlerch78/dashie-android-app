package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.CameraFeedLink
import com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * Puts each camera login THIS tablet holds into its [CredentialStore], so P3 can hand it to household phones
 * (HC-STRUCTURE-20261014_CAMERA_ACCESS_IPHONE §3③; John 10-15: "primarily a non-Ha use case", HA supported too).
 *
 * Why it exists: P3 sends only what is in the store, and before this nothing wrote camera logins there; a camera's login
 * lived only in its rule's RTSP URL (`rtsp://user:pass@host/…`) in local prefs. Both stores land there: a no-HA tablet's
 * own `store:"home"` rules (the server copy in home_feeds carries no login, plan D6) and an HA tablet's rules synced from
 * HA `/feeds`. So one reader covers both, and nothing here depends on HA.
 *
 * Ref = `cam:<rule id>`. Secret = `{"v":1,"user":…,"pass":…}`. The login is never logged.
 *
 * 🔴 A rule WITHOUT a login in its URL leaves any stored login alone. That is the normal shape of a rule on a tablet that
 * got the login from another tablet over P3, and of the cloud copy; deleting on it would wipe logins this tablet can't
 * recover. An entry is removed only when its rule is gone.
 */
object FeedCredentialSeeder {
    private const val TAG = "SmartHomeCreds"
    const val PREFIX = "cam:"
    const val KIND = "camera"

    data class Result(val written: Int, val unchanged: Int, val removed: Int, val skipped: Int)

    /** Runs only with Smart Home on: the store's first use creates a Keystore key, and a feature-off tablet stays untouched. */
    fun seedIfEnabled(context: Context, store: CredentialStore = CredentialStore(context)): Result? {
        if (!SmartHomePreferences(context).enabled) return null
        return seed(VideoFeedPreferences(context).getRules(), store)
    }

    fun seed(rules: List<JSONObject>, store: CredentialStore): Result {
        var written = 0; var unchanged = 0; var skipped = 0
        val ruleRefs = mutableSetOf<String>()
        for (rule in rules) {
            val id = rule.optString("id")
            val ref = PREFIX + id
            if (id.isBlank() || !CredentialStore.REF.matches(ref)) {
                Log.w(TAG, "DROP: SMARTHOME_CRED_SEED rule id unusable as a ref (len=${id.length})"); skipped++; continue
            }
            ruleRefs += ref
            if (rule.optString("streamSourceType") != "rtsp") continue
            val login = loginOf(rule.optString("streamSourceUrl")) ?: continue
            val secret = JSONObject().put("v", 1).put("user", login.first).put("pass", login.second).toString().toByteArray()
            if (store.get(ref)?.contentEquals(secret) == true) { unchanged++; continue }
            if (store.put(ref, "rtsp", KIND, secret)) written++ else skipped++   // put logged its DROP
        }
        val stale = store.list().map { it.ref }.filter { it.startsWith(PREFIX) && it !in ruleRefs }
        stale.forEach { store.remove(it) }
        val r = Result(written, unchanged, stale.size, skipped)
        if (written + stale.size + skipped > 0) {
            Log.i(TAG, "SMARTHOME_CRED_SEEDED written=${r.written} unchanged=${r.unchanged} removed=${r.removed} skipped=${r.skipped}")
        }
        return r
    }

    /**
     * [url] with the stored `cam:<ruleId>` login filled in when the URL carries none of its own: the ONE reader of what
     * [seed] (and a phone's `/camera-login`) writes, shared by the relay (Go2rtcMedia) and the tablet's own screen
     * (DirectFeed), so the two cannot disagree on which login a camera plays with. A URL with a login wins; no stored login
     * (or an unopenable one, which the store logged) returns [url] unchanged. 🔴 The result can carry a secret: never log it.
     */
    fun withStoredLogin(url: String, ruleId: String, store: CredentialStore): String {
        if (StreamUrlSecrets.hasUserInfo(url)) return url
        val login = store.get(PREFIX + ruleId)?.let { runCatching { JSONObject(String(it)) }.getOrNull() } ?: return url
        val user = login.optString("user").takeIf { it.isNotEmpty() } ?: return url
        return CameraFeedLink.withLogin(url, user, login.optString("pass"))
    }

    /** `user` and `pass` from an RTSP URL's user-info, percent-decoded; null when there is none. */
    internal fun loginOf(url: String): Pair<String, String>? {
        val info = runCatching { URI(url).rawUserInfo }.getOrNull() ?: return null
        val cut = info.indexOf(':')
        val user = decode(if (cut < 0) info else info.substring(0, cut))
        val pass = if (cut < 0) "" else decode(info.substring(cut + 1))
        return if (user.isEmpty()) null else user to pass
    }

    private fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
}
