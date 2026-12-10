package com.dashieapp.Dashie.halite.auth

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The kiosk mint loop (prod 2026-10-02): a refused kiosk minted a fresh `pending` device code on
 * every HA-token extraction, forever. These legs pin the gate that stops it. The second leg is the
 * one that fails if the gate is a no-op (always-true), which is the shape the bug had.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KioskProvisionGateTest {

    private lateinit var context: Context
    private val box = "http://192.168.1.10:8123"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("dashie_kiosk_provision_gate", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun backoffDoublesFrom15MinAndCapsAtADay() {
        val min = 60_000L
        assertEquals(15 * min, KioskProvisionGate.backoffMs(1))
        assertEquals(30 * min, KioskProvisionGate.backoffMs(2))
        assertEquals(60 * min, KioskProvisionGate.backoffMs(3))
        assertEquals(24 * 60 * min, KioskProvisionGate.backoffMs(8))
        assertEquals(24 * 60 * min, KioskProvisionGate.backoffMs(500))
    }

    @Test
    fun aRefusalBlocksTheNextMint() {
        assertTrue(KioskProvisionGate.mayMint(context, box, "test", force = false))
        KioskProvisionGate.record(context, succeeded = false)
        assertFalse(KioskProvisionGate.mayMint(context, box, "test", force = false))
    }

    @Test
    fun forceBypassesTheBackoff() {
        KioskProvisionGate.mayMint(context, box, "test", force = false)
        KioskProvisionGate.record(context, succeeded = false)
        assertTrue(KioskProvisionGate.mayMint(context, box, "push", force = true))
    }

    @Test
    fun successResetsTheBackoff() {
        KioskProvisionGate.mayMint(context, box, "test", force = false)
        KioskProvisionGate.record(context, succeeded = false)
        KioskProvisionGate.record(context, succeeded = true)
        assertTrue(KioskProvisionGate.mayMint(context, box, "test", force = false))
    }

    @Test
    fun aDifferentBoxStartsClean() {
        KioskProvisionGate.mayMint(context, box, "test", force = false)
        KioskProvisionGate.record(context, succeeded = false)
        assertTrue(KioskProvisionGate.mayMint(context, "http://10.0.0.5:8123", "test", force = false))
    }
}
