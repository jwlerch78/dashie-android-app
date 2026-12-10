package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SettingsValueProvider
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Show HA Dashboard (HC 11-13, John: "add a toggle under Display in the Dashboard config section that says: Show HA
 * Dashboard. It goes above the hide sidebar, etc. and hides those 4 items when it's turned off. This option only shows
 * when we're in full dashie mode. In kiosk mode this toggle is on and hidden").
 * Through the REAL ConditionEvaluator, so a wrong condition shape (or Condition.Not evaluated backwards) reds here.
 * ⚠️ The schema only: that the page drops the HA button is the JS half (rotationViewIds) and the device proof.
 */
class ShowHaDashboardSchemaTest {
    private class Values(val b: Map<String, Boolean>) : SettingsValueProvider {
        override fun getBoolean(key: String) = b[key] ?: false
        override fun getString(key: String): String? = null
        override fun getInt(key: String) = 0
        override fun setBoolean(key: String, value: Boolean) {}
        override fun setString(key: String, value: String) {}
        override fun setInt(key: String, value: Int) {}
    }

    private val full = mapOf("account.isLinked" to true)          // linked, not ha-only, not a shared voice kiosk
    private val kiosk = mapOf("account.isLinked" to false)

    private fun visible(values: Map<String, Boolean>): List<String> {
        val ev = ConditionEvaluator(Values(values))
        val display = HomeAssistantPageSchema.create().sections.first { it.header == "Display" }
        return display.items.filter { ev.evaluate(it.visibleWhen) }.map { it.id }
    }

    private val four = listOf("hide_sidebar", "hide_tabs", "hide_search", "hide_assistant")

    @Test fun `full mode, on - the toggle FIRST, then the four`() =
        assertEquals(listOf("show_ha_dashboard") + four, visible(full + ("connection.showHaDashboard" to true)))

    @Test fun `🔴 full mode, off - only the toggle`() =
        assertEquals(listOf("show_ha_dashboard"), visible(full + ("connection.showHaDashboard" to false)))

    @Test fun `🔴 kiosk - no toggle, and the four show even with the pref off`() =
        assertEquals(four, visible(kiosk + ("connection.showHaDashboard" to false)))

    @Test fun `an ha-only account is not full mode - no toggle`() =
        assertEquals(four, visible(full + ("subscription.isHaOnly" to true)))
}
