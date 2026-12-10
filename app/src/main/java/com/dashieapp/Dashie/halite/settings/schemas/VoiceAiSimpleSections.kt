package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Voice & AI for a SIMPLE VOICE PROFILE tablet (no HA + Advanced Tablet Controls off, John 2026-11-14:
 * "No selection of voices beyond the one the personality selects. No selection of the TTS or STT engines.").
 *
 * What stays: Enable Voice and Wake Word (built by [VoiceAiPageSchema]), Personality, Conversation Dialog,
 * Confirmation Sounds, and Wake Word Collection. What goes: the setup preset, the AI model, every engine and
 * voice picker, Response/Display Format, Web Search and Pictures. Those rows are hidden here, not deleted: their
 * stored values are kept and come back with Advanced Tablet Controls (decision 4). What the pipeline actually runs
 * meanwhile is SimpleVoiceProfile.Effective + the brain's simple-profile.ts.
 *
 * Conditions use `voice.enabled` only. The full page's conditions read `voice.controlMethod` / `ai.model`, which are
 * the very stored values this profile overrides, so a stale `voice_assistant` would hide Personality here.
 */
internal object VoiceAiSimpleSections {

    private val voiceEnabled = Condition.IsTrue("voice.enabled")

    /** [setup]: the Voice & AI Setup picker, passed only on an HA tablet, where "Simple Cloud" is one of its presets
     *  (John 11-16) and so the picker is the way back to the full page. Null on a no-HA tablet, as before. */
    fun sections(voiceSection: SettingsSection, wakeWordCollection: SettingsSection, setup: SettingsSection? = null): List<SettingsSection> = listOfNotNull(
        voiceSection,
        setup,
        SettingsSection(
            header = "Assistant",
            visibleWhen = voiceEnabled,
            footer = "Uses Google Gemini with web search and pictures, and speaks in the personality's own voice. " +
                "Turn on Advanced Tablet Controls to choose models, voices and engines.",
            items = listOf(
                SchemaItem.Navigation(
                    id = "personality",
                    label = "Personality",
                    navigateTo = "ext:personality",
                    displayValueKey = "ai.personalityDisplay"
                ),
                SchemaItem.Toggle(
                    id = "dialog_mode",
                    label = "Conversation Dialog",
                    sublabel = "Keep the mic open after a reply so you can keep talking — no wake word needed",
                    settingKey = "voice.dialogModeEnabled",
                    onChanged = "notifyDialogModeChanged"
                ),
                SchemaItem.Navigation(
                    id = "confirmation_sound",
                    label = "Confirmation Sounds",
                    navigateTo = "confirmation_sound",
                    displayValueKey = "voice.confirmationSoundDisplay"
                )
            )
        ),
        wakeWordCollection
    )
}
