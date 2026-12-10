package com.dashieapp.Dashie.halite.settings.fragments

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.ha.HaReplies
import com.dashieapp.Dashie.halite.smarthome.ha.TabletHa

/**
 * The Control section of a Home Assistant device's page on the tablet (T3). Every state drawn is one HA reported
 * (inventory, or the read-back after an action); nothing flips optimistically. While an action is in flight its
 * controls are disabled, and a refusal or failure is shown in words under them.
 *
 * Lights, switches and fans: On, plus Brightness for lights. Garage doors and gates (covers): Open / Close, and Stop
 * while moving; John 10-14: anyone at a tablet in connection mode may use them. Everything else shows HA's state only.
 */
class SmartHomeHaControls(private val refresh: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var inv: HaReplies.Inventory? = TabletHa.cached()
    private var state: HaReplies.State? = null
    private var raw: HaReplies.Entity? = null
    private var note: String? = null
    private var busy = false
    private var loading = false

    fun handles(id: String) = id.startsWith(PREFIX)

    /** Re-read this tablet's HA (off the main thread), then redraw. */
    fun load(context: Context, d: DiscoveredDevice) {
        if (loading) return
        loading = true
        val app = context.applicationContext
        Thread {
            val i = TabletHa.inventory(app)
            main.post { loading = false; inv = i; adopt(d); refresh() }
        }.apply { name = "smarthome-ha-read" }.start()
    }

    private fun adopt(d: DiscoveredDevice) {
        val i = inv ?: return
        raw = if (i.ok) TabletHa.match(d, i) else null
        state = raw?.let(::stateOf)
    }

    fun items(context: Context, d: DiscoveredDevice): List<SettingsItem> = buildList {
        add(SettingsItem.SectionHeader("${PREFIX}header", "Control"))
        if (state == null && inv != null) adopt(d)
        val i = inv
        val refusal = TabletHa.refusal(context, d, i)
        val e = raw
        val s = state
        when {
            refusal != null -> add(SettingsItem.Info("${PREFIX}refused", refusal.words))
            i == null -> add(SettingsItem.Info("${PREFIX}loading", "Checking Home Assistant…"))
            !i.ok -> add(SettingsItem.Info("${PREFIX}failed", TabletHa.words(i.reason)))
            e == null || s == null -> add(SettingsItem.Info("${PREFIX}missing", TabletHa.Refusal.NOT_THIS_HA.words))
            e.state == "unavailable" || e.state == "unknown" ->
                add(SettingsItem.Info("${PREFIX}offline", "Home Assistant can't reach this device right now."))
            else -> controls(d, e, s)
        }
        note?.let { add(SettingsItem.Info("${PREFIX}note", it)) }
    }

    private fun MutableList<SettingsItem>.controls(d: DiscoveredDevice, e: HaReplies.Entity, s: HaReplies.State) {
        when (d.haDomain ?: e.entityId.substringBefore('.')) {
            "light", "switch", "fan" -> {
                add(SettingsItem.Toggle(ON, "On", s.on, isEnabled = !busy))
                if (d.haDomain == "light" || e.entityId.startsWith("light."))
                    add(SettingsItem.Slider(BRIGHTNESS, "Brightness", s.brightness ?: if (s.on) 100 else 1, 1, 100, unit = "%", isEnabled = !busy && s.on))
            }
            "cover" -> {
                val word = s.word ?: "unknown"
                add(SettingsItem.ValueDisplay("${PREFIX}door", "Door", word.replaceFirstChar { it.uppercase() }))
                val moving = word == "opening" || word == "closing"
                if (word != "open" && word != "opening") add(SettingsItem.Action(OPEN, "Open", isEnabled = !busy))
                if (word != "closed" && word != "closing") add(SettingsItem.Action(CLOSE, "Close", isEnabled = !busy))
                if (moving) add(SettingsItem.Action(STOP, "Stop", isEnabled = !busy))
            }
            else -> add(SettingsItem.ValueDisplay("${PREFIX}state", "State", listOfNotNull(e.state, e.unit).joinToString(" ")))
        }
    }

    fun onToggle(context: Context, d: DiscoveredDevice, on: Boolean) = act(context, d, "relay", on)
    fun onSlider(context: Context, d: DiscoveredDevice, pct: Int) = act(context, d, "brightness", pct)
    fun onAction(context: Context, d: DiscoveredDevice, id: String) = act(context, d, when (id) {
        OPEN -> "cover_open"; CLOSE -> "cover_close"; else -> "cover_stop"
    }, null)

    private fun act(context: Context, d: DiscoveredDevice, action: String, value: Any?) {
        if (busy) return
        busy = true; note = null; refresh()
        val app = context.applicationContext
        Thread {
            val r = TabletHa.perform(app, d, action, value)
            main.post {
                busy = false
                if (r.ok && r.state != null) { state = r.state; note = null } else note = TabletHa.words(r.reason)
                refresh()
            }
        }.apply { name = "smarthome-ha-perform" }.start()
    }

    companion object {
        private const val PREFIX = "ha_ctl:"
        const val ON = "${PREFIX}on"
        const val BRIGHTNESS = "${PREFIX}brightness"
        const val OPEN = "${PREFIX}open"
        const val CLOSE = "${PREFIX}close"
        const val STOP = "${PREFIX}stop"

        /** An inventory entity's state in the reply shape (HaClient.entityState's rules, from the joined entity). */
        fun stateOf(e: HaReplies.Entity): HaReplies.State =
            if (e.entityId.startsWith("cover.")) HaReplies.State(e.state in setOf("open", "opening", "closing"), null, e.state, e.lastChanged)
            else HaReplies.State(e.state == "on", e.brightnessPct)
    }
}
