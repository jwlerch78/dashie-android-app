package com.dashieapp.Dashie.halite.settings.pages.family

import android.util.Log
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibility
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibilityRequests
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarPerms
import com.dashieapp.Dashie.halite.kidcalendar.KidPermissionsClient
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearance
import com.dashieapp.Dashie.halite.settings.pages.calendar.loadCalendarDataFromJs
import com.dashieapp.Dashie.halite.settings.pages.calendar.wireCalendarBridgeCallbacks
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.KidCalendarPageSchema

/**
 * N9 piece 8: the native parent screen for one child's calendar picks. Reached from Family → the child → "Calendar on
 * kid tablets" (Settings itself sits behind the household PIN on a kid tablet). Each switch saves at once; a failed or
 * refused save puts the switch BACK and says so (U's review rule: a failed write never leaves the new state showing).
 * KIDCAL3 (KS 2026-11-18): one inline Choice per calendar (KidCalendarPageSchema); in Dashie Kids the page wears
 * SettingsAppearance.KIDS_CARD, the Parents page's navy look. The family app keeps DEFAULT. "Only <kid>'s" never sends
 * 'tagged' (KidCalendarPerms.withMode deletes the entry, it is the default), so today's server takes every save.
 */
private object KidCalendarSession {
    var memberId: String? = null
    var perms: KidCalendarPerms? = null
    /** JS's answer for this kid (D-683, row 284); null = not loaded or unavailable = today's rule. */
    var eligibility: KidCalendarEligibility? = null
    var status: String? = null
    var saving = false
}

private const val TAG = "KidCalendarSettings"

internal fun SettingsActivity.showKidCalendarScreen(memberId: String) {
    val member = familyMembers.find { it.id == memberId }
    if (member == null || member.relationship != "child") {
        // The page guards itself, not only the row that leads here.
        Log.w(TAG, "DROP: KIDCAL calendar screen refused for $memberId (${member?.relationship ?: "unknown member"}) - children only")
        return
    }
    KidCalendarSession.memberId = memberId
    KidCalendarSession.perms = null
    KidCalendarSession.eligibility = null
    KidCalendarSession.status = "Loading…"
    KidCalendarSession.saving = false

    if (calendarAccounts.isEmpty()) {
        wireCalendarBridgeCallbacks()
        loadCalendarDataFromJs()
    }

    val vp = schemaContext.valueProvider
    vp.registerBoolean(KidCalendarPageSchema.KEY_PAGE, getter = { KidCalendarSession.perms?.page ?: true },
        setter = { on -> KidCalendarSession.perms?.let { applyKidCalendarChange(it.copy(page = on)) } })

    KidCalendarEligibilityRequests.load(memberId) { elig ->
        if (KidCalendarSession.memberId != memberId) return@load
        KidCalendarSession.eligibility = elig
        refreshKidCalendarScreen()
    }

    KidPermissionsClient.get(memberId) { result ->
        if (KidCalendarSession.memberId != memberId) return@get
        result.onSuccess {
            KidCalendarSession.perms = it
            KidCalendarSession.status = null
            Log.i(TAG, "KIDCAL: parent screen loaded kid=$memberId defaulted=${it.defaulted} hidden=${it.hidden.size}")
        }.onFailure {
            KidCalendarSession.status = "Couldn't load ${member.displayName}'s calendar settings. Check the connection and try again."
        }
        refreshKidCalendarScreen()
    }

    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            val cals = calendarAccounts.flatMap { it.calendars }.filter { it.isActive }
            val current = familyMembers.find { it.id == memberId } ?: member
            // Keys for the calendars on screen now (registerString replaces, so a re-render is safe).
            val elig = KidCalendarSession.eligibility
            cals.forEach { cal ->
                val own = KidCalendarPageSchema.isOwn(cal.prefixedId, current, elig)
                val taggable = elig?.taggableOf(cal.prefixedId) ?: true
                vp.registerString(KidCalendarPageSchema.keyMode(cal.prefixedId),
                    getter = { KidCalendarSession.perms?.modeOf(cal.prefixedId, own, taggable) ?: KidCalendarPerms.defaultFor(own) },
                    setter = { mode -> KidCalendarSession.perms?.let { applyKidCalendarChange(it.withMode(cal.prefixedId, mode, own, taggable)) } })
            }
            KidCalendarPageSchema.create(
                member = current,
                calendars = cals, perms = KidCalendarSession.perms, status = KidCalendarSession.status, eligibility = elig,
            )
        },
        valueProvider = vp,
        callbackRegistry = schemaContext.callbackRegistry,
        appearance = if (KidsSurfaceGate.enabled()) SettingsAppearance.KIDS_CARD else SettingsAppearance.DEFAULT,
    )
    showFragment(fragment, "kid_calendar")
}

/** Show the change now, save it, and put it back if the server does not take it. */
private fun SettingsActivity.applyKidCalendarChange(next: KidCalendarPerms) {
    val memberId = KidCalendarSession.memberId ?: return
    val before = KidCalendarSession.perms ?: return
    if (next == before) return
    KidCalendarSession.perms = next
    KidCalendarSession.saving = true
    refreshKidCalendarScreen()
    KidPermissionsClient.saveCalendar(memberId, next) { result ->
        if (KidCalendarSession.memberId != memberId) return@saveCalendar
        KidCalendarSession.saving = false
        result.onSuccess { KidCalendarSession.perms = it }.onFailure {
            KidCalendarSession.perms = before
            runOnUiThread {
                android.widget.Toast.makeText(this, "Couldn't save. Nothing changed - try again.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        refreshKidCalendarScreen()
    }
}

private fun SettingsActivity.refreshKidCalendarScreen() {
    runOnUiThread {
        supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().forEach { it.refresh() }
    }
}
