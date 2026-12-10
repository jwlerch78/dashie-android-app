package com.dashieapp.Dashie.halite.smarthome.ha

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the TABLET reads from, and asks of, its own Home Assistant (T3, HC 10-14): the second implementation of the
 * `haInventory` / `haPerform` contract (`tools/smart-home-fixtures/dashie-home-plugin.json`, frozen), the first being
 * the iPhone's HaClient.swift. Same commands, same refusals, same read-back. 🔴 Both are gated by the same files:
 * the plugin fixture (reply shapes) and `ha-perform-vectors.json` (which service a call maps to, and how a state reads).
 * Change one implementation, change the vectors, and the other one's test goes red.
 *
 * Kind is NOT mapped here (ha-import.js is the only place). Lights, switches and fans take relay (and lights brightness);
 * covers take ONLY cover_open/close/stop. Anything else is `not_controllable`, refused BEFORE a socket is opened.
 */
class HaClient(private val socket: HaSocket, private val settleMs: List<Long> = listOf(0, 400, 800, 1500)) {

    data class Service(val service: String, val data: JSONObject, val expect: (HaReplies.State) -> Boolean)

    /** HA's three registries: what changes when someone edits HA, not when a light switches (HC 11-12, E). */
    data class Registries(val areas: JSONArray, val devices: JSONArray, val entities: JSONArray)

    /** Everything: the registries AND the states, one socket. [registries] is what [inventoryFrom] can reuse. */
    fun inventory(base: String, token: String): HaReplies.Inventory = inventoryWith(base, token, null).first

    /**
     * With [cached] registries, ONE command (`get_states`) instead of four; without, all four (HC 11-12: the 10 s tick
     * re-read 854 entities' registries every time on the Kingtop). Returns the registries used, for the caller to keep.
     */
    fun inventoryWith(base: String, token: String, cached: Registries?): Pair<HaReplies.Inventory, Registries?> = try {
        val t0 = System.nanoTime()
        val types = (if (cached == null) listOf("config/area_registry/list", "config/device_registry/list", "config/entity_registry/list") else emptyList()) + "get_states"
        val r = socket.run(base, token, types.map { JSONObject().put("type", it) }).map { it as? JSONArray ?: throw IllegalStateException("unreadable registries") }
        val regs = cached ?: Registries(r[0], r[1], r[2])
        val (entities, skipped) = join(regs.devices, regs.entities, r.last())
        val outAreas = objs(regs.areas).mapNotNull { a -> a.str("area_id")?.let { id -> a.str("name")?.let { HaReplies.Area(id, it) } } }
        val ms = (System.nanoTime() - t0) / 1_000_000
        if (cached == null) Log.i(TAG, "SMARTHOME_HA_INVENTORY mode=full areas=${outAreas.size} entities=${entities.size} skipped=$skipped ms=$ms")
        else statesLog.note(ms, entities.size)
        HaReplies.Inventory(true, outAreas, entities, skipped, null) to regs
    } catch (e: Exception) {
        val reason = reason(e)
        Log.w(TAG, "SMARTHOME_HA_INVENTORY result=$reason")
        HaReplies.Inventory(false, emptyList(), emptyList(), 0, reason) to null
    }

    /** States-only reads are the 10 s tick: one summary line per [EVERY] of them, never one per tick. */
    private val statesLog = object {
        var n = 0; var totalMs = 0L
        fun note(ms: Long, entities: Int) {
            n++; totalMs += ms
            if (n % EVERY == 1) Log.i(TAG, "SMARTHOME_HA_INVENTORY mode=states n=$n entities=$entities ms=$ms avg_ms=${totalMs / n}")
        }
    }

    /** `value`: relay → Boolean; brightness → Int 1-100 (clamped); cover_* → none. */
    fun perform(base: String, token: String, entityId: String, action: String, value: Any?): HaReplies.Perform {
        val domain = entityId.substringBefore('.', "")
        val call = if (domain in CONTROLLABLE) service(domain, action, value) else null
        if (call == null) {
            Log.w(TAG, "DROP: SMARTHOME_HA_CONTROL entity=$entityId action=$action not controllable")
            return HaReplies.Perform(false, null, "not_controllable")
        }
        return try {
            val data = JSONObject(call.data.toString()).put("entity_id", entityId)
            socket.run(base, token, listOf(JSONObject().put("type", "call_service").put("domain", domain)
                .put("service", call.service).put("service_data", data)))
            var seen: HaReplies.State? = null
            var settled = false
            for (wait in settleMs) {
                if (wait > 0) Thread.sleep(wait)
                val states = socket.run(base, token, listOf(JSONObject().put("type", "get_states"))).firstOrNull() as? JSONArray
                seen = states?.let { objs(it) }?.firstOrNull { it.str("entity_id") == entityId }?.let(::entityState)
                if (seen != null && call.expect(seen)) { settled = true; break }
            }
            val s = seen ?: run {
                Log.w(TAG, "SMARTHOME_HA_CONTROL entity=$entityId result=device_error (no state after the call)")
                return HaReplies.Perform(false, null, "device_error")
            }
            // 🔴 HC 11-12 (O-approved): when the settle loop runs out, the state read is NOT a confirmation of the set — it
            // logged "confirmed=…" with the OLD level (Pool 2, four sets all "confirmed brightness=54"). So the line says
            // settled=false and read=, never confirmed=, and carries what was asked for, so a bounce can be read off the log.
            val shown = "${s.word ?: if (s.on) "on" else "off"}${s.brightness?.let { " brightness=$it" } ?: ""}"
            val asked = "action=$action${value?.let { " asked=$it" } ?: ""}"
            if (settled) Log.i(TAG, "SMARTHOME_HA_CONTROL entity=$entityId $asked settled=true confirmed=$shown")
            else Log.w(TAG, "SMARTHOME_HA_CONTROL entity=$entityId $asked settled=false read=$shown after_ms=${settleMs.sum()}")
            HaReplies.Perform(true, s, null)
        } catch (e: Exception) {
            val reason = reason(e)
            Log.w(TAG, "SMARTHOME_HA_CONTROL entity=$entityId result=$reason")
            HaReplies.Perform(false, null, reason)
        }
    }

