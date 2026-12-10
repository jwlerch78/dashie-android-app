package com.dashieapp.Dashie.halite.settings.schema

import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SchemaItemMapper] (KS 11-21): extracted from SchemaSettingsFragment, it takes three things the fragment used to
 * reach for itself. One leg per input, each one able to fail (O's condition on the extraction):
 *  - valueProvider: a row shows the STORED value, not its schema default;
 *  - conditionEvaluator: a hidden row or section is not drawn;
 *  - isEnabled: a row's enabled state follows its enabledWhen.
 *
 * FLOOR: these prove the mapper. They do NOT prove that SchemaSettingsFragment builds it from ITS OWN valueProvider
 * and conditionEvaluator (that wiring is one line, `SchemaItemMapper(valueProvider, conditionEvaluator) { context }`),
 * nor how the adapter draws an item.
 */
class SchemaItemMapperTest {

    private class Fake(val b: MutableMap<String, Boolean> = mutableMapOf()) : SettingsValueProvider {
        override fun getBoolean(key: String) = b[key] ?: false
        override fun getString(key: String): String? = null
        override fun getInt(key: String) = 0
        override fun setBoolean(key: String, value: Boolean) { b[key] = value }
        override fun setString(key: String, value: String) {}
        override fun setInt(key: String, value: Int) {}
    }

    private fun mapper(p: Fake) = SchemaItemMapper(p, ConditionEvaluator(p)) { null }

    private fun toggle(id: String, visibleWhen: Condition? = null, enabledWhen: Condition? = null, default: Boolean = false) =
        SchemaItem.Toggle(id = id, label = id, settingKey = "key_$id", defaultValue = default,
            visibleWhen = visibleWhen, enabledWhen = enabledWhen)

    private fun rows(p: Fake, vararg sections: SettingsSection) =
        mapper(p).buildItemList(sections.toList()).filterIsInstance<SettingsItem.Toggle>()

    // Mutation: the Toggle reads its schema default instead of valueProvider => red.
    @Test
    fun `valueProvider - a toggle shows the stored value, not its default`() {
        val p = Fake(mutableMapOf("key_a" to true, "key_b" to false))
        val shown = rows(p, SettingsSection(items = listOf(toggle("a", default = false), toggle("b", default = true))))
        assertEquals(listOf("a" to true, "b" to false), shown.map { it.id to it.isChecked })
    }

    // Mutation: buildItemList skips the item or section visibleWhen check => red.
    @Test
    fun `conditionEvaluator - a hidden row or section is not drawn, and a visible one is`() {
        val p = Fake(mutableMapOf("show" to false))
        val sections = arrayOf(
            SettingsSection(items = listOf(toggle("always"), toggle("gated", visibleWhen = Condition.IsTrue("show")))),
            SettingsSection(items = listOf(toggle("inHidden")), visibleWhen = Condition.IsTrue("show")),
        )
        assertEquals(listOf("always"), rows(p, *sections).map { it.id })
        p.b["show"] = true
        assertEquals("CONTROL: shown when the condition holds", listOf("always", "gated", "inHidden"), rows(p, *sections).map { it.id })
    }

    // Mutation: mapSchemaItem is handed `true` instead of the evaluated enabledWhen => red.
    @Test
    fun `isEnabled - a row's enabled state follows enabledWhen`() {
        val p = Fake(mutableMapOf("en" to false))
        val section = SettingsSection(items = listOf(toggle("x", enabledWhen = Condition.IsTrue("en")), toggle("free")))
        val off = rows(p, section).associate { it.id to it.isEnabled }
        assertFalse("disabled while enabledWhen is false", off.getValue("x"))
        assertTrue("CONTROL: a row with no enabledWhen is enabled", off.getValue("free"))
        p.b["en"] = true
        assertTrue("enabled once it holds", rows(p, section).first { it.id == "x" }.isEnabled)
    }
}
