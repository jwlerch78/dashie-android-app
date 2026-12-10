package com.dashieapp.Dashie.halite.settings.pages.display

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView

/**
 * The Holiday themes page's two dialogs (A, John 11-16): one holiday (on/off and its dates), and one overlap (which
 * of the two shows). Every write goes through [HolidayThemesState.call]; [onDone] re-renders from the state it returns.
 * Values are only ever chosen from pickers here, so what reaches the bridge is a known id, a boolean or MM-DD.
 */
object HolidayThemesDialogs {

    private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val DAYS_IN = intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    private fun Activity.dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** A month + day pair of wheels, starting at `mmdd` ("12-01"). */
    private class DateWheels(activity: Activity, mmdd: String?) {
        val month = NumberPicker(activity).apply { minValue = 1; maxValue = 12; displayedValues = MONTHS; wrapSelectorWheel = true }
        val day = NumberPicker(activity).apply { minValue = 1; maxValue = 31; wrapSelectorWheel = true }
        init {
            val (m, d) = (mmdd ?: "01-01").split("-").map { it.toIntOrNull() ?: 1 }.let { it[0] to it.getOrElse(1) { 1 } }
            month.value = m.coerceIn(1, 12)
            day.maxValue = DAYS_IN[month.value - 1]
            day.value = d.coerceIn(1, day.maxValue)
            month.setOnValueChangedListener { _, _, nm -> day.maxValue = DAYS_IN[nm - 1] }
        }
        fun value() = "%02d-%02d".format(month.value, day.value)
    }

    fun showHoliday(activity: Activity, row: HolidayRow, onDone: () -> Unit) {
        val start = DateWheels(activity, row.startMmDd)
        val end = DateWheels(activity, row.endMmDd)
        val toggle = Switch(activity).apply { text = "Show this holiday's theme"; isChecked = row.on; textSize = 16f }
        val pad = activity.dp(20)
        fun labelled(title: String, w: DateWheels) = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply { text = title; textSize = 16f; minWidth = activity.dp(72) })
            addView(w.month); addView(w.day)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0)
            addView(toggle)
            addView(labelled("Starts", start)); addView(labelled("Ends", end))
            addView(TextView(activity).apply {
                text = listOfNotNull(row.defaultRule?.let { "Default: $it" }, "Its theme is coming soon.".takeIf { !row.themeReady }).joinToString("\n")
                textSize = 14f; setPadding(0, pad / 2, 0, 0)
            })
        }
        val builder = AlertDialog.Builder(activity).setTitle(row.name).setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Done") { _, _ ->
                val dates = start.value() to end.value()
                val datesChanged = dates != (row.startMmDd to row.endMmDd)
                val onChanged = toggle.isChecked != row.on
                val q = HolidayThemesState::q
                when {
                    onChanged && datesChanged -> HolidayThemesState.call("setOn(${q(row.id)}, ${toggle.isChecked})") {
                        HolidayThemesState.call("setDates(${q(row.id)}, ${q(dates.first)}, ${q(dates.second)})") { onDone() }
                    }
                    onChanged -> HolidayThemesState.call("setOn(${q(row.id)}, ${toggle.isChecked})") { onDone() }
                    datesChanged -> HolidayThemesState.call("setDates(${q(row.id)}, ${q(dates.first)}, ${q(dates.second)})") { onDone() }
                }
            }
        if (row.edited) builder.setNeutralButton("Reset dates") { _, _ ->
            HolidayThemesState.call("resetDates(${HolidayThemesState.q(row.id)})") { onDone() }
        }
        builder.show()
    }

    fun showOverlap(activity: Activity, o: HolidayOverlap, onDone: () -> Unit) {
        val pad = activity.dp(20)
        val group = RadioGroup(activity)
        listOf(o.a to o.aName, o.b to o.bName).forEachIndexed { i, (id, name) ->
            group.addView(RadioButton(activity).apply {
                this.id = i + 1
                text = if (id == o.defaultWinner) "$name (default)" else name
                textSize = 16f
                isChecked = id == o.winner
            })
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0)
            addView(TextView(activity).apply { text = "${o.from} – ${o.to}. When these overlap, show:"; textSize = 15f })
            addView(group)
            if (o.mainDaysKept.isNotEmpty()) addView(TextView(activity).apply {
                text = "${o.mainDaysKept.joinToString(" and ")} always show ${o.keptFor}."; textSize = 14f; setPadding(0, pad / 2, 0, 0)
            })
        }
        AlertDialog.Builder(activity).setTitle("${o.aName} and ${o.bName}").setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Done") { _, _ ->
                val pick = if (group.checkedRadioButtonId == 2) o.b else o.a
                if (pick == o.winner) return@setPositiveButton
                val q = HolidayThemesState::q
                HolidayThemesState.call("setWinner(${q(o.a)}, ${q(o.b)}, ${q(pick)})") { onDone() }
            }
            .show()
    }
}
