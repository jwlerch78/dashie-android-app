package com.dashieapp.Dashie.halite.bluetooth

/**
 * The learned exact names (Smart Home P9): name → HA domain, least recently heard FIRST.
 *
 * A name is a wildcard-matched device's only screen-off route (BleLearnedFilters), so the cap never drops one quietly:
 * [hear] returns the evicted entry for the caller to log as a DROP (O, 10-04: LRU without that would re-silence the
 * cap failure). No time-based expiry: a device can only be (re-)learned with the screen on.
 */
class LearnedNames(private val max: Int, initial: Map<String, String> = emptyMap()) {

    private val names = LinkedHashMap<String, String>(initial)

    val size: Int get() = names.size
    val keys: Set<String> get() = names.keys.toSet()
    fun snapshot(): LinkedHashMap<String, String> = LinkedHashMap(names)

    /** Record [name] as heard now. Returns the evicted (name, domain) if the cap forced one out, else null. */
    fun hear(name: String, domain: String): Pair<String, String>? {
        if (names.remove(name) != null) { names[name] = domain; return null }   // move to the back
        var evicted: Pair<String, String>? = null
        if (names.size >= max) {
            val first = names.entries.first()
            evicted = first.key to first.value
            names.remove(first.key)
        }
        names[name] = domain
        return evicted
    }

    fun isNew(name: String): Boolean = name !in names
}
