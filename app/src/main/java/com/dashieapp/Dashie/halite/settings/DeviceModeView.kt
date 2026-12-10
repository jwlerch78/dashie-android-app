package com.dashieapp.Dashie.halite.settings

import org.json.JSONObject

/**
 * The device-mode payload from `window.dashieDeviceMode.read()`, and the two questions the
 * native Account row asks of it. Parsing only — no I/O, no Android types — so the decisions
 * are testable without a device (JS_KOTLIN_CONTRACTS row 99).
 *
 * 🔴 **Kotlin writes nothing here.** `display.kidsMode` and `display.kidsModeSelection` have a
 * single writer in JS (`setDeviceMode()`), and both keys are deliberately DUMP_EXEMPT with no
 * Kotlin counterpart. A Kotlin pref would be a second writer for a value whose synchronous
 * boot read must have one source of truth. This class holds a snapshot for rendering; the
 * choice goes back out through the same global.
 */
data class DeviceModeView(
    /** May this device be a kid tablet? Answered by JS (`canBeKidTablet`) and never
     *  re-decided here — a native row that disagrees with the web is worse than none. */
    val eligible: Boolean,
    val deviceType: String?,
    val mode: String,
    val selection: String,
    val kids: List<Kid>
) {
    data class Kid(val id: String, val name: String)

    val isKidTablet: Boolean get() = mode == MODE_KID_TABLET

    /** The row's right-hand summary. */
    fun summary(): String = when {
        !isKidTablet -> "Family dashboard"
        selection == SELECTION_ALL -> "Kid tablet · all kids"
        else -> {
            val named = kids.firstOrNull { it.id == selection }?.name
            // A pinned kid who is no longer in the family still reads as a kid tablet: the
            // device IS one, and claiming "family dashboard" would misdescribe what boots.
            if (named.isNullOrBlank()) "Kid tablet" else "Kid tablet · $named"
        }
    }

    companion object {
        const val MODE_FAMILY_DASHBOARD = "family_dashboard"
        const val MODE_KID_TABLET = "kid_tablet"
        const val SELECTION_ALL = "all"

        /**
         * The state used when JS could not be reached at all — an old webapp without the
         * global, or a WebView that is not ready.
         *
         * ⚠️ `eligible = false`, so the row renders as unavailable rather than as a working
         * control whose taps do nothing. The shortcut a future change will reach for here is
         * to let Kotlin write the pref instead; that is the second writer U's spec §5
         * forbids, and it would silently invalidate two gates. Degrade, never fall back.
         */
        val UNAVAILABLE = DeviceModeView(
            eligible = false,
            deviceType = null,
            mode = MODE_FAMILY_DASHBOARD,
            selection = SELECTION_ALL,
            kids = emptyList()
        )

        /**
         * Parse one `read()` payload. Anything malformed answers [UNAVAILABLE] rather than a
         * half-built view — a row rendered from a payload we could not read would be a
         * control making claims about a device state nobody established.
         */
        fun parse(json: String?): DeviceModeView {
            if (json.isNullOrBlank()) return UNAVAILABLE
            return try {
                val o = JSONObject(json)
                val kidsArray = o.optJSONArray("kids")
                val kids = buildList {
                    for (i in 0 until (kidsArray?.length() ?: 0)) {
                        val k = kidsArray!!.optJSONObject(i) ?: continue
                        val id = k.optString("id")
                        if (id.isNotBlank()) add(Kid(id, k.optString("name")))
                    }
                }
                val mode = o.optString("mode").ifBlank { MODE_FAMILY_DASHBOARD }
                DeviceModeView(
                    eligible = o.optBoolean("eligible", false),
                    deviceType = o.optString("deviceType").ifBlank { null },
                    // An unrecognised mode reads as family dashboard: it is the unrestricted
                    // state, and guessing "kid tablet" from a value we do not understand
                    // would restrict a device on the strength of a parse failure.
                    mode = if (mode == MODE_KID_TABLET) MODE_KID_TABLET else MODE_FAMILY_DASHBOARD,
                    selection = o.optString("selection").ifBlank { SELECTION_ALL },
                    kids = kids
                )
            } catch (e: Exception) {
                UNAVAILABLE
            }
        }
    }
}
