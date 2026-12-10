package com.dashieapp.Dashie.halite.smarthome.ha

import org.json.JSONArray
import org.json.JSONObject

/**
 * The `haInventory` / `haPerform` reply shapes (dashie-home-plugin.json), and their JSON exactly as the fixture writes
 * it: absent optionals OMITTED, never null. `HaPluginContractTest` compares [toJson] output against the fixture's
 * replies, so a renamed or reshaped field here goes red.
 */
object HaReplies {
    data class Area(val areaId: String, val name: String)

    data class Entity(
        val id: String, val entityId: String, val name: String, val areaId: String? = null, val deviceId: String? = null,
        val manufacturer: String? = null, val model: String? = null, val mac: String? = null, val state: String? = null,
        val unit: String? = null, val brightnessPct: Int? = null, val deviceClass: String? = null, val lastChanged: String? = null,
    )

    data class State(val on: Boolean, val brightness: Int? = null, val word: String? = null, val lastChanged: String? = null)

    data class Inventory(val ok: Boolean, val areas: List<Area>, val entities: List<Entity>, val skipped: Int, val reason: String?)

    data class Perform(val ok: Boolean, val state: State?, val reason: String?)

    fun toJson(s: State): JSONObject = JSONObject().put("on", s.on).putIf("brightness", s.brightness).putIf("word", s.word)
        .putIf("lastChanged", s.lastChanged)

    fun toJson(p: Perform): JSONObject = JSONObject().put("ok", p.ok).apply { p.state?.let { put("state", toJson(it)) } }
        .putIf("reason", p.reason)

    fun toJson(e: Entity): JSONObject = JSONObject().put("id", e.id).put("entityId", e.entityId).put("name", e.name)
        .putIf("areaId", e.areaId).putIf("deviceId", e.deviceId).putIf("manufacturer", e.manufacturer).putIf("model", e.model)
        .putIf("mac", e.mac).putIf("state", e.state).putIf("unit", e.unit).putIf("brightnessPct", e.brightnessPct)
        .putIf("deviceClass", e.deviceClass).putIf("lastChanged", e.lastChanged)

    fun toJson(i: Inventory): JSONObject = JSONObject().put("ok", i.ok)
        .put("areas", JSONArray(i.areas.map { JSONObject().put("areaId", it.areaId).put("name", it.name) }))
        .put("entities", JSONArray(i.entities.map(::toJson))).put("skipped", i.skipped).putIf("reason", i.reason)

    /** put only when present: the fixture omits absent optionals. */
    private fun JSONObject.putIf(k: String, v: Any?): JSONObject = if (v == null) this else put(k, v)
}
