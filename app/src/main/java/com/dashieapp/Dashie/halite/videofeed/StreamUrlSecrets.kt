package com.dashieapp.Dashie.halite.videofeed

import org.json.JSONArray
import org.json.JSONObject

/**
 * The camera login inside a feed's stream URL (`rtsp://user:pass@host/…`) belongs on this tablet (and on the
 * household's own Home Assistant, whose integration opens the stream with it), never in Dashie's cloud.
 *
 * Feed rules are uploaded inside `user_devices.settings.home_assistant.videoFeed` ([scrubRules]), and that blob
 * comes back on a restore or from another client. [keepLocalSecrets] stops the scrubbed copy coming back from
 * wiping the login this tablet still holds. HC P0, build plan 20260930_SMART_HOME_HOUSEHOLD.md.
 */
object StreamUrlSecrets {

    /** The URL with its `user:pass@` removed; anything that isn't `scheme://…@…` comes back unchanged. */
    fun strip(url: String): String {
        val at = userInfoEnd(url) ?: return url
        return url.substring(0, url.indexOf("://") + 3) + url.substring(at + 1)
    }

    /** For logs: the URL with its login shown as `***`. */
    fun redact(url: String): String {
        val at = userInfoEnd(url) ?: return url
        return url.substring(0, url.indexOf("://") + 3) + "***" + url.substring(at)
    }

    fun hasUserInfo(url: String): Boolean = userInfoEnd(url) != null

    /**
     * FREE TEXT with every URL login shown as `***` (HC 10-15, O: the PersistentLog SINK runs every line through this,
     * because diagnostics_reports uploads that log). Finds `scheme://` AND the JSON-escaped `scheme:\/\/` (how a rules blob
     * serialises), and removes up to the LAST `@` before the path, like [redact]. The host and path survive.
     * ⚠️ Redact BEFORE any lossy transform (truncation, wrapping, re-encoding): a redactor placed after one can be
     * defeated by it. `rtsp://user:pa`, cut mid-login, has no `@` and would pass through (O 10-15).
     */
    fun redactText(text: String): String {
        if (!text.contains(":/") && !text.contains(":\\/")) return text
        return URL_IN_TEXT.replace(text) { m ->
            val rest = m.groupValues[2]
            val pathStart = rest.indexOfAny(charArrayOf('/', '\\', '?', '#')).let { if (it < 0) rest.length else it }
            val at = rest.lastIndexOf('@', pathStart - 1)
            if (at < 0) m.value else m.groupValues[1] + "***" + rest.substring(at)
        }
    }

    private val URL_IN_TEXT = Regex("""([A-Za-z][A-Za-z0-9+.-]*:(?://|\\/\\/))([^\s"'<>]+)""")

    /**
     * Index of the `@` ending the userinfo, or null. The LAST `@` before the path, so a hand-typed password
     * containing a raw `@` is removed whole rather than leaving its tail behind.
     */
    private fun userInfoEnd(url: String): Int? {
        val scheme = url.indexOf("://").takeIf { it > 0 } ?: return null
        val start = scheme + 3
        val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) url.length else it }
        val at = url.lastIndexOf('@', pathStart - 1)
        return at.takeIf { it >= start }
    }

    /** Copies of [rules] with every string value's URL login removed (a go2rtc rule is NAMED after its URL). */
    fun scrubRules(rules: List<JSONObject>): JSONArray = JSONArray().apply {
        rules.forEach { rule ->
            val copy = JSONObject(rule.toString())
            copy.keys().asSequence().toList().forEach { k ->
                val v = copy.opt(k)
                if (v is String && hasUserInfo(v)) copy.put(k, strip(v))
            }
            put(copy)
        }
    }

    /**
     * [configJson] with its `rules` replaced by [scrubRules] of [rules]: the login-free config. The ONE builder of it for
     * every copy that leaves this tablet's prefs: the JS bridge read (`JsBridgeCameraDelegate.getVideoFeedSettings`) and
     * the WebView localStorage mirror (row 237; `videoFeedMirrorScript`, which until 10-18 wrote the RAW config, logins included,
     * to the dashboard origin). Throws on unparseable [configJson]; each caller DROPs.
     */
    fun scrubConfig(configJson: String, rules: List<JSONObject>): String =
        JSONObject(configJson).put("rules", scrubRules(rules)).toString()

    /**
     * [incoming] rules (from the cloud), with each value this tablet holds a login-bearing version of put back:
     * where the local rule of the same id has `v` and `strip(v)` equals the incoming value, the local `v` wins.
     * A value that really changed (a different host or path) is taken as incoming.
     */
    fun keepLocalSecrets(incoming: JSONArray, local: List<JSONObject>): JSONArray {
        val byId = local.associateBy { it.optString("id") }.filterKeys { it.isNotEmpty() }
        val out = JSONArray()
        for (i in 0 until incoming.length()) {
            val rule = incoming.optJSONObject(i) ?: continue
            val mine = byId[rule.optString("id")]
            if (mine != null) {
                mine.keys().forEach { k ->
                    val v = mine.opt(k)
                    if (v is String && hasUserInfo(v) && rule.optString(k) == strip(v)) rule.put(k, v)
                }
            }
            out.put(rule)
        }
        return out
    }
}
