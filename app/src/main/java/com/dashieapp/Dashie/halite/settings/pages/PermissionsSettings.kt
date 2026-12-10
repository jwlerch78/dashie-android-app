package com.dashieapp.Dashie.halite.settings.pages

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.permissions.PermissionsCatalog
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.PermissionsPageSchema

/**
 * Advanced › Permissions. A row tap fixes that permission ([PermissionsCatalog.fix]); every resume
 * re-reads them all — a fix usually happens in Android's own settings screen, so coming back is
 * when the dot should change.
 */
internal fun SettingsActivity.createPermissionsFragment(): SchemaSettingsFragment {
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = { PermissionsPageSchema.create(PermissionsCatalog.rows(this)) },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            if (target.startsWith(PermissionsPageSchema.FIX_PREFIX)) {
                PermissionsCatalog.fix(this, target.removePrefix(PermissionsPageSchema.FIX_PREFIX))
                true
            } else false
        }
    )
    fragment.lifecycle.addObserver(LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) fragment.refresh()
    })
    return fragment
}
