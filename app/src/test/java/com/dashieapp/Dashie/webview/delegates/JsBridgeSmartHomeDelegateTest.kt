package com.dashieapp.Dashie.webview.delegates

import com.dashieapp.Dashie.webview.delegates.JsBridgeSmartHomeDelegate.Companion.OFF
import com.dashieapp.Dashie.webview.delegates.JsBridgeSmartHomeDelegate.Companion.OWN_BUTTON
import com.dashieapp.Dashie.webview.delegates.JsBridgeSmartHomeDelegate.Companion.mode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where the Smart Home widget shows (John 10-14), every row of the table. The cohort is AlphaSurfaces' (beta or
 * alpha); "turned on" is the HA toggle on an HA tablet and Enable Smart Home on a tablet without HA. Pre-sync ("")
 * and the standard cohort are off whatever the switches say.
 */
class JsBridgeSmartHomeDelegateTest {
    private data class Row(val level: String, val ha: Boolean, val enabled: Boolean, val want: String, val kid: Boolean = false)

    /** HC 11-13 (John: "let's not hide Smart Home"): an HA tablet gets its OWN button too, beside HA's. Never REPLACE_HA. */
    @Test fun every_combination_lands_where_john_said() {
        val rows = listOf(
            Row("beta", ha = true, enabled = true, want = OWN_BUTTON),   // beside the HA button, never replacing it
            Row("alpha", ha = true, enabled = true, want = OWN_BUTTON),
            Row("beta", ha = true, enabled = false, want = OFF),         // HA tablet, Enable Smart Home off
            Row("beta", ha = false, enabled = true, want = OWN_BUTTON),
            Row("alpha", ha = false, enabled = true, want = OWN_BUTTON),
            Row("beta", ha = false, enabled = false, want = OFF),     // "only if it's turned on"
            Row("standard", ha = false, enabled = true, want = OFF),
            Row("", ha = false, enabled = true, want = OFF),          // pre-sync fails closed
            Row("beta", ha = false, enabled = true, want = OFF, kid = true),   // kid tablets: off (U 10-14)
        )
        for (r in rows) assertEquals(r.toString(), r.want, mode(r.level, r.ha, r.enabled, r.kid))
    }

    /** REPLACE_HA stays in the vocabulary: an OLDER APK can still report it, and the page still handles it. */
    @Test fun the_mode_vocabulary_is_exactly_three_values() {
        assertEquals(listOf("replace_ha", "own_button", "off"), JsBridgeSmartHomeDelegate.MODES)
    }
}
