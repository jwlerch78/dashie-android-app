package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.kidboot.KidBootPreferences
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync

/**
 * This tablet controlling the household's Home Assistant devices through ITS OWN HA sign-in (T3, HC 10-14).
 *
 * Two gates, both before anything is sent, both refusing loudly:
 *  1. **Connection mode**: an HA connection made from Smart Home (HaLink). A full-HA tablet is not one (HC 11-12).
 *  2. **Same Home Assistant.** A row carries the entity REGISTRY id, random per HA install. The tablet controls a row
 *     only when ITS HA's registry holds that id with the same entity_id. A row from another HA (a test VM, a
 *     neighbor's, a re-installed HA) is never switched by entity_id alone, because the same entity_id there can be a
 *     different device.
 * 🔴 KID TABLETS ARE REFUSED HERE, AT ACTION TIME (U 10-14). John ruled that anyone at a tablet in connection mode may
 * open the garage, so proximity is the only control, and the kid-tablet refusal is the ONE thing between a child and
 * the door. Hiding the Smart Home button (KidTabletGate) is a hidden row, not a gate; this is the gate. It reads the
 * kid-tablet bit the page pushes (persisted by SensorComponentWiring on every push, so a fresh start before the page
 * answers still knows), and a stale "kid" fails safe: refused, never allowed.
 */
object TabletHa {
    private const val TAG = "SmartHomeHA"
    private const val FRESH_MS = 60_000L
    internal const val REGISTRY_MS = 5 * 60_000L

    enum class Refusal(val words: String) {
        KID_TABLET("Smart Home controls aren't available on a kid tablet."),
        NOT_CONNECTION_MODE("This tablet uses its Home Assistant dashboard. To control this from Smart Home, turn the dashboard off and connect in Settings → Smart Home → Connections."),
        NOT_THIS_HA("This device isn't in this tablet's Home Assistant, so the tablet won't control it."),
        NO_HA("Home Assistant isn't connected on this tablet. Connect it in Settings → Smart Home → Connections."),
        /** U 10-14: not in this tablet's pulled household list (nobody chose it, or it was removed meanwhile). */
        NOT_HOUSEHOLD("This device isn't one your household chose. Choose it on your phone."),
    }

    /** The HA calls, swappable in tests. */
    internal var client: HaClient = HaClient(OkHttpHaSocket())
    // Full HA → the dashboard's sign-in; else a Smart Home HA connection (HaLink). HaSource holds the precedence (HC 11-11).
    internal var credentials: (Context) -> Pair<String, String>? = { HaSource.credentials(it) }
    /** Full HA, a link, or neither. Swappable in tests. */
    internal var source: (Context) -> HaSource.Kind = { HaSource.kind(ConnectionPreferences(it), HaLink(it)) }
    /** The household's devices as this tablet last pulled them (never what a caller asserts). */
    internal var household: (Context) -> List<DiscoveredDevice> = { HouseholdSync.cached(it) }
    /** One blocking pull of the household list; true when it was read. Swappable in tests. */
    internal var pullHousehold: (Context) -> Boolean = { HouseholdSync.pullNow(it) }
    /** Is this a kid tablet? The page's pushed bit, persisted (KidBootPreferences). Swappable in tests. */
    internal var isKidTablet: (Context) -> Boolean = { KidBootPreferences(it).isKidTabletDevice }

    @Volatile private var last: HaReplies.Inventory? = null
    @Volatile private var lastAt = 0L

    /** HA as a Smart Home source: a tablet with an HA connection (HaSource; the full-HA toggle is retired, HC 11-12). */
    fun connectionMode(context: Context): Boolean = HaSource.connectionMode(source(context))

    /** Last inventory read, if any (for drawing a page at once; [inventory] refreshes it). */
    fun cached(): HaReplies.Inventory? = last

    // HA's registries (areas, devices, entity registry), kept between reads (HC 11-12, structure E, O-approved): the 10 s
    // widget tick then sends ONE command (get_states), not four. They are re-read when [REGISTRY_MS] old, for another HA
    // address, on [forgetRegistries] (wake, a new or cleared HA connection), and ALWAYS for a tap's same-HA check.
    @Volatile private var regs: HaClient.Registries? = null
    @Volatile private var regsAt = 0L
    @Volatile private var regsBase = ""
    internal var now: () -> Long = System::currentTimeMillis
    private val noCredentials = DropOnce(TAG, "DROP: SMARTHOME_HA_INVENTORY no HA credentials on this tablet")

    /** Tests only: forget every kept read and the clock. */
    internal fun resetForTest() {
        last = null; lastAt = 0L; regs = null; regsAt = 0L; regsBase = ""; now = System::currentTimeMillis
        noCredentials.clear("test reset")
    }

    internal val noCredentialsDrop: DropOnce get() = noCredentials

    /** The next read fetches the registries again. [reason] is logged. */
    fun forgetRegistries(reason: String) {
        if (regs == null) return
        regs = null
        Log.i(TAG, "SMARTHOME_HA_INVENTORY registries forgotten reason=$reason")
    }

