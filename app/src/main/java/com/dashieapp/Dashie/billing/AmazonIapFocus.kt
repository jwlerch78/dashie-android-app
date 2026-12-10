package com.dashieapp.Dashie.billing

/**
 * Which control should hold focus in the Amazon purchase dialog after an enablement change.
 *
 * WHY THIS EXISTS (2026-09-03, N s5). The dialog disables both term buttons on a refusal —
 * and on a refusal the customer has just PRESSED one of them, so the disabled view is the
 * focused view. Android clears focus from a view that can no longer take it, and a dialog
 * with no focused child is a dialog a REMOTE CANNOT OPERATE: the next D-pad press has
 * nowhere to go. That is the same class as the defect Amazon rejected us for — a control a
 * reviewer could not reach — arriving dynamically instead of statically. And the refusal
 * path is reviewer-reachable: amendment ①a (an account already billed through Stripe)
 * returns exactly `Refused`.
 *
 * Pure and framework-free on purpose, following the shape A used for the same defect class
 * one commit earlier (CcDpadZones + CcDpadZonesTest): the DECISION is unit-testable on the
 * JVM, and the View code left in the dialog is only "apply what this returned".
 *
 * 🔴 What this does NOT claim: that focus lands correctly on a real remote. That is a
 * device observation (standing rule 3) and it belongs to the Fire TV sitting, exactly as
 * the original D-pad diagnosis did.
 */
object AmazonIapFocus {

    enum class Target { MONTHLY, ANNUAL, RESTORE, CANCEL, NONE }

    /**
     * @param monthlyEnabled/annualEnabled the two purchase terms, enabled independently.
     * @param restoreEnabled restore-purchases; enabled except while a call is in flight.
     * @param cancelEnabled  the dismiss control. In the shipped dialog this is ALWAYS true,
     *                       which is what makes [Target.NONE] unreachable in practice —
     *                       pinned by a test rather than left as an assumption.
     */
    data class Controls(
        val monthlyEnabled: Boolean,
        val annualEnabled: Boolean,
        val restoreEnabled: Boolean,
        val cancelEnabled: Boolean,
    )

    /**
     * @param focused what holds focus right now, or null if nothing does.
     * @return the control that should hold focus. Equal to [focused] when that control can
     *         still take it — a remote user should not have focus yanked out from under
     *         them by an unrelated state change.
     */
    fun rescue(controls: Controls, focused: Target?): Target {
        if (focused != null && focused != Target.NONE && controls.isEnabled(focused)) return focused

        // A buyer's dialog should land on something they can BUY with, so the terms come
        // first; Cancel is the floor, never the preference.
        return when {
            controls.monthlyEnabled -> Target.MONTHLY
            controls.annualEnabled -> Target.ANNUAL
            controls.restoreEnabled -> Target.RESTORE
            controls.cancelEnabled -> Target.CANCEL
            else -> Target.NONE
        }
    }

    private fun Controls.isEnabled(t: Target): Boolean = when (t) {
        Target.MONTHLY -> monthlyEnabled
        Target.ANNUAL -> annualEnabled
        Target.RESTORE -> restoreEnabled
        Target.CANCEL -> cancelEnabled
        Target.NONE -> false
    }
}
