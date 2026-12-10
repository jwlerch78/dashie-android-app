package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibility
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarPerms
import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * One child's calendar picks: Family → a child → "Calendar on kid tablets" in the family app, and the Kids Parents page's
 * Calendars tile in Dashie Kids. N9 piece 8 (KS 2026-10-12) made it; KIDCAL3 (KS 2026-11-18, mock-up
 * XKBuSCyvqyxU1gvQBZqk7x v11, approved by John) gives each calendar ONE inline choice (SchemaItem.Choice):
 *   Shown / Only <kid>'s / Hidden, and the kid's OWN calendars Shown / Hidden ("just shown / hidden for the kid's own
 *   calendar"). "Also in Mine" is gone with Mine / Everyone ("No Mine/everyone switch for now").
 *
 * Copy rule: "stay off <kid>'s calendar", never "private" - this is a display filter on a tablet that runs on the
 * household owner's account (O 10-12; voice is out of this cut).
 */
object KidCalendarPageSchema {

    const val KEY_PAGE = "kidcal.page"
    fun keyMode(prefixedId: String) = "kidcal.mode.$prefixedId"

    fun create(
        member: FamilyMember,
        calendars: List<CalendarInfo>,
        perms: KidCalendarPerms?,
        status: String?,
        eligibility: KidCalendarEligibility? = null,
    ): SettingsPageSchema {
        val name = member.displayName
        val sections = mutableListOf<SettingsSection>()
        if (status != null) sections += SettingsSection(items = listOf(SchemaItem.Info(id = "kidcal_status", label = status)))
        if (perms != null) {
            sections += SettingsSection(
                header = "On kid tablets",
                items = listOf(SchemaItem.Toggle(
                    id = "kidcal_page", label = "Calendar page", settingKey = KEY_PAGE, defaultValue = true,
                    sublabel = if (perms.page) "A Calendar tile on $name's My stuff" else "No Calendar tile",
                )),
            )
            if (perms.page) {
                sections += SettingsSection(
                    header = "Calendars",
                    footer = "Only $name's: just the events $name is tagged on. Hidden: nothing, even if $name is tagged.",
                    items = if (calendars.isEmpty()) listOf(SchemaItem.Info(id = "kidcal_none", label = "Loading calendars…"))
                    else calendars.map { cal -> calendarRow(cal, member, eligibility) },
                )
            }
        }
        return SettingsPageSchema(id = "kid_calendar", title = "$name's calendar", sections = sections)
    }

    /** A kid's own calendar: JS's answer when there is one (row 284), else [FamilyMember.assignedCalendars]. */
    fun isOwn(prefixedId: String, member: FamilyMember, eligibility: KidCalendarEligibility?): Boolean =
        eligibility?.isOwn(prefixedId) ?: (prefixedId in member.assignedCalendars)

    /**
     * One calendar's choice. Its own calendars, and calendars whose events cannot carry a kid tag (a read-only feed such as
     * a pro sports team; D-683, John 11-23: "Let's make read-only accounts shown by default"), offer no "Only <kid>'s".
     * Both facts come from [eligibility] (JS's answer, contracts row 284). With none, today's rule:
     * own = [FamilyMember.assignedCalendars], every calendar taggable.
     */
    internal fun calendarRow(cal: CalendarInfo, member: FamilyMember, eligibility: KidCalendarEligibility? = null): SchemaItem.Choice {
        val name = member.displayName
        val own = isOwn(cal.prefixedId, member, eligibility)
        val taggable = eligibility?.taggableOf(cal.prefixedId) ?: true
        val options = buildList {
            add(SchemaPickerOption(KidCalendarPerms.SHOW, "Shown"))
            if (!own && taggable) add(SchemaPickerOption(KidCalendarPerms.TAGGED, "Only $name's"))
            add(SchemaPickerOption(KidCalendarPerms.HIDE, "Hidden"))
        }
        return SchemaItem.Choice(
            id = "kidcal_cal_${cal.prefixedId}", label = cal.summary, settingKey = keyMode(cal.prefixedId),
            options = options, sublabel = if (own) "$name's own calendar" else null,
        )
    }
}
