package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.SubScreenSchema
import com.dashieapp.Dashie.halite.settings.util.AccountDisplay

/**
 * Schema definition for the Family settings page.
 *
 * Dynamic schema — the member list is loaded from Supabase via the JS bridge.
 * Each member appears as a Navigation item. The schema is rebuilt on each
 * data refresh via the schemaProvider lambda pattern (same as VideoFeedsPageSchema).
 *
 * Sections:
 * 1. Family Info — family name, zip code (SharedPreferences-backed)
 * 2. Family Members — dynamic member list + Add Member action (JS bridge-backed)
 */
object FamilyPageSchema {

    /**
     * @param members Family members loaded from Supabase via JS bridge
     * @param isLoading Whether members are still being loaded
     * @param usedColors Colors already assigned to members (for color picker exclusion)
     */
    fun create(
        members: List<FamilyMember> = emptyList(),
        isLoading: Boolean = false
    ) = SettingsPageSchema(
        id = "family",
        title = "Family",
        sections = listOf(
            familyInfoSection(),
            membersSection(members, isLoading)
        ),
        subScreens = mapOf(
            "family-add-role" to rolePickerSubScreen("family"),
            "family-edit-role" to rolePickerSubScreen("family"),
            "family-add-color" to colorPickerSubScreen(members, null),
            "family-edit-color" to colorPickerSubScreen(members, null)
        )
    )

    // ── Section 1: Family Info ──────────────────────────────────────

    private fun familyInfoSection() = SettingsSection(
        header = "Family Settings",
        items = listOf(
            SchemaItem.Navigation(
                id = "family_name",
                label = "Family Name",
                navigateTo = "ext:edit_family_name",
                displayValueKey = "family.familyNameDisplay"
            ),
            SchemaItem.Navigation(
                id = "family_zip",
                label = "Zip Code",
                navigateTo = "ext:edit_family_zip",
                displayValueKey = "family.zipCodeDisplay"
            ),
            // The origin for drive time + "leave by" on the sports event cards (John, 2026-09-19).
            // Deliberately HERE and not on the Locations page: that whole page is behind the gps
            // feature gate and `locations.trackingEnabled`, and a household that will never turn on
            // location tracking still wants to know when to leave for a game.
            SchemaItem.Navigation(
                id = "family_home_address",
                label = "Home Address",
                navigateTo = "ext:edit_home_address",
                displayValueKey = "family.homeAddressDisplay"
            )
        )
    )

    // ── Section 2: Family Members ───────────────────────────────────

    private fun membersSection(members: List<FamilyMember>, isLoading: Boolean): SettingsSection {
        val memberItems: List<SchemaItem> = when {
            isLoading -> listOf(
                SchemaItem.Info(
                    id = "members_loading",
                    label = "Loading family members..."
                )
            )
            members.isEmpty() -> listOf(
                SchemaItem.Info(
                    id = "members_empty",
                    label = "No family members yet. Add your first member below."
                )
            )
            else -> members.map { member ->
                SchemaItem.Navigation(
                    id = "member_${member.id}",
                    label = member.shortName,
                    sublabel = member.roleLabel,
                    navigateTo = "ext:edit_member:${member.id}",
                    colorDot = member.assignedColor,
                    avatarUrl = member.bestAvatarUrl
                )
            }
        }

        val addItem = SchemaItem.Action(
            id = "add_member",
            label = "+ Add Family Member",
            action = "addFamilyMember"
        )

        return SettingsSection(
            header = "Family Members",
            items = memberItems + addItem
        )
    }

    // ── Sub-screens ─────────────────────────────────────────────────

    fun rolePickerSubScreen(parent: String) = SubScreenSchema(
        title = "Role",
        parent = parent,
        sections = listOf(
            SettingsSection(
                footer = "Parents can manage settings and other family members. Children and guests have limited access.",
                items = listOf(
                    SchemaItem.Picker(
                        id = "role_picker",
                        label = "Role",
                        settingKey = "family.editMemberRole",
                        options = listOf(
                            SchemaPickerOption("parent", "Parent"),
                            SchemaPickerOption("child", "Child"),
                            SchemaPickerOption("guest", "Guest")
                        )
                    )
                )
            )
        )
    )

