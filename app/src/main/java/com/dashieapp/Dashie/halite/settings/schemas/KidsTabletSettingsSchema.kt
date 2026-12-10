package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.kidboot.KidsFirstRelease

/**
 * Dashie Kids' "Settings" page, behind Parents (KS-STRUCTURE-dashie-kids-tablet-settings.md; John 10-16:
 * "List looks good", "Yes - sign out can live here"). It replaces the Control Center in Dashie Kids. John 10-26 renamed it
 * from "Tablet settings" and moved Software update and Delete account here from the Parents page
 * (KS-STRUCTURE-kids-parents-settings-20261026.md, O approved).
 *
 * 🔴 NO ROW IS DEFINED HERE. Each row is PICKED by id from the page that already owns it, and only its words change.
 * So the setting key, its onChanged callback, its interceptor, its action and its `ext:` target are the original
 * ones (the seam test: a second copy of a row is how the two drift). A row that its owner page no longer has is
 * reported in [Built.missing], never silently left out.
 * ⚠️ THE ONE EXCEPTION: Software update and Delete account are the Parents page's ACTIONS, not another page's settings,
 * so they have no row to pick. They are defined here as `ext:` targets ([EXT_UPDATE], [EXT_DELETE_ACCOUNT]) and
 * KidsTabletSettings.kt routes each to the SAME `onKidParentAction` the Parents tiles used, so there is still one
 * implementation of each (and of its PIN and its way back).
 *
 * 🔴 Voice is Plus and never credits (John 10-16: "This is for plus and won't use credits"). No string on this page
 * may mention credits; KidsTabletSettingsSchemaTest holds that for every state.
 */
object KidsTabletSettingsSchema {

    const val PAGE_ID = "kids_tablet_settings"
    const val FOOTER = "Calendars, tasks and family are managed in the Dashie app on your phone."
    const val TITLE = "Settings"
    const val EXT_UPDATE = "ext:software_update"
    const val EXT_DELETE_ACCOUNT = "ext:delete_account"
    /** A row whose target is `action:<name>` runs the owner page's registered callback <name> (D-535). */
    const val ACTION_PREFIX = "action:"
    /** Store requirement (IR, B10): the label is never shortened or renamed. */
    const val DELETE_ACCOUNT_LABEL = "Delete account"
    /** The update row when this page cannot reach the update controller (O 10-26, condition 4: never "Up to date"). */
    const val UPDATE_UNKNOWN = "Can't check from here"
    const val VOICE_ON = "Kids can ask Dashie questions out loud"
    const val VOICE_NEEDS_PLUS = "Included with Dashie Plus"

    /** "Screen off when idle": Off, 1, 2, 5, 10, 30 min, out of the screensaver page's own options. */
    val IDLE_OPTIONS = listOf("0", "60", "120", "300", "600", "1800")

    /** The pages the rows come from. [sources] builds the real ones; tests may pass their own. */
    data class Sources(
        val sleep: SettingsPageSchema,
        val screensaver: SettingsPageSchema,
        val voiceAi: SettingsPageSchema,
        val advanced: SettingsPageSchema,
        val performance: SettingsPageSchema,
        val account: SettingsPageSchema,
    )

    /** The timeout row does not vary with isTv, so the default screensaver page is enough. */
    fun sources() = Sources(
        sleep = SleepPageSchema.create(),
        screensaver = ScreensaverPageSchema.create(),
        voiceAi = VoiceAiPageSchema.create(),
        advanced = AdvancedPageSchema.create(),
        performance = PerformancePageSchema.create(),
        account = AccountPageSchema.create(),
    )

    /** [missing] = "<page>/<row id>" for each row its owner page did not have. */
    data class Built(val schema: SettingsPageSchema, val missing: List<String>)

