package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibility
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibilityRequests
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarPerms
import com.dashieapp.Dashie.halite.kidcalendar.KidPermissionsClient
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearance
import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.pages.calendar.loadCalendarDataFromJs
import com.dashieapp.Dashie.halite.settings.pages.calendar.wireCalendarBridgeCallbacks
import com.dashieapp.Dashie.halite.settings.pages.family.showKidCalendarScreen
import com.dashieapp.Dashie.halite.settings.pages.loadFamilyMembersFromJs
import com.dashieapp.Dashie.halite.settings.pages.wireFamilyBridgeCallbacks
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schemas.KidCalendarPageSchema
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Dashie Kids' Parents page → Calendars (KIDCAL3 piece 8, KS 2026-11-18; mock-up XKBuSCyvqyxU1gvQBZqk7x v11, John: "the
 * tile and kid pickers look good"). Choose a kid, then their calendar screen (KidCalendarSettings, the family app's own
 * Family → a child → Calendar page, in the KIDS_CARD look). With one child already known, the picker is skipped.
 *
 * 🔴 It LOADS its own data: in the family app the Family page has filled familyMembers / calendarAccounts before a child's
 * calendar screen can open; in Dashie Kids nothing has (showKidCalendarScreen DROPs an unknown member). Both loads go
 * through the dashboard WebView's services (familyService, calendarService); whether they answer inside the Kids WebView
 * is the device read KS-STRUCTURE-KIDCAL3.md names, NOT yet taken. Their own DROP lines say so if they do not.
 */
private const val TAG = "KidsCalendarPicker"
const val KIDS_CALENDAR_PICKER_ID = "kids_calendars"
private const val TARGET_PREFIX = "ext:kids_calendar_kid:"

private object PickerSession {
    val perms = mutableMapOf<String, KidCalendarPerms>()
    /** JS's eligibility per kid (D-683, row 284); a kid missing here = today's rule. */
    val eligibility = mutableMapOf<String, KidCalendarEligibility>()
}

internal fun SettingsActivity.showKidsCalendarPicker() {
    val kids = familyMembers.filter { it.relationship == "child" }
    if (calendarAccounts.isEmpty()) { wireCalendarBridgeCallbacks(); loadCalendarDataFromJs() }
    if (kids.size == 1) {
        PersistentLog.info(TAG, "KIDCAL3: one child - straight to ${kids[0].id}'s calendar")
        showKidCalendarScreen(kids[0].id)
        return
    }
    if (familyMembers.isEmpty()) { wireFamilyBridgeCallbacks(); loadFamilyMembersFromJs() }
    PickerSession.perms.clear()
    PickerSession.eligibility.clear()
    val asked = mutableSetOf<String>()
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            val children = familyMembers.filter { it.relationship == "child" }
            children.filter { asked.add(it.id) }.forEach { kid ->
                KidCalendarEligibilityRequests.load(kid.id) { e ->
                    e?.let { PickerSession.eligibility[kid.id] = it }
                    runOnUiThread { supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().forEach { f -> f.refresh() } }
                }
                KidPermissionsClient.get(kid.id) { r ->
                    r.onSuccess { PickerSession.perms[kid.id] = it }
                    runOnUiThread { supportFragmentManager.fragments.filterIsInstance<SchemaSettingsFragment>().forEach { f -> f.refresh() } }
                }
            }
            val cals = calendarAccounts.flatMap { it.calendars }.filter { it.isActive }
            PersistentLog.info(TAG, "KIDCAL3: picker kids=${children.size} calendars=${cals.size} loaded=${!familyLoading}")
            KidsCalendarPickerSchema.create(children, cals, PickerSession.perms, loading = familyLoading && children.isEmpty(), eligibility = PickerSession.eligibility)
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        appearance = SettingsAppearance.KIDS_CARD,
        navigationCallback = { target ->
            if (target.startsWith(TARGET_PREFIX)) { showKidCalendarScreen(target.removePrefix(TARGET_PREFIX)); true } else false
        },
    )
    showFragment(fragment, KIDS_CALENDAR_PICKER_ID)
}

/** The picker's rows. Pure, so the chip wording is tested without a device. */
internal object KidsCalendarPickerSchema {

    fun create(kids: List<FamilyMember>, calendars: List<CalendarInfo>, perms: Map<String, KidCalendarPerms>, loading: Boolean,
               eligibility: Map<String, KidCalendarEligibility> = emptyMap()): SettingsPageSchema {
        val items: List<SchemaItem> = when {
            loading -> listOf(SchemaItem.Info(id = "kidscal_loading", label = "Loading…"))
            kids.isEmpty() -> listOf(SchemaItem.Info(id = "kidscal_none", label = "No kids in this family yet. Add them in Family on your phone."))
            else -> kids.map { kid ->
                SchemaItem.Navigation(
                    id = "kidscal_kid_${kid.id}", label = kid.displayName, navigateTo = "$TARGET_PREFIX${kid.id}",
                    sublabel = perms[kid.id]?.let { chip(it, kid, calendars, eligibility[kid.id]) },
                )
            }
        }
        return SettingsPageSchema(
            id = KIDS_CALENDAR_PICKER_ID, title = "Calendars",
            sections = listOf(SettingsSection(
                header = "Choose a kid",
                footer = "The same choices as Family › a kid › Calendar on your phone. A change here shows there too.",
                items = items,
            )),
        )
    }

    /**
     * What the kid sees, in plain words (John 11-19: "10 only Winston's" was "a little confusing" - it counted every
     * calendar left on its default; he chose "say what he sees"). The default is said once, then only what a parent
     * changed: "Calendar page off" · "Winston's events only" · "Winston's events · 2 in full · 1 hidden" · and "All shown"
     * / "1 hidden" when no calendar is on Only-<kid>. The SAME words as the web's picksSummaryOf
     * (js/shared/kid-tablet/kid-calendar-picks-controller.js). Counts the calendars on screen, not the map.
     */
    fun chip(p: KidCalendarPerms, kid: FamilyMember, calendars: List<CalendarInfo>, eligibility: KidCalendarEligibility? = null): String? {
        if (!p.page) return "Calendar page off"
        if (calendars.isEmpty()) return null
        // `free` = no "Only <kid>'s" choice (own, or untaggable: D-683), whose default is show - the web's own split
        // (picksSummaryOf: free = !offersTagged(own, taggable)).
        val rows = calendars.map {
            val own = KidCalendarPageSchema.isOwn(it.prefixedId, kid, eligibility)
            val taggable = eligibility?.taggableOf(it.prefixedId) ?: true
            (own || !taggable) to p.modeOf(it.prefixedId, own, taggable)
        }
        val hidden = rows.count { it.second == KidCalendarPerms.HIDE }
        val tagged = rows.count { it.second == KidCalendarPerms.TAGGED }
        val full = rows.count { !it.first && it.second == KidCalendarPerms.SHOW }   // a taggable calendar in full = a change
        if (tagged == 0) return if (hidden > 0) "$hidden hidden" else "All shown"
        val name = kid.displayName
        if (full == 0 && hidden == 0) return "$name's events only"
        return listOfNotNull("$name's events", full.takeIf { it > 0 }?.let { "$it in full" },
            hidden.takeIf { it > 0 }?.let { "$it hidden" }).joinToString(" · ")
    }
}