    /**
     * Which LAYOUT this person is shown. John, 2026-09-20, via O: "give the user the choice to
     * choose standard or kid interface when they set it up and set an option in settings where
     * they can switch it."
     *
     * 🔴 `ui_mode` IS NOT A SECURITY BOUNDARY, and this file is where someone will be tempted to
     * make it one. It must NEVER reach `resolveShellRole` or `DashieNative.setShellRole`
     * (JS_KOTLIN_CONTRACTS row 96). It decides density, avatars and theming; what a person may DO
     * is their credential class, enforced server-side. A switch a child can reach is fine for
     * layout and catastrophic if anything downstream reads it as permission.
     *
     * ⚠️ The footer's SECOND sentence is the most important string in this unit and must not be
     * trimmed for length. This picker sits directly beneath Role, in a section headed Appearance,
     * and a parent scanning rather than reading will take it for a safety control. If they rely on
     * it as one, the failure is silent and it lands on a child.
     */
    fun uiModePickerSubScreen(parent: String) = SubScreenSchema(
        title = "Layout",
        parent = parent,
        sections = listOf(
            SettingsSection(
                // Same text as LAYOUT_FOOTER (js/.../family/member-layout-section.js) — John 10-09.
                footer = "Determines the look and feel of the app when a kid uses their own tablet or mobile device.",
                items = listOf(
                    SchemaItem.Picker(
                        id = "ui_mode_picker",
                        label = "Layout",
                        // Raw values — the Picker matches its selection on these. See the two-key
                        // note beside family.editMemberUiMode in ConnectionSettingsWiring.
                        settingKey = "family.editMemberUiMode",
                        options = listOf(
                            SchemaPickerOption(FamilyMember.UI_MODE_STANDARD, "Standard"),
                            SchemaPickerOption(FamilyMember.UI_MODE_KID, "Kid")
                        )
                    )
                )
            )
        )
    )

    fun colorPickerSubScreen(members: List<FamilyMember>, editingMemberId: String?) = SubScreenSchema(
        title = "Color",
        parent = "family",
        sections = listOf(
            SettingsSection(
                footer = "Each family member gets a unique color for calendar events and UI elements.",
                items = listOf(
                    SchemaItem.Picker(
                        id = "color_picker",
                        label = "Color",
                        settingKey = "family.editMemberColor",
                        options = FamilyMember.COLOR_PALETTE.map { color ->
                            val usedByOther = members.any { it.assignedColor == color && it.id != editingMemberId }
                            SchemaPickerOption(
                                color,
                                colorDisplayName(color),
                                enabled = !usedByOther,
                                colorSwatch = color
                            )
                        }
                    )
                )
            )
        )
    )

    // ── Edit Member Page ──────────────────────────────────────────

    /**
     * Create a full settings page schema for editing a family member.
     * Pushed as a separate fragment on top of the family list.
     */
    fun createEditScreen(
        member: FamilyMember?,
        allMembers: List<FamilyMember>,
        isNewMember: Boolean = false
    ) = SettingsPageSchema(
        id = "family_edit",
        title = if (isNewMember) "Add Member" else "Edit Member",
        sections = listOfNotNull(
            if (!isNewMember && member?.bestAvatarUrl != null) editAvatarSection(member) else null,
            editProfileSection(),
            // 🔴 DELIBERATELY NOT GATED ON `!isNewMember`, unlike six of its siblings below.
            // GATING THIS SECTION REMOVES THE LAYOUT AND ROLE CHOICES FROM **ADD MEMBER**, which
            // silently deletes John's requirement that the choice exist "when they set it up"
            // (2026-09-20). If you are here making this file consistent, this is the section that
            // is supposed to be different — change the others, not this one.
            editRoleColorSection(allMembers, member?.id),
            if (!isNewMember && member != null) editMobileAppSection(member) else null,
            if (!isNewMember && member != null) editGoogleAccountSection(member) else null, // returns null if no linked account
            if (!isNewMember && member != null) editMusicProfileSection(member) else null,
            if (!isNewMember && member != null) editCalendarsSection(member) else null,
            if (!isNewMember && member != null && member.relationship == "child") editKidTabletSection(member) else null,
            if (!isNewMember && member != null) editReminderAlertsSection(member) else null,
            editNotesSection(),
            editActionsSection(isNewMember)
        ),
        subScreens = mapOf(
            "family-edit-role-picker" to rolePickerSubScreen("family_edit"),
            "family-edit-color-picker" to colorPickerSubScreen(allMembers, member?.id),
            "family-edit-uimode-picker" to uiModePickerSubScreen("family_edit")
        ),
        // Data-entry form: hide the nav-bar "Done" (closes all of Settings,
        // discards the form). The screen's own "Add Member"/"Save Changes"
        // and "Cancel" actions are the real exits — D.30.
        hideDoneButton = true
    )

    private fun editAvatarSection(member: FamilyMember) = SettingsSection(
        header = "Photo",
        footer = "Update photo in Home Assistant or the Dashie mobile app",
        items = listOf(
            SchemaItem.Navigation(
                id = "edit_avatar_display",
                label = member.displayName,
                navigateTo = "",  // non-navigable, display only
                avatarUrl = member.bestAvatarUrl,
                colorDot = member.assignedColor
            )
        )
    )

