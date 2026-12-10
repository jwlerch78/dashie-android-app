package com.dashieapp.Dashie.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `?cmd=startApplication&package=…&returnButton=false` — John, 2026-09-18 (rides with D-083).
 *
 * Public API: once it is in a guide and in people's HA configs it cannot be renamed or have its
 * meaning changed, so the contract is pinned here.
 */
class ReturnButtonParamTest {

    @Test
    fun `absent means shown - every existing caller and every old config is unchanged`() {
        assertEquals(true, AppLaunchBridge.parseReturnButton(null))
    }

    @Test
    fun `false-y values hide it`() {
        listOf("false", "FALSE", "False", "0", "no", "off").forEach {
            assertEquals("'$it'", false, AppLaunchBridge.parseReturnButton(it))
        }
    }

    @Test
    fun `true-y values show it`() {
        listOf("true", "TRUE", "1", "yes", "on").forEach {
            assertEquals("'$it'", true, AppLaunchBridge.parseReturnButton(it))
        }
    }

    @Test
    fun `anything else is rejected, not guessed`() {
        // A typo'd value that silently defaulted to "shown" is exactly the support question
        // nobody can answer from the outside; the handler turns null into a 400 that names it.
        listOf("", "  ", "banana", "flase", "2").forEach {
            assertNull("'$it' must be rejected", AppLaunchBridge.parseReturnButton(it))
        }
    }

    // ── Source pin: the value actually travels from the HTTP handler to openApp ──

    @Test
    fun `the handler parses returnButton and the bridge hands it to openApp`() {
        fun code(path: String) = java.io.File(path).also { assertTrue("missing $path", it.exists()) }
            .readLines().joinToString("\n") { it.substringBefore("//") }
        val handler = code("src/main/java/com/dashieapp/Dashie/api/handlers/ScreenNavApiHandler.kt")
            .substringAfter("fun handleStartApplication(").substringBefore("\n    fun ")
        assertTrue("handler must parse the param", handler.contains("AppLaunchBridge.parseReturnButton(params[\"returnButton\"])"))
        // The exact argument, not just "a second argument": a first version of this pin checked
        // only the prefix and stayed GREEN with the parsed value ignored and `true` hard-coded.
        assertTrue("handler must pass the PARSED value on", handler.contains("callbacks.startApplication(packageName, showReturnButton)"))

        val bridge = code("src/main/java/com/dashieapp/Dashie/api/AppLaunchBridge.kt")
        assertEquals(
            "both openApp calls in the bridge must pass showReturnButton",
            2, Regex("""openApp\([^)]*showReturnButton = showReturnButton""").findAll(bridge).count(),
        )
    }
}