    companion object {
        private const val TAG = "SmartHomeHA"
        private const val EVERY = 30
        val CONTROLLABLE = setOf("light", "switch", "fan", "cover")

        fun reason(e: Exception) = when (e) { is HaAuthRejected -> "ha_signed_out"; is HaUnreachable -> "unreachable"; else -> "device_error" }

        /** HaClient.swift `service`: a cover takes only cover actions, and nothing else takes them. Null = refuse. */
        fun service(domain: String, action: String, value: Any?): Service? {
            if (domain == "cover") return when (action) {
                "cover_open" -> Service("open_cover", JSONObject()) { it.word in setOf("opening", "open") }
                "cover_close" -> Service("close_cover", JSONObject()) { it.word in setOf("closing", "closed") }
                "cover_stop" -> Service("stop_cover", JSONObject()) { it.word !in setOf("opening", "closing") }
                else -> null
            }
            return when (action) {
                "relay" -> (value as? Boolean)?.let { on -> Service(if (on) "turn_on" else "turn_off", JSONObject()) { it.on == on } }
                "brightness" -> {
                    val n = (value as? Number)?.toInt()
                    if (domain != "light" || n == null || value is Boolean) null
                    else n.coerceIn(1, 100).let { pct -> Service("turn_on", JSONObject().put("brightness_pct", pct)) { it.on && abs((it.brightness ?: -99) - pct) <= 1 } }
                }
                else -> null
            }
        }

        /** HaClient.swift `entityState`: a garage door is "on" while open or moving; unavailable is never on. */
        fun entityState(s: JSONObject): HaReplies.State {
            val attrs = s.optJSONObject("attributes") ?: JSONObject()
            val word = s.str("state")
            if (s.str("entity_id")?.startsWith("cover.") != true) return HaReplies.State(word == "on", pct(attrs.opt("brightness")))
            return HaReplies.State(word in setOf("open", "opening", "closing"), null, word, s.str("last_changed"))
        }

        fun pct(raw: Any?): Int? = (raw as? Number)?.takeIf { raw !is Boolean }?.let { (it.toDouble() / 255 * 100).roundToInt() }

        fun mac(connections: JSONArray?): String? {
            for (c in (0 until (connections?.length() ?: 0)).mapNotNull { connections!!.optJSONArray(it) }) {
                if (c.optString(0) != "mac") continue
                val hex = c.optString(c.length() - 1).lowercase().filter { it in "0123456789abcdef" }
                if (hex.length == 12) return hex
            }
            return null
        }

        /** HaClient.swift `join`: registry entries joined with devices and states; disabled/hidden/unregistered skipped. */
        fun join(devices: JSONArray, registry: JSONArray, states: JSONArray): Pair<List<HaReplies.Entity>, Int> {
            val dev = objs(devices).mapNotNull { d -> d.str("id")?.let { it to d } }.distinctBy { it.first }.toMap()
            val st = objs(states).mapNotNull { s -> s.str("entity_id")?.let { it to s } }.distinctBy { it.first }.toMap()
            val out = mutableListOf<HaReplies.Entity>()
            var skipped = 0
            val registered = mutableSetOf<String>()
            for (e in objs(registry)) {
                val id = e.str("id"); val eid = e.str("entity_id")
                if (id == null || eid == null) { skipped++; continue }
                registered += eid
                if (!e.isNull("disabled_by") || !e.isNull("hidden_by")) { skipped++; continue }
                val s = st[eid]
                val attrs = s?.optJSONObject("attributes") ?: JSONObject()
                val d = e.str("device_id")?.let { dev[it] }
                out += HaReplies.Entity(
                    id = id, entityId = eid,
                    name = e.str("name") ?: attrs.str("friendly_name") ?: e.str("original_name") ?: eid,
                    areaId = e.str("area_id") ?: d?.str("area_id"), deviceId = e.str("device_id"),
                    manufacturer = d?.str("manufacturer"), model = d?.str("model"), mac = mac(d?.optJSONArray("connections")),
                    state = s?.str("state"), unit = attrs.str("unit_of_measurement"), brightnessPct = pct(attrs.opt("brightness")),
                    deviceClass = e.str("device_class") ?: e.str("original_device_class") ?: attrs.str("device_class"),
                    lastChanged = if (eid.startsWith("cover.")) s?.str("last_changed") else null,
                )
            }
            skipped += st.keys.count { it !in registered }
            return out.sortedBy { it.entityId } to skipped
        }

        private fun objs(a: JSONArray): List<JSONObject> = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else (opt(k) as? String)
    }
}