    /**
     * "Timer & reminder alerts" toggle — whether this member's phone gets a push
     * when a timer/reminder fires. Immediate-apply via the applyReminderAlertPref
     * callback (writes member_notification_preferences.notify_on_reminder). Shown
     * for every saved member; the footer tells unlinked members it needs the app.
     */
    private fun editReminderAlertsSection(member: FamilyMember) = SettingsSection(
        header = "Alerts",
        footer = if (member.deviceLinked)
            "Send a notification to their phone when a timer or reminder goes off."
        else
            "Notifies their phone when a timer or reminder goes off — once they've installed and linked the Dashie mobile app.",
        items = listOf(
            SchemaItem.Toggle(
                id = "edit_notify_on_reminder",
                label = "Timer & reminder alerts",
                settingKey = "family.editNotifyOnReminder",
                defaultValue = true,
                onChanged = "applyReminderAlertPref"
            )
        )
    )

    private fun editProfileSection() = SettingsSection(
        header = "Profile",
        items = listOf(
            SchemaItem.TextInput(
                id = "edit_name",
                label = "Name",
                settingKey = "family.editName",
                placeholder = "Required"
            ),
            SchemaItem.TextInput(
                id = "edit_nickname",
                label = "Display Name",
                settingKey = "family.editNickname",
                placeholder = "Optional — shown in lists"
            ),
            // Y 2026-11-16 (John: "Happy Birthday Dad"). Opens a date picker (FamilyBirthday.kt); the birthday theme
            // uses it to tell whose birthday a calendar event is, and greets them by the Display Name above.
            SchemaItem.Navigation(
                id = "edit_birthday",
                label = "Birthday",
                navigateTo = com.dashieapp.Dashie.halite.settings.pages.FamilyBirthday.NAV_TARGET,
                displayValueKey = "family.editBirthdayDisplay"
            )
        )
    )

    private fun editRoleColorSection(allMembers: List<FamilyMember>, editingId: String?) = SettingsSection(
        header = "Appearance",
        items = listOf(
            SchemaItem.Navigation(
                id = "edit_role",
                label = "Role",
                navigateTo = "family-edit-role-picker",
                displayValueKey = "family.editMemberRole",
                directPicker = true
            ),
            SchemaItem.Navigation(
                id = "edit_ui_mode",
                label = "Layout",
                navigateTo = "family-edit-uimode-picker",
                displayValueKey = "family.editMemberUiModeDisplay",
                directPicker = true
            ),
            SchemaItem.Navigation(
                id = "edit_color",
                label = "Color",
                navigateTo = "family-edit-color-picker",
                colorDot = com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring.FamilyEditState.color,
                directPicker = true
            )
        )
    )

    private fun editMobileAppSection(member: FamilyMember): SettingsSection {
        val items = mutableListOf<SchemaItem>()

        when {
            // Device is linked and active
            member.deviceLinked -> {
                val deviceInfo = listOfNotNull(
                    member.deviceName,
                    member.devicePlatform?.replaceFirstChar { it.uppercase() }
                ).joinToString(" · ").ifEmpty { "Linked" }
                items.add(SchemaItem.Info(
                    id = "device_status",
                    label = "Status: Active — $deviceInfo"
                ))
                items.add(SchemaItem.Action(
                    id = "edit_device_name",
                    label = "Edit Device Name",
                    action = "editDeviceName"
                ))
                items.add(SchemaItem.Action(
                    id = "unlink_device",
                    label = "Remove Device",
                    action = "unlinkDevice",
                    destructive = true
                ))
            }
            // Invite is pending
            member.invitePending -> {
                items.add(SchemaItem.Info(
                    id = "device_status",
                    label = "Status: Pending — invite sent"
                ))
                items.add(SchemaItem.Action(
                    id = "resend_invite",
                    label = "Resend Invite",
                    action = "resendDeviceInvite"
                ))
                items.add(SchemaItem.Action(
                    id = "cancel_invite",
                    label = "Cancel Invite",
                    action = "cancelDeviceInvite"
                ))
            }
            // Account owner — sign in directly, no invite needed
            member.isAccountOwner -> {
                items.add(SchemaItem.Info(
                    id = "device_status",
                    label = "Status: Not Active"
                ))
                items.add(SchemaItem.Info(
                    id = "device_hint",
                    label = "Sign in on the Dashie mobile app with your Google account to link this device."
                ))
            }
            // No device, no invite — can send invite
            else -> {
                items.add(SchemaItem.Info(
                    id = "device_status",
                    label = "Status: Not Active"
                ))
                items.add(SchemaItem.Action(
                    id = "send_invite",
                    label = "Link Mobile Device",
                    action = "sendDeviceInvite"
                ))
            }
        }

        return SettingsSection(
            header = "Mobile App",
            items = items
        )
    }

