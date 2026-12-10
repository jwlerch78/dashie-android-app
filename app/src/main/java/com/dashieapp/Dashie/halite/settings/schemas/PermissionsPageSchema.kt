package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.permissions.PermissionsCatalog
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Advanced › Permissions. Built fresh on every render from [PermissionsCatalog.rows], so a permission
 * granted in Android's settings shows green the moment the user comes back.
 *
 * Dots are the Control Center's own colours (`bg_cc_dot_on` / `_warn` / `_off`): green allowed,
 * orange off, gray optional or not needed here.
 */
object PermissionsPageSchema {

    const val FIX_PREFIX = "action:fix_permission:"

    private const val GREEN = "#34C759"
    private const val ORANGE = "#FF9F0A"
    private const val GRAY = "#8E8E93"

    fun create(rows: List<PermissionsCatalog.Row>): SettingsPageSchema {
        val off = rows.count { it.state == PermissionsCatalog.State.OFF }
        val header = if (off == 0) "Everything Dashie needs is allowed" else "$off off — tap one to fix it"
        return SettingsPageSchema(
            id = "permissions",
            title = "Permissions",
            sections = listOf(
                SettingsSection(
                    header = header,
                    items = rows.map { r ->
                        SchemaItem.Navigation(
                            id = "perm_${r.id}",
                            label = r.name,
                            sublabel = if (r.state == PermissionsCatalog.State.OFF) r.whenOff else r.purpose,
                            displayValue = when (r.state) {
                                PermissionsCatalog.State.ALLOWED -> "Allowed"
                                PermissionsCatalog.State.OFF -> "Tap to fix"
                                PermissionsCatalog.State.OPTIONAL -> "Not needed"
                            },
                            colorDot = when (r.state) {
                                PermissionsCatalog.State.ALLOWED -> GREEN
                                PermissionsCatalog.State.OFF -> ORANGE
                                PermissionsCatalog.State.OPTIONAL -> GRAY
                            },
                            navigateTo = FIX_PREFIX + r.id
                        )
                    }
                )
            )
        )
    }
}
