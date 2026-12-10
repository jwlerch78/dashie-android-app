package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.kidboot.KidsVoice
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearance
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearanceLayouts
import com.dashieapp.Dashie.halite.settings.pages.KIDS_SIGN_OUT_MESSAGE
import com.dashieapp.Dashie.halite.settings.pages.confirmSignOut
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema
import com.dashieapp.Dashie.halite.settings.schemas.KidsTabletSettingsSchema
import com.dashieapp.Dashie.halite.settings.showEditDeviceNameDialog
import com.dashieapp.Dashie.util.NativeRouteDrop

private const val TAG = "KidsTabletSettings"

/**
 * SettingsActivity.navigateToPage's FIRST check: in Dashie Kids a deep link may open only the Parents page
 * ([KidsSurfaceGate.SETTINGS_PAGES]). Refused ⇒ the one drop logger, and Settings closes. True = refused.
 */
internal fun refuseKidsDeepLink(activity: SettingsActivity, navigateTo: String): Boolean {
    if (KidsSurfaceGate.settingsPageAllowed(navigateTo)) return false
    NativeRouteDrop.drop(
        site = "SettingsActivity.navigateToPage", lost = "page '$navigateTo' is not a Dashie Kids page",
        effect = "the Settings deep link opens nothing"
    )
    activity.finish()
    return true
}

/**
 * Dashie Kids' Tablet settings page, opened from the Parents page's settings tile (Destination.TABLET_SETTINGS).
 * Its rows are picked from the pages that own them ([KidsTabletSettingsSchema]), so their values, callbacks and
 * interceptors are already wired by [SettingsActivity]'s shared value provider and callback registry. Only the two
 * `ext:` rows need a handler here, and both go to the ONE existing implementation.
 */
internal fun SettingsActivity.createKidsTabletSettingsFragment(): SchemaSettingsFragment =
    SchemaSettingsFragment.create(
        schemaProvider = {
            // plus = false until the post-trial entitlement structure supplies the answer (fail closed, O 10-16).
            val built = KidsTabletSettingsSchema.build(voiceAvailable = KidsVoice.AVAILABLE, plus = false, updateLine = updateLine())
            built.missing.forEach {
                PersistentLog.warn(TAG, "DROP: KIDSAPP tablet settings row $it not found in its owner page - the row is not shown")
            }
            SettingsAppearanceLayouts.unstyledRows(SettingsAppearance.KIDS_CARD, built.schema).forEach {
                PersistentLog.warn(TAG, "DROP: KIDSAPP settings row $it has no kid layout - it draws in the family look")
            }
            PersistentLog.info(TAG, "KIDSAPP: tablet settings shown rows=${built.schema.sections.sumOf { it.items.size }} " +
                "missing=${built.missing.size} voice=${if (KidsVoice.AVAILABLE) "shown" else "hidden"}")
            built.schema
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        // John 10-26: "styled like the parents menu page" - layouts only, the rows and their handlers are unchanged.
        appearance = SettingsAppearance.KIDS_CARD,
        navigationCallback = { target ->
            when (target) {
                "ext:sign_out" -> { confirmSignOut(KIDS_SIGN_OUT_MESSAGE); true }
                "ext:edit_device_name" -> { showEditDeviceNameDialog(); true }
                // John 10-26: moved here from the Parents page. The SAME dispatch the Parents tiles used, so the PIN and
                // the way back are unchanged: both finish this activity (Parents and this page with it) first.
                KidsTabletSettingsSchema.EXT_UPDATE -> { onKidParentAction(KidTabletParentSchema.Action.UPDATE); true }
                KidsTabletSettingsSchema.EXT_DELETE_ACCOUNT -> { onKidParentAction(KidTabletParentSchema.Action.DELETE_ACCOUNT); true }
                // D-535: an owner page's Action drawn as a menu row. The SAME registry its Action row invokes
                // (SchemaSettingsFragment.handleActionClick); a name nobody registered is logged there.
                else -> if (target.startsWith(KidsTabletSettingsSchema.ACTION_PREFIX)) {
                    schemaContext.callbackRegistry.invoke(target.removePrefix(KidsTabletSettingsSchema.ACTION_PREFIX))
                    true
                } else {
                    PersistentLog.warn(TAG, "DROP: KIDSAPP tablet settings has no handler for '$target' - the tap does nothing")
                    false
                }
            }
        },
    )

/** The Software update row's value. No update controller ⇒ [KidsTabletSettingsSchema.UPDATE_UNKNOWN] and a DROP line, never
 *  "Up to date" (O 10-26, condition 4: kidParentInputs reads NONE for a null provider, which would claim exactly that). */
private fun SettingsActivity.updateLine(): String {
    if (SettingsActivity.updateControllerProvider?.invoke() == null) {
        PersistentLog.warn(TAG, "DROP: KIDSAPP settings has no update controller - the update row says it cannot check")
        return KidsTabletSettingsSchema.UPDATE_UNKNOWN
    }
    return KidTabletParentSchema.updateLine(kidParentInputs())
}
