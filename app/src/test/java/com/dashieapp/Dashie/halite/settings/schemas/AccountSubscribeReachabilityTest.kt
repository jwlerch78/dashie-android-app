package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsValueProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 180 part 2 (2026-09-06) — **a signed-in customer who is not paying must always have a
 * way to buy**, and on a kiosk-display device that used to be false.
 *
 * ## The defect, found on a real tablet rather than by reading
 *
 * John dismissed the trial-expired modal with "Not now" and there was no other way to
 * subscribe anywhere in the app, and no plan or trial shown. `AccountBillingSections`
 * hid its whole section on `haOnlyDisplay` / `forceKioskMode` — and that section held the
 * Subscribe row as well as the plan readout. On Amazon that modal is the ONLY purchase
 * surface, so "Not now" was a dead end: the vc175/vc195 shape that was rejected twice.
 *
 * ## Why this test evaluates conditions instead of asserting on construction
 *
 * `AccountPageEditionTest` deliberately asserts on CONSTRUCTION, because its property is
 * "these rows must not exist in an account-free edition". This property is the opposite
 * kind: the row exists in every build, and what was wrong was **whether it can ever
 * render**. Asserting it is in the list would have passed throughout the defect — the row
 * was always in the schema, behind a section gate that could not be satisfied. Gating a
 * route is not delivering the feature behind it.
 *
 * So this drives the PRODUCTION [ConditionEvaluator] over the PRODUCTION schema with a fake
 * value provider, one device shape at a time. Nothing here re-implements the condition
 * logic; a paraphrase of the rule could agree with itself while the app disagreed.
 */
class AccountSubscribeReachabilityTest {

    /** Every key defaults to false, so a shape only has what it is given. */
    private class FakeValues(private val values: Map<String, Boolean>) : SettingsValueProvider {
        override fun getBoolean(key: String) = values[key] ?: false
        override fun getString(key: String): String? = null
        override fun getInt(key: String) = 0
        override fun setBoolean(key: String, value: Boolean) {}
        override fun setString(key: String, value: String) {}
        override fun setInt(key: String, value: Int) {}
    }

    /** Is a Subscribe row REACHABLE — section visible AND row visible — for this shape? */
    private fun subscribeReachable(vararg trueKeys: String): Boolean {
        val eval = ConditionEvaluator(FakeValues(trueKeys.associateWith { true }))
        return AccountPageSchema.create().sections.any { section ->
            eval.evaluate(section.visibleWhen) &&
                section.items.any { (it as? SchemaItem.Navigation)?.navigateTo == "ext:subscribe" && eval.evaluate(it.visibleWhen) }
        }
    }

    /** How many Subscribe rows render at once — a duplicate would be a visible defect. */
    private fun subscribeRowsRendered(vararg trueKeys: String): Int {
        val eval = ConditionEvaluator(FakeValues(trueKeys.associateWith { true }))
        return AccountPageSchema.create().sections.filter { eval.evaluate(it.visibleWhen) }
            .sumOf { section ->
                section.items.count { (it as? SchemaItem.Navigation)?.navigateTo == "ext:subscribe" && eval.evaluate(it.visibleWhen) }
            }
    }

    /** Does any VISIBLE section render a header with no visible items? */
    private fun bareHeaders(vararg trueKeys: String): List<String> {
        val eval = ConditionEvaluator(FakeValues(trueKeys.associateWith { true }))
        return AccountPageSchema.create().sections
            .filter { eval.evaluate(it.visibleWhen) && it.header != null }
            .filter { section -> section.items.none { eval.evaluate(it.visibleWhen) } }
            .mapNotNull { it.header }
    }

    // ── The shapes. `isPaidSubscriber` false is the unpaid customer in every case. ──

    @Test
    fun `HA-only customer can reach Subscribe`() {
        assertTrue(
            "THE DEFECT. An ha_only customer is a Dashie customer whose subscription lapsed, " +
                "and on Amazon the trial-expired modal is the ONLY other purchase surface — so " +
                "with this unreachable, 'Not now' is a dead end and there is no way to buy.",
            subscribeReachable("account.isLinked", "account.haOnlyDisplay")
        )
    }

