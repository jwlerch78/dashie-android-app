package com.dashieapp.Dashie.halite.sidebar.dialogs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the lock screen tells a person who forgot the PIN (KS, items D + sibling, John 2026-10-11/12): name the real
 * recovery (the long press a parent was told about at setup), and never an API path, which was untrue on standard
 * Dashie and is not how a parent gets back in.
 */
class LockDialogsCopyTest {

    private val leaks = listOf("/api", "cmd=", "unlockkiosk", ":2323", "via api")

    @Test
    fun `no-recovery-email text names no unlock API`() {
        val text = LockDialogs.noRecoveryEmailMessage("Dashie").lowercase()
        for (leak in leaks) assertFalse("Forgot PIN text leaks '$leak': $text", text.contains(leak))
    }

    @Test
    fun `no-recovery-email text names the long press on THIS edition's logo`() {
        assertTrue(LockDialogs.noRecoveryEmailMessage("Dashie").contains("long press on the Dashie logo in the pop-up menu (5 seconds)"))
        assertTrue(LockDialogs.noRecoveryEmailMessage("Chickadee").contains("the Chickadee logo"))
    }

    @Test
    fun `setup and forgot name the recovery with the same words`() {
        val phrase = LockDialogs.longPressRecovery("Dashie")
        assertTrue(LockDialogs.noRecoveryEmailMessage("Dashie").contains(phrase))
    }

    @Test
    fun `lock settings dialog makes no API claim`() {
        val xml = File("src/main/res/layout/dialog_lock_settings.xml").readText().lowercase()
        for (leak in leaks) assertFalse("dialog_lock_settings.xml leaks '$leak'", xml.contains(leak))
    }
}
