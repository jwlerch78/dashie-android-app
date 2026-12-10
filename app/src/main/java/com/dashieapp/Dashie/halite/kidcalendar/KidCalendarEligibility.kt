package com.dashieapp.Dashie.halite.kidcalendar

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dashieapp.Dashie.halite.settings.settingsWebViewOrDrop
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * D-683, contracts row 284: which calendars are a kid's OWN, and which can carry a kid tag, AS JS ANSWERS IT.
 * `window.dashieKidCalendarEligibility(memberId)` (js/shared/kid-tablet/kid-calendar-eligibility.js, U) owns the answer;
 * Kotlin READS it and never re-derives it (O's ruling: Kotlin's calendar/member payloads are JS text embedded in the APK, so
 * a field derived here would be a second definition frozen at build time).
 *
 * The global is ASYNC (it awaits familyService + calendarService), so evaluateJavascript cannot read it in place: the
 * script awaits it and answers through `DashieNative.onKidCalendarEligibility(requestId, json)`.
 *
 * Every non-answer is null, which callers treat as TODAY'S behaviour: own = the member's assignedCalendars, every
 * calendar taggable. That covers an absent global (an older web set), a null answer (unknown kid, services not ready,
 * which logs `DROP: KIDCALELIG` in JS), a throw, garbage, and no answer within [TIMEOUT_MS].
 */
data class KidCalendarEligibility(val ownCalendarIds: Set<String>, val taggable: Map<String, Boolean>) {

    fun isOwn(prefixedId: String): Boolean = prefixedId in ownCalendarIds

    /** A calendar missing from the map is taggable (row 284: absent => true). */
    fun taggableOf(prefixedId: String): Boolean = taggable[prefixedId] ?: true

    companion object {
        /** The script's own markers for "no answer" (never valid JSON objects, so they cannot collide with one). */
        const val ABSENT = "__absent__"
        const val ERROR_PREFIX = "error:"

        /** Pure: the JS answer -> eligibility, or null for every kind of non-answer. */
        fun parse(raw: String?): KidCalendarEligibility? {
            if (raw.isNullOrBlank() || raw == "null" || raw == ABSENT || raw.startsWith(ERROR_PREFIX)) return null
            val o = try { JSONObject(raw) } catch (_: Exception) { return null }
            val ids = o.optJSONArray("ownCalendarIds") ?: return null
            val own = (0 until ids.length()).mapNotNull { ids.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
            val tagMap = o.optJSONObject("taggable")
            val taggable = mutableMapOf<String, Boolean>()
            tagMap?.keys()?.forEach { k -> (tagMap.opt(k) as? Boolean)?.let { taggable[k] = it } }
            return KidCalendarEligibility(own, taggable)
        }
    }
}

/** The request round trip. One pending callback per request id; a late or unknown answer is a loud drop. */
object KidCalendarEligibilityRequests {
    private const val TAG = "KidCalendarElig"
    const val TIMEOUT_MS = 8_000L
    private val pending = ConcurrentHashMap<String, (KidCalendarEligibility?) -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Ask the dashboard WebView for [memberId]'s eligibility; [onResult] runs once, null meaning "use today's rule". */
    fun load(memberId: String, onResult: (KidCalendarEligibility?) -> Unit) {
        val wv = settingsWebViewOrDrop("KidCalendarEligibility.load", "the kid calendar eligibility read") ?: run {
            onResult(null); return
        }
        val requestId = UUID.randomUUID().toString()
        pending[requestId] = onResult
        main.postDelayed({
            pending.remove(requestId)?.let {
                Log.w(TAG, "DROP: KIDCALELIG no answer for $memberId in ${TIMEOUT_MS}ms - today's rule (assignedCalendars, all taggable)")
                it(null)
            }
        }, TIMEOUT_MS)
        // BUNDLE-EXEMPT: dashieKidCalendarEligibility — native Settings Family > a child and Kids Parents > Calendars need a signed-in household; kiosk mode has none and Dashie Kids has no kiosk mode (REASONED; the lint green proves only that the webapp definition is named, not that this path never runs in kiosk)
        val script = """
            (async () => {
              let out = '${KidCalendarEligibility.ABSENT}';
              try {
                const f = window.dashieKidCalendarEligibility;
                if (typeof f === 'function') { const r = await f(${JSONObject.quote(memberId)}); out = r == null ? 'null' : JSON.stringify(r); }
              } catch (e) { out = '${KidCalendarEligibility.ERROR_PREFIX}' + ((e && e.message) || 'unknown'); }
              try { window.DashieNative.onKidCalendarEligibility(${JSONObject.quote(requestId)}, out); } catch (_) {}
            })()
        """.trimIndent()
        wv.post { wv.evaluateJavascript(script, null) }
    }

    /** From the bridge (JsBridgeSettingsDataDelegate.onKidCalendarEligibility). Any thread. */
    fun deliver(requestId: String, raw: String) {
        val cb = pending.remove(requestId)
        if (cb == null) {
            Log.w(TAG, "DROP: KIDCALELIG answer for an unknown or timed-out request")
            return
        }
        val elig = KidCalendarEligibility.parse(raw)
        if (elig == null) {
            val why = when {
                raw == KidCalendarEligibility.ABSENT -> "the page has no dashieKidCalendarEligibility (older web set)"
                raw.startsWith(KidCalendarEligibility.ERROR_PREFIX) -> "it threw: ${raw.removePrefix(KidCalendarEligibility.ERROR_PREFIX).take(120)}"
                else -> "it answered ${raw.take(40)}"
            }
            Log.w(TAG, "DROP: KIDCALELIG no eligibility - $why - today's rule (assignedCalendars, all taggable)")
        } else {
            Log.i(TAG, "KIDCALELIG: own=${elig.ownCalendarIds.size} untaggable=${elig.taggable.count { !it.value }}")
        }
        main.post { cb(elig) }
    }
}
