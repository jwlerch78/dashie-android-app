package com.dashieapp.Dashie.halite.apps

import androidx.lifecycle.Lifecycle

/**
 * When the "return to Dashie" button comes down — decided from Dashie's OWN lifecycle, so it
 * does not matter which route brought the user back.
 *
 * ## Why (board D-083)
 *
 * [AppLaunchController] showed a `FloatingReturnButton` on every launch and had no path that
 * ever hid it; only the button's own tap did. So the API's `?cmd=toForeground`, a dashboard
 * "back" button (which is that command), Home, Recents and the launched app simply closing all
 * left it floating over Dashie. Fixing it per return route would be five fixes that the next
 * route misses; Dashie coming back to the front is the one thing they all share.
 *
 * ## The rule
 *
 * - `ON_STOP` with a button showing **arms** the hide: Dashie has been fully covered, i.e. the
 *   launched app really came to the front.
 * - The next `ON_RESUME` while armed **hides** it — the user is back, by whatever route.
 * - A resume that was NOT preceded by a stop hides nothing. A dialog or permission prompt over
 *   Dashie pauses and resumes it without the other app ever appearing; hiding there would take
 *   the button away before the user has seen the app it is for.
 * - `ON_DESTROY` **destroys** it. Activity re-creation otherwise orphans the overlay: the old
 *   controller owned it and nothing in the new one knows it exists.
 *
 * ⚠️ Known limit: a launched app shown in split-screen or a freeform window may never STOP
 * Dashie, so the button stays until tapped — exactly today's behaviour, not a regression.
 */
object ReturnButtonLifecycle {
    enum class Action { NONE, HIDE, DESTROY }

    /** [armed] carries forward to the next event; [action] is what to do now. */
    data class Step(val armed: Boolean, val action: Action)

    fun onEvent(event: Lifecycle.Event, armed: Boolean, showing: Boolean): Step = when (event) {
        Lifecycle.Event.ON_DESTROY -> Step(armed = false, action = Action.DESTROY)
        Lifecycle.Event.ON_STOP -> Step(armed = showing, action = Action.NONE)
        Lifecycle.Event.ON_RESUME ->
            if (armed && showing) Step(armed = false, action = Action.HIDE)
            else Step(armed = armed, action = Action.NONE)
        else -> Step(armed = armed, action = Action.NONE)
    }
}
