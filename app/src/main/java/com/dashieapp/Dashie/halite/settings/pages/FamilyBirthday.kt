package com.dashieapp.Dashie.halite.settings.pages

import android.app.DatePickerDialog
import android.util.Log
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.wiring.ConnectionSettingsWiring.FamilyEditState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Family → Edit member → **Birthday** (Y, 2026-11-16).
 *
 * ⚖️ John, 2026-11-16: *"It's weird to have it show 'Happy Birthday John Lerch' instead of 'Happy Birthday Dad'"* and
 * *"It should come from the nickname, but the trick is mapping the birthday on the calendar to that user"*; structure
 * approved the same day. The web matcher (`js/data/birthday/birthday-member.js`) treats a calendar birthday that falls
 * on a member's saved `birth_date` as theirs, so this row is the native way to give it that date. The event card offers
 * the same save from the calendar side.
 *
 * The row only edits [FamilyEditState.birthDate]; it is saved with the rest of the form by `saveFamilyMember()`, so
 * Back with unsaved changes behaves exactly as it does for Name and Display Name (the snapshot includes it).
 *
 * Its own file so FamilySettings.kt (already past its size target) gains two call lines, not a dialog.
 */
object FamilyBirthday {
    private const val TAG = "FamilyBirthday"

    /** The row's `navigateTo`. Not a schema sub-screen, so SchemaSettingsFragment hands it to the navigationCallback. */
    const val NAV_TARGET = "ext:family_birthday"

    private val ISO = DateTimeFormatter.ISO_LOCAL_DATE

    /** "Nov 16, 1978", or "Not set". A stored value that does not parse reads as not set, never as a crash. */
    fun display(birthDate: String): String =
        parse(birthDate)?.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())) ?: "Not set"

    fun parse(birthDate: String): LocalDate? =
        try { if (birthDate.isBlank()) null else LocalDate.parse(birthDate.take(10), ISO) } catch (e: Exception) { null }

    /** The row's display value ("Nov 16, 1978" / "Not set"), registered beside the other family edit keys. */
    fun registerKeys(vp: com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider) {
        vp.registerString("family.editBirthdayDisplay", getter = { display(FamilyEditState.birthDate) }, setter = { })
    }

    /** The navigationCallback hook: true when [target] was ours and the picker opened. */
    fun handle(activity: SettingsActivity, target: String): Boolean {
        if (target != NAV_TARGET) return false
        show(activity)
        return true
    }

    private fun show(activity: SettingsActivity) {
        val current = parse(FamilyEditState.birthDate)
        // No birthday yet: open on Jan 1 of 30 years ago, a reasonable place to scroll from for an adult or a kid.
        val start = current ?: LocalDate.now().minusYears(30).withDayOfYear(1)
        val dialog = DatePickerDialog(
            activity,
            { _, y, m, d ->
                FamilyEditState.birthDate = LocalDate.of(y, m + 1, d).format(ISO)
                Log.i(TAG, "birthday set in the form (unsaved until Save)")
                refresh(activity)
            },
            start.year, start.monthValue - 1, start.dayOfMonth
        )
        dialog.datePicker.maxDate = System.currentTimeMillis()
        if (current != null) {
            dialog.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Clear") { _, _ ->
                FamilyEditState.birthDate = ""
                Log.i(TAG, "birthday cleared in the form (unsaved until Save)")
                refresh(activity)
            }
        }
        dialog.show()
    }

    private fun refresh(activity: SettingsActivity) {
        val frag = activity.supportFragmentManager.findFragmentById(R.id.settingsFragmentContainer)
        if (frag is SchemaSettingsFragment) frag.refresh()
        else Log.w(TAG, "DROP: birthday row not repainted — the visible fragment is ${frag?.javaClass?.simpleName}; the value is still set")
    }
}