    /**
     * @param voiceAvailable [com.dashieapp.Dashie.halite.kidboot.KidsVoice.AVAILABLE]: the Voice section shows only
     *   when this build has a voice entry point to read it.
     * @param updateLine the update row's value ("Up to date · 1.1.9", "Update ready", …), from the same state the
     *   Parents tile read; [UPDATE_UNKNOWN] when the caller has no update controller.
     * @param plus is this household Plus. Comes from the post-trial entitlement structure (both arms); until that
     *   lands the caller passes false, so the switch is disabled (fail closed). Never a credit balance.
     */
    fun build(src: Sources = sources(), voiceAvailable: Boolean, plus: Boolean, updateLine: String = UPDATE_UNKNOWN): Built {
        val missing = mutableListOf<String>()
        fun <T : SchemaItem> pick(page: SettingsPageSchema, id: String, edit: (T) -> SchemaItem): SchemaItem? {
            @Suppress("UNCHECKED_CAST")
            val item = page.sections.flatMap { it.items }.firstOrNull { it.id == id } as? T
            if (item == null) missing += "${page.id}/$id"
            return item?.let(edit)
        }

        val bedtime = listOfNotNull(
            // The sleep page shows this toggle only to non-advanced users (its own visibleWhen); here it always shows.
            pick<SchemaItem.Toggle>(src.sleep, "sleep_schedule_enabled") {
                it.copy(label = "Screen sleeps at night", sublabel = null, visibleWhen = null)
            },
            pick<SchemaItem.Picker>(src.sleep, "sleep_time_picker") { it.copy(label = "Sleep at") },
            pick<SchemaItem.Picker>(src.sleep, "wake_time_picker") { it.copy(label = "Wake at") },
        )
        // screensaver.timeout, NOT sleep.inactivityTimeout: sleep.sleepMode is ONE choice of off/schedule/inactivity,
        // so a sleep timeout cannot run beside a bedtime. The screensaver timeout can.
        val screen = listOfNotNull(
            pick<SchemaItem.Picker>(src.screensaver, "screensaver_timeout") { p ->
                p.copy(label = "Screen off when idle", options = p.options.filter { it.value in IDLE_OPTIONS })
            },
        )
        val voice = listOfNotNull(
            pick<SchemaItem.Toggle>(src.voiceAi, "voice_enabled") {
                it.copy(
                    label = "Voice on this tablet",
                    sublabel = if (plus) VOICE_ON else VOICE_NEEDS_PLUS,
                    sublabelKey = null,
                    enabledWhen = if (plus) null else Condition.Never,
                )
            },
        )
        val tablet = listOfNotNull(
            pick<SchemaItem.Navigation>(src.advanced, "device_name") { it.copy(label = "Tablet name") },
            SchemaItem.Navigation(id = "software_update", label = "Software update", navigateTo = EXT_UPDATE, displayValue = updateLine),
            // D-535: drawn as a MENU row (KIDS_ROWS has no ACTION layout, so an Action row fell back to the family one),
            // tapping into the owner's OWN action name - carried, never retyped - via KidsTabletSettings' ACTION_PREFIX branch.
            pick<SchemaItem.Action>(src.performance, "send_diagnostics") {
                SchemaItem.Navigation(id = it.id, label = "Send diagnostics to Dashie", navigateTo = ACTION_PREFIX + it.action)
            },
        )
        // LAST on the page (IR 10-26: its own row, under an Account heading, last section, label unchanged).
        val account = listOfNotNull(
            pick<SchemaItem.Navigation>(src.account, "sign_out") { it.copy(label = "Sign out") },
            SchemaItem.Navigation(id = "delete_account", label = DELETE_ACCOUNT_LABEL, navigateTo = EXT_DELETE_ACCOUNT,
                displayValue = "Opens on the web"),
        )

        val schema = SettingsPageSchema(
            id = PAGE_ID,
            title = TITLE,
            sections = listOf(
                // First release (John 11-19: "hide bedtime and screen sections"): KidsFirstRelease. Hidden, not removed.
                SettingsSection(header = "Bedtime", items = bedtime, visibleWhen = if (KidsFirstRelease.BEDTIME_SECTION) null else Condition.Never),
                SettingsSection(header = "Screen", items = screen, visibleWhen = if (KidsFirstRelease.SCREEN_SECTION) null else Condition.Never),
                // Present in the schema, shown with its reader (O 10-16: build the row John named, don't ship it dead).
                SettingsSection(header = "Voice", items = voice, visibleWhen = if (voiceAvailable) null else Condition.Never),
                SettingsSection(header = "This tablet", items = tablet),
                SettingsSection(header = "Account", footer = FOOTER, items = account),
            ),
        )
        return Built(schema, missing)
    }
}