    private fun editGoogleAccountSection(member: FamilyMember): SettingsSection? {
        // Only show if member has a linked Google account
        if (member.linkedEmail.isNullOrBlank()) return null

        return SettingsSection(
            header = "Linked Google Account",
            items = listOf(
                // 📌 JS_KOTLIN_CONTRACTS row 116 — and stated at its real strength: this site is a
                // FORWARD GUARD, not a fix. `linkedEmail` is written only by the Google-account
                // link path (`link_google_account` stores `google_email` as a display-only
                // `linked_email`), so it CANNOT hold an Apple relay address today — the section
                // header says "Linked Google Account" for that reason. Applying the rule here is a
                // no-op on every account that exists.
                //
                // It is wired anyway because the alternative is worse: if member-linking ever
                // accepts a second provider, the raw relay string appears here and nothing fails.
                // ⚠️ Do NOT record this as an observed defect fixed — nothing user-visible changes.
                SchemaItem.Info(
                    id = "google_email",
                    label = AccountDisplay.formatAccountEmail(member.linkedEmail)
                ),
                SchemaItem.Action(
                    id = "unlink_google",
                    label = "Unlink Account",
                    action = "unlinkGoogleAccount",
                    destructive = true
                )
            )
        )
    }

    private fun editMusicProfileSection(member: FamilyMember): SettingsSection? {
        val maUserId = member.maUserId
        if (maUserId.isNullOrBlank()) return null

        return SettingsSection(
            header = "Music Profile",
            footer = "Linked in Music Assistant settings",
            items = listOf(
                SchemaItem.Info(
                    id = "ma_user_status",
                    label = "Linked to MA user: $maUserId"
                )
            )
        )
    }

    private fun editCalendarsSection(member: FamilyMember) = SettingsSection(
        header = "Assigned Calendars",
        items = if (member.assignedCalendars.isEmpty()) {
            listOf(SchemaItem.Info(
                id = "no_calendars",
                label = "None — assign calendars from Calendar settings"
            ))
        } else {
            member.assignedCalendars.map { calId ->
                SchemaItem.Info(
                    id = "cal_$calId",
                    label = calId.substringAfter("-").ifEmpty { calId }
                )
            }
        }
    )

    /** N9 (KS 10-12): a child's calendar on kid tablets (Show / Hide per calendar). Children only; the screen also refuses others. */
    private fun editKidTabletSection(member: FamilyMember) = SettingsSection(
        header = "On kid tablets",
        items = listOf(
            SchemaItem.Navigation(
                id = "edit_kid_calendar",
                label = "Calendar",
                navigateTo = "ext:kid_calendar:${member.id}",
                sublabel = "Which calendars stay off ${member.displayName}'s calendar"
            )
        )
    )

    private fun editNotesSection() = SettingsSection(
        header = "Notes",
        footer = "Dashie can use this information to provide AI-powered assistance",
        items = listOf(
            SchemaItem.TextInput(
                id = "edit_notes",
                label = "Notes",
                settingKey = "family.editNotes",
                placeholder = "Optional notes about this family member",
                inputType = "multiline"
            )
        )
    )

    private fun editActionsSection(isNewMember: Boolean) = SettingsSection(
        items = listOfNotNull(
            SchemaItem.Action(
                id = "save_member",
                label = if (isNewMember) "Add Member" else "Save Changes",
                action = "saveFamilyMember"
            ),
            SchemaItem.Action(
                id = "cancel_edit",
                label = "Cancel",
                action = "cancelFamilyEdit"
            ),
            if (!isNewMember) SchemaItem.Action(
                id = "delete_member",
                label = "Delete Member",
                action = "deleteFamilyMember",
                destructive = true
            ) else null
        )
    )

    private fun colorDisplayName(hex: String): String {
        return when (hex) {
            "#FF6B6B" -> "Red"
            "#4ECDC4" -> "Teal"
            "#45B7D1" -> "Blue"
            "#FFA07A" -> "Salmon"
            "#98D8C8" -> "Mint"
            "#F7DC6F" -> "Yellow"
            "#BB8FCE" -> "Purple"
            "#85C1E2" -> "Sky Blue"
            "#F8B739" -> "Orange"
            "#52B788" -> "Green"
            else -> hex
        }
    }
}
