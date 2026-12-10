package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.halite.kidboot.KidsBrowserPick.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-512 (b). The candidate list is the vc474 Fire chooser on 10-25 (uiautomator read the LABELS; the packages are the
 * flavors' applicationIds, and Silk/Fully Kiosk's ids are assumed, not read off the device).
 * Mutations: drop the namespace filter -> the Fire leg reds (a Dashie app is offered); ignore the default -> the default
 * leg reds; drop `org.getchickadee.` -> the namespace leg reds.
 * FLOOR: the order only. NOT proof the delegate calls it, nor that <queries> lets PackageManager see the browsers (device).
 */
class KidsBrowserPickTest {
    private val fire = listOf(
        "com.dashieapp.Dashie.kids.staging", "com.dashieapp.Dashie.staging", "com.dashieapp.Dashie.kids",
        "com.amazon.cloud9", "com.dashieapp.Dashie.local", "de.ozerov.fully",
    )

    @Test fun `the measured Fire - two real browsers, no default - a chooser of the two, none of ours`() {
        assertEquals(Pick.Chooser(listOf("com.amazon.cloud9", "de.ozerov.fully")), KidsBrowserPick.pick(fire, "android"))
    }

    @Test fun `the system default wins when it is not ours`() {
        assertEquals(Pick.Package("com.amazon.cloud9"), KidsBrowserPick.pick(fire, "com.amazon.cloud9"))
    }

    @Test fun `a default that is ours is ignored - Dashie is never the browser`() {
        assertEquals(Pick.Package("com.amazon.cloud9"),
            KidsBrowserPick.pick(listOf("com.dashieapp.Dashie.kids", "com.amazon.cloud9"), "com.dashieapp.Dashie.kids"))
    }

    @Test fun `one real browser opens directly - the reviewer's likely device`() {
        assertEquals(Pick.Package("com.android.chrome"),
            KidsBrowserPick.pick(listOf("com.dashieapp.Dashie.kids", "com.android.chrome"), "android"))
    }

    @Test fun `only our apps can open it - nothing, never ours`() {
        assertEquals(Pick.None, KidsBrowserPick.pick(listOf("com.dashieapp.Dashie", "org.getchickadee.chickadee"), null))
        assertEquals(Pick.None, KidsBrowserPick.pick(emptyList(), null))
    }

    @Test fun `ours is a namespace - the family dashboard's bare package and Chickadee count, look-alikes do not`() {
        assertTrue(KidsBrowserPick.isOurs("com.dashieapp.Dashie"))
        assertTrue(KidsBrowserPick.isOurs("com.dashieapp.Dashie.sideload"))
        assertTrue(KidsBrowserPick.isOurs("org.getchickadee.chickadee.dev"))
        assertFalse(KidsBrowserPick.isOurs("com.dashieappx.browser"))
        assertFalse(KidsBrowserPick.isOurs("com.amazon.cloud9"))
    }
}
