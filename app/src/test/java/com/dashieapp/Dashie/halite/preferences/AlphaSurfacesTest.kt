package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G1 — [AlphaSurfaces.sports], the one decision behind every native Sports / Event Theme doorway
 * (release gate, O -3d 2026-09-14). Plain JVM, like [FeatureVisibilityAlphaGateTest].
 */
class AlphaSurfacesTest {

    @Test fun `alpha opens the Sports surfaces`() {
        assertTrue(AlphaSurfaces.sports(FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA))
    }

    @Test fun `🔴 unsynced cold boot - an empty access level keeps them closed`() {
        assertFalse("unknown ⇒ hidden", AlphaSurfaces.sports(""))
    }

    @Test fun `🔴 the default beta cohort does not see Sports`() {
        assertFalse(AlphaSurfaces.sports(FeatureVisibilityPreferences.ACCESS_LEVEL_BETA))
    }

    @Test fun `🔴 standard does not see Sports`() {
        assertFalse(AlphaSurfaces.sports(FeatureVisibilityPreferences.ACCESS_LEVEL_STANDARD))
    }

    @Test fun `🔴 an unrecognised access level does not see Sports`() {
        assertFalse(AlphaSurfaces.sports("superuser"))
    }

    // Kid lock (John 10-15: "move to a beta account feature"; cohort "Beta + alpha accounts").
    @Test fun `kid lock - beta and alpha get it (family app)`() {
        com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.enabled = { false }
        try {
            assertTrue(AlphaSurfaces.kidLock("beta"))
            assertTrue(AlphaSurfaces.kidLock("alpha"))
        } finally { com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.resetForTest() }
    }

    // First release (John 11-19: "Don't allow locking dashie"): KidsFirstRelease.KID_LOCK. Mutation: drop the gate => red.
    @Test fun `🔴 kid lock - Dashie Kids first release refuses it, even for beta and alpha`() {
        com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.enabled = { true }
        try {
            assertFalse(AlphaSurfaces.kidLock("beta"))
            assertFalse(AlphaSurfaces.kidLock("alpha"))
        } finally { com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.resetForTest() }
    }

    @Test fun `🔴 kid lock - standard, unsynced and unknown do not`() {
        assertFalse(AlphaSurfaces.kidLock("standard"))
        assertFalse(AlphaSurfaces.kidLock(""))
        assertFalse(AlphaSurfaces.kidLock("gamma"))
    }
}