    /**
     * Blocking. This tablet's HA inventory, re-read when older than a minute or when [force]. [fullRegistry] = read
     * the registries too even when the kept ones are fresh (a tap's same-HA check: never switched on a stale registry).
     */
    fun inventory(context: Context, force: Boolean = false, fullRegistry: Boolean = false): HaReplies.Inventory {
        last?.takeIf { !force && it.ok && now() - lastAt < FRESH_MS }?.let { return it }
        val (base, token) = credentials(context) ?: return HaReplies.Inventory(false, emptyList(), emptyList(), 0, "ha_signed_out")
            .also { noCredentials.fire() }
        noCredentials.clear("SMARTHOME_HA_INVENTORY credentials present again")
        val keep = regs?.takeIf { !fullRegistry && regsBase == base && now() - regsAt < REGISTRY_MS }
        val (inv, used) = client.inventoryWith(base, token, keep)
        if (used != null && keep == null) { regs = used; regsAt = now(); regsBase = base }
        return inv.also { last = it; lastAt = now() }
    }

    /** The registry entry that proves [d] belongs to this tablet's HA, or null. */
    fun match(d: DiscoveredDevice, inv: HaReplies.Inventory): HaReplies.Entity? {
        val ha = d.ha ?: return null
        return inv.entities.firstOrNull { it.id == d.stableId && it.entityId == ha.entityId }
    }

    /** Why the tablet won't control [d] right now, or null if it may (given a successful [inv]). */
    fun refusal(context: Context, d: DiscoveredDevice, inv: HaReplies.Inventory?): Refusal? = when {
        isKidTablet(context) -> Refusal.KID_TABLET
        d.ha == null || source(context) == HaSource.Kind.NONE -> Refusal.NO_HA
        !connectionMode(context) -> Refusal.NOT_CONNECTION_MODE
        inv != null && inv.ok && match(d, inv) == null -> Refusal.NOT_THIS_HA
        else -> null
    }

    /**
     * Blocking. Both gates first; a refusal sends NOTHING and logs `DROP: SMARTHOME_HA_CONTROL refused=…`. The same-HA
     * check uses a FRESH inventory (forced), so a row is never switched on a stale reading of the registry.
     */
    fun perform(context: Context, d: DiscoveredDevice, action: String, value: Any?): HaReplies.Perform =
        performWith(context, d, action, value, null)

    /**
     * The widget's path (JsBridgeSmartHomeDelegate): it names only an entity_id, as the plugin fixture's `haPerform`
     * does. 🔴 The tablet switches it ONLY if it is a device the HOUSEHOLD chose (this tablet's own pulled list), so
     * the page can never make it switch an arbitrary HA entity (a lock, an alarm) that nobody picked. Then every gate
     * of [perform] applies to that row.
     */
    fun performEntity(context: Context, entityId: String, action: String, value: Any?): HaReplies.Perform {
        var rows = household(context).filter { it.ha?.entityId == entityId }
        if (rows.isEmpty()) {
            // 🔴 Fire 10-14 (HC): nothing on the widget path had ever pulled the list, so a tablet that never opened Smart
            // Home in Settings refused EVERY tap. A miss now pulls once (blocking: this runs on the bridge's worker) and
            // looks again; only a row still absent is refused, as not_household (never not_this_ha, a wrong instruction).
            val pulled = pullHousehold(context)
            rows = household(context).filter { it.ha?.entityId == entityId }
            Log.i(TAG, "SMARTHOME_HOUSEHOLD_PULL reason=perform_miss pulled=$pulled found=${rows.isNotEmpty()} entity=$entityId")
        }
        if (rows.isEmpty()) return refused(entityId, Refusal.NOT_HOUSEHOLD)
        refusal(context, rows.first(), null)?.let { return refused(entityId, it) }
        val inv = inventory(context, force = true, fullRegistry = true)
        val row = rows.firstOrNull { inv.ok && match(it, inv) != null } ?: rows.first()
        return performWith(context, row, action, value, inv)
    }

    private fun performWith(context: Context, d: DiscoveredDevice, action: String, value: Any?, fetched: HaReplies.Inventory?): HaReplies.Perform {
        val entityId = d.ha?.entityId
        refusal(context, d, null)?.let { return refused(entityId, it) }
        val inv = fetched ?: inventory(context, force = true, fullRegistry = true)
        if (!inv.ok) return HaReplies.Perform(false, null, inv.reason)
        refusal(context, d, inv)?.let { return refused(entityId, it) }
        val (base, token) = credentials(context) ?: return HaReplies.Perform(false, null, "ha_signed_out")
        return client.perform(base, token, entityId!!, action, value).also { if (it.ok) lastAt = 0L }
    }

    private fun refused(entityId: String?, r: Refusal): HaReplies.Perform {
        Log.w(TAG, "DROP: SMARTHOME_HA_CONTROL refused=${r.name.lowercase()} entity=$entityId")
        return HaReplies.Perform(false, null, r.name.lowercase())
    }

    /** A wire reason in words, for the page. */
    fun words(reason: String?): String = when (reason) {
        "ha_signed_out" -> "This tablet's Home Assistant sign-in isn't working. Reconnect it in Settings → Smart Home → Connections, or open Home Assistant on the tablet."
        "unreachable" -> "Couldn't reach Home Assistant. Check that the tablet is on your home Wi-Fi."
        "not_controllable" -> "Dashie can't control this kind of device yet."
        "not_connection_mode" -> Refusal.NOT_CONNECTION_MODE.words
        "not_this_ha" -> Refusal.NOT_THIS_HA.words
        "no_ha" -> Refusal.NO_HA.words
        "kid_tablet" -> Refusal.KID_TABLET.words
        "not_household" -> Refusal.NOT_HOUSEHOLD.words
        else -> "Home Assistant didn't confirm that. Try again."
    }
}
