package com.dashieapp.Dashie.halite.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The learned-name cap: least recently HEARD goes first, and every eviction is reported (never silent). */
class LearnedNamesTest {

    @Test fun reheard_names_move_to_the_back_and_the_least_recent_is_evicted_and_reported() {
        val names = LearnedNames(max = 2)
        assertNull(names.hear("Ink@IAM-T1-01", "inkbird"))
        assertNull(names.hear("GVH5075_AB", "govee_ble"))
        assertNull(names.hear("Ink@IAM-T1-01", "inkbird"))          // heard again: now the most recent
        assertEquals("GVH5075_AB" to "govee_ble", names.hear("tps-2", "inkbird"))
        assertEquals(setOf("Ink@IAM-T1-01", "tps-2"), names.keys)
    }

    @Test fun under_the_cap_nothing_is_evicted_and_order_survives_a_round_trip() {
        val names = LearnedNames(max = 3, initial = linkedMapOf("a" to "x", "b" to "y"))
        assertNull(names.hear("c", "z"))
        assertEquals(listOf("a", "b", "c"), names.snapshot().keys.toList())
        assertEquals("a" to "x", LearnedNames(3, names.snapshot()).hear("d", "w"))
    }
}
