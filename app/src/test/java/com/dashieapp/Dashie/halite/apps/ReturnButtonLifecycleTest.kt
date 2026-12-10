package com.dashieapp.Dashie.halite.apps

import androidx.lifecycle.Lifecycle.Event
import com.dashieapp.Dashie.halite.apps.ReturnButtonLifecycle.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Board D-083: the "return to Dashie" button was never hidden by anything but its own tap, so
 * every other way back (the API's toForeground, a dashboard button, Home, Recents, the launched
 * app closing) left it floating over Dashie.
 */
class ReturnButtonLifecycleTest {

    /** Feed a sequence of events from a freshly shown button; return the actions taken. */
    private fun run(vararg events: Event, showing: Boolean = true): List<Action> {
        var armed = false
        return events.map { e ->
            val step = ReturnButtonLifecycle.onEvent(e, armed, showing)
            armed = step.armed
            step.action
        }
    }

    @Test
    fun `coming back to Dashie by ANY route hides the button`() {
        // The whole defect: launched app in front (Dashie stopped), then Dashie resumes.
        assertEquals(listOf(Action.NONE, Action.NONE, Action.HIDE), run(Event.ON_PAUSE, Event.ON_STOP, Event.ON_RESUME))
    }

    @Test
    fun `a resume WITHOUT a stop first does not hide it`() {
        // A brief dialog or permission prompt over Dashie pauses and resumes it without the
        // launched app ever having come to the front. Hiding here would take the button away
        // before the user has even seen the other app.
        assertEquals(listOf(Action.NONE, Action.NONE), run(Event.ON_PAUSE, Event.ON_RESUME))
    }

    @Test
    fun `it hides once, not on every later resume`() {
        val actions = run(Event.ON_STOP, Event.ON_RESUME, Event.ON_PAUSE, Event.ON_RESUME)
        assertEquals(1, actions.count { it == Action.HIDE })
    }

    @Test
    fun `no button showing - nothing to hide, and a stop does not arm`() {
        assertEquals(listOf(Action.NONE, Action.NONE), run(Event.ON_STOP, Event.ON_RESUME, showing = false))
    }

    @Test
    fun `the activity being destroyed removes the button`() {
        // Activity re-creation otherwise orphans the overlay: the old controller owned it and
        // the new one does not know it exists, so nothing could ever take it down.
        assertEquals(Action.DESTROY, run(Event.ON_DESTROY).single())
        assertEquals(Action.DESTROY, run(Event.ON_DESTROY, showing = false).single())
    }

    // ── Source pin: AppLaunchController actually applies the rule ──────────────
    //
    // ⚠️ Every leg above passes while the button stays on screen if nothing feeds lifecycle
    // events into the rule. Pins the CALLS, in code (comments stripped), not the symbol names.

    @Test
    fun `AppLaunchController observes the host lifecycle and applies the rule`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/apps/AppLaunchController.kt")
        assertTrue("expected to find ${src.absolutePath}", src.exists())
        val code = src.readLines().joinToString("\n") { it.substringBefore("//") }
        assertTrue("must register a lifecycle observer on the host (D-083)", code.contains("lifecycle.addObserver("))
        assertTrue("must route events through ReturnButtonLifecycle.onEvent( (D-083)", code.contains("ReturnButtonLifecycle.onEvent("))
        assertTrue("must be able to hide the button", code.contains("returnButton?.hide()"))
        assertTrue("must be able to destroy the button", code.contains("returnButton?.destroy()"))
    }
}
