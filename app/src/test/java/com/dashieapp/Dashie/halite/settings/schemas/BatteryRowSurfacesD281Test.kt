package com.dashieapp.Dashie.halite.settings.schemas

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.settings.permissions.PermissionsCatalog
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * D-281 — Battery Optimization on a device with no battery: HIDDEN on Performance, GREY and
 * UNCOUNTED on Permissions (`0efd10a12`, then upgraded by `fd9236198`).
 *
 * GitHub #21 items 1–2, reporter gohamstergo.
 *
 * ## 🔴 READ THIS BEFORE EDITING: THE PREDICATE MOVED AFTER THE FIX LANDED
 *
 * `0efd10a12` gated both surfaces on **`device.isTv`** and said at the site *"do not upgrade this to
 * hasBattery before K4 settles"* — because `hasBattery` then resolved to the HAL's `EXTRA_PRESENT`,
 * the reading whose honesty was unsettled on the KF2150. **K4 settled on 2026-10-16** (John:
 * *"there is no battery. it's plugged into the wall."*), `BatteryPresence` replaced two deciders
 * that disagreed, and both surfaces were upgraded to it. So this file pins **`device.hasBattery`**,
 * and pins it *against* `device.isTv` with the reason — a reverting edit should have to delete an
 * explanation, not just flip a key.
 *
 * ## What each arm is protecting, and why the SHOWN arm is the load-bearing one
 *
 * A visibility fix is passed vacuously by hiding the row everywhere, so the arm that matters is
 * **present and COUNTED on a device with a battery**. That arm needs the HAL probe to answer, which
 * Robolectric does not do by itself — `BatteryPresenceTest` says so in as many words — so this file
 * forges the sticky `ACTION_BATTERY_CHANGED` and **asserts the forge took effect** before trusting
 * anything that depends on it. Without that assertion a broken forge would simply hide the row and
 * every leg would agree.
 *
 * The two surfaces are DELIBERATELY asymmetric and the legs keep them that way: Performance is a
 * list of ACTIONS, so an inapplicable action is noise ⇒ hidden; Permissions is an INVENTORY, so a
 * row that vanishes reads as "where did it go?" ⇒ present, grey, and dropped from the granted count.
 *
 * ⚠️ **NOT CLAIMED HERE:** that hiding it is *right*. The site carries an open question — `isExempt`
 * is Doze/App-Standby exemption, which governs whether the OS may kill Dashie, so "no battery ⇒
 * irrelevant" is a false inference, and on a mains-powered always-on tablet the exemption is
 * arguably more load-bearing, not less. This file pins the SHIPPED behaviour so that question can be
 * settled deliberately rather than by drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryRowSurfacesD281Test {

    private lateinit var context: Context
    private var originalModel: String? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        originalModel = Build.MODEL
    }

    @After
    fun tearDown() {
        // Build.MODEL is a static on a shared class: restore it so the next test in this JVM does
        // not inherit a batteryless device (the shape trap 291 recorded for PersistentLog).
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", originalModel)
    }

    /** Forge the sticky battery broadcast the HAL probe reads (`BatteryPresence:139`). */
    private fun declareBattery(present: Boolean) {
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PRESENT, present)
        )
    }

    private fun provider() = SettingsSchemaWiring.create(context).valueProvider

    private fun performanceBatteryRow() =
        PerformancePageSchema.create().sections.flatMap { it.items }
            .firstOrNull { it.id == "battery_optimization" }
            ?: error("No battery_optimization row on the Performance page — the subject moved, not a pass")

    private fun permissionRow(id: String) = PermissionsCatalog.rows(context).firstOrNull { it.id == id }

    /** "5 of 7 granted" → 7. The denominator is the count of rows this tablet is said to NEED. */
    private fun neededCount(): Int =
        PermissionsCatalog.summary(context).substringAfterLast(" of ").removeSuffix(" granted").trim().toInt()

    // ── THE PREMISE: which key gates the row, stated so a revert must argue with it ─────────────
    @Test
    fun `the Performance row is gated on device_hasBattery, not device_isTv`() {
        val c = performanceBatteryRow().visibleWhen
        // 📌 The POLARITY is part of the claim, and it inverted when the predicate was upgraded:
        // the row used to be visible when NOT a TV (`IsFalse`), and is now visible when the device
        // HAS a battery (`IsTrue`). Asserting the key alone would pass for either, and the two are
        // not interchangeable — an inverted gate offers the row on exactly the devices D-281 was
        // filed about. (This leg FAILED on its first run and the TEST was wrong, not the code.)
        assertTrue("expected Condition.IsTrue(device.hasBattery), found $c", c is Condition.IsTrue)
        assertEquals(
            "D-281 shipped on device.isTv and was UPGRADED to device.hasBattery on 2026-10-16 once " +
                "K4 settled, which is what lets it also hide the row on a batteryless KF2150 — a " +
                "device isTv could never reach. Reverting to isTv silently un-fixes that device.",
            "device.hasBattery", (c as Condition.IsTrue).key
        )
    }

    /**
     * 🔑 REGISTRATION CONTROL. `getBoolean` on an UNKNOWN key returns **false** silently
     * (`SettingsValueProvider:90`), which is indistinguishable from "this device has no battery" —
     * so a typo in the condition key would hide the row on every device and pass the hidden arm.
     * `setBoolean` is the only honest probe: it throws for an unregistered key.
     */
    @Test
    fun `CONTROL the key the schema names is actually registered in the real provider`() {
        val c = performanceBatteryRow().visibleWhen
        val key = when (c) {
            is Condition.IsTrue -> c.key
            is Condition.IsFalse -> c.key
            else -> error("battery_optimization's gate is no longer a single-key condition: $c")
        }
        provider().setBoolean(key, true) // IllegalArgumentException if nothing registered it
    }

    // ── ARM 1 — THE LOAD-BEARING ONE: a device WITH a battery keeps the row, and counted ────────
    @Test
    fun `with a battery the row is offered on Performance and counted on Permissions`() {
        declareBattery(true)
        val e = ConditionEvaluator(provider())

        assertTrue(
            "CONTROL FIRST: if the forged sticky ACTION_BATTERY_CHANGED did not take effect, " +
                "device.hasBattery is false here and every assertion below would be measuring the " +
                "batteryless arm twice.",
            e.evaluate(Condition.IsTrue("device.hasBattery"))
        )
        assertTrue(
            "the Battery Optimization row must be offered on a device that has a battery",
            e.evaluate(performanceBatteryRow().visibleWhen)
        )

        val row = permissionRow("battery")
        assertNotNull("the Permissions inventory must list the battery row", row)
        assertNotEquals(
            "on a device with a battery the row must NOT be grey/OPTIONAL — it is a permission " +
                "this tablet genuinely wants, so it is either ALLOWED or OFF",
            PermissionsCatalog.State.OPTIONAL, row!!.state
        )
    }

    // ── ARM 2: a batteryless device — hidden on one surface, grey on the other ──────────────────
    @Test
    fun `on a listed batteryless model the row is hidden on Performance`() {
        declareBattery(true) // the HAL says present; the model list must win over it
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "KF2150")
        val e = ConditionEvaluator(provider())

        assertFalse(
            "CONTROL: the model list wins over the probe — that is the whole reason it exists, and " +
                "this arm forges a PRESENT battery so the suppression cannot be coming from the HAL",
            e.evaluate(Condition.IsTrue("device.hasBattery"))
        )
        assertFalse(
            "Performance is a list of ACTIONS and this one cannot apply, so it is hidden outright " +
                "(GitHub #21 item 2)",
            e.evaluate(performanceBatteryRow().visibleWhen)
        )
    }

    @Test
    fun `on a batteryless model the Permissions row stays PRESENT but goes grey and uncounted`() {
        declareBattery(true)
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "KF2150")

        val row = permissionRow("battery")
        assertNotNull(
            "🔴 Permissions must NOT hide it: that page is an INVENTORY, a vanished row reads as " +
                "\"where did it go?\", and the exemption is still reachable by tapping this row " +
                "(PermissionsCatalog maps its intent either way)",
            row
        )
        assertEquals(
            "it must be OPTIONAL (grey) — not OFF, which nags about a problem this device cannot have",
            PermissionsCatalog.State.OPTIONAL, row!!.state
        )
    }

    /**
     * The claim `needed = false` makes that greyness alone cannot prove: the row leaves the
     * denominator of "x of N granted", so the page stops nagging. Measured as a DELTA between the
     * two arms in one test, because the absolute N moves with SDK level and with the other rows.
     */
    @Test
    fun `the grey row also leaves the granted count - measured as a delta, not an absolute`() {
        declareBattery(true)
        val withBattery = neededCount()

        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "KF2150")
        val batteryless = neededCount()

        assertEquals(
            "the battery row must drop out of the needed count on a batteryless device (and ONLY " +
                "that row: a delta of more than 1 means something else changed with it)",
            withBattery - 1, batteryless
        )
    }

    /**
     * 🔴 THE ANTI-VACUITY CONTROL for the hidden arm. Without it, hiding the whole Performance page
     * — or hiding every row whose condition is `IsFalse` of anything — satisfies the arms above.
     */
    @Test
    fun `CONTROL the neighbouring Performance rows survive the batteryless arm`() {
        declareBattery(true)
        ReflectionHelpers.setStaticField(Build::class.java, "MODEL", "KF2150")
        val e = ConditionEvaluator(provider())

        val neighbours = PerformancePageSchema.create().sections.flatMap { it.items }
            .filter { it.id != "battery_optimization" }
        assertTrue("premise: the Performance page has other rows to act as the control", neighbours.size >= 3)
        assertTrue(
            "CONTROL: a batteryless device must still see the rest of the Performance page. If this " +
                "reds, D-281 is hiding the page, not the row.",
            neighbours.count { e.evaluate(it.visibleWhen) } >= 3
        )
    }
}