    @Test
    fun `forced-kiosk customer can reach Subscribe`() {
        assertTrue(
            "forceKioskMode is a display choice, not an edition — the account still pays.",
            subscribeReachable("account.isLinked", "account.forceKioskMode")
        )
    }

    @Test
    fun `ordinary unpaid dashboard device can reach Subscribe`() {
        assertTrue(
            "the pre-existing path must not regress",
            subscribeReachable("account.isLinked")
        )
    }

    @Test
    fun `a paying subscriber is not offered Subscribe`() {
        assertFalse(
            "isPaidSubscriber hides the row by design — offering it would be wrong, and this " +
                "is the negative control that stops the test passing by always answering yes",
            subscribeReachable("account.isLinked", "subscription.isPaidSubscriber")
        )
    }

    @Test
    fun `a signed-out device is not offered Subscribe`() {
        assertFalse(
            "nothing to subscribe with — no account",
            subscribeReachable()
        )
    }

    @Test
    fun `a paying kiosk is not offered Subscribe`() {
        assertFalse(
            "the case the two sections must BOTH decline",
            subscribeReachable(
                "account.isLinked", "account.haOnlyDisplay", "subscription.isPaidSubscriber"
            )
        )
    }

    // ── The two structural hazards of doing this with a second section ──────────────

    @Test
    fun `Subscribe never renders twice`() {
        // The fix adds a second section holding the same action. Its gate requires kiosk
        // display and the original forbids it, so they are mutually exclusive — but that is
        // a claim about two conditions, and this is the assertion that they really are.
        for (shape in listOf(
            arrayOf("account.isLinked"),
            arrayOf("account.isLinked", "account.haOnlyDisplay"),
            arrayOf("account.isLinked", "account.forceKioskMode"),
            arrayOf("account.isLinked", "account.haOnlyDisplay", "account.forceKioskMode")
        )) {
            assertEquals(
                "two Subscribe rows would render for shape ${shape.toList()}",
                1, subscribeRowsRendered(*shape)
            )
        }
    }

    @Test
    fun `no shape renders a bare section header`() {
        // 🔴 SchemaSettingsFragment adds a section's header BEFORE filtering its items and
        // never drops an empty section, so a section whose items are all hidden leaves a
        // naked "Dashie Plan" on screen. That is exactly what the simpler fix — one section,
        // broadened, with the readout gated per-item — would have done on every PAID kiosk.
        for (shape in listOf(
            arrayOf<String>(),
            arrayOf("account.isLinked"),
            arrayOf("account.isLinked", "subscription.isPaidSubscriber"),
            arrayOf("account.isLinked", "account.haOnlyDisplay"),
            arrayOf("account.isLinked", "account.haOnlyDisplay", "subscription.isPaidSubscriber"),
            arrayOf("account.isLinked", "account.forceKioskMode"),
            arrayOf("account.isLinked", "account.forceKioskMode", "subscription.isPaidSubscriber")
        )) {
            assertEquals(
                "bare header(s) for shape ${shape.toList()}",
                emptyList<String>(), bareHeaders(*shape)
            )
        }
    }

    @Test
    fun `the stale plan readout stays off kiosk devices`() {
        // The other half of the split, and the reason this is not a plain ungate: a kiosk's
        // subscription state is its own stale or never-fetched copy, so "Plan: ..." there can
        // name the WRONG plan. The ACTION moved; the CLAIM did not.
        val eval = ConditionEvaluator(FakeValues(
            mapOf("account.isLinked" to true, "account.haOnlyDisplay" to true)
        ))
        val planVisible = AccountPageSchema.create().sections.any { section ->
            eval.evaluate(section.visibleWhen) &&
                section.items.any { it.id == "subscription_plan" && eval.evaluate(it.visibleWhen) }
        }
        assertFalse("the plan readout must stay behind the kiosk gate", planVisible)
    }
}
