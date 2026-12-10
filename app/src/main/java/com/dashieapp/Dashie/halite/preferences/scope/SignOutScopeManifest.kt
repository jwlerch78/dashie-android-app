package com.dashieapp.Dashie.halite.preferences.scope

import com.dashieapp.Dashie.halite.preferences.scope.SignOutRule.CLEAR
import com.dashieapp.Dashie.halite.preferences.scope.SignOutRule.KEEP

/**
 * Every SharedPreferences file and on-disk store the app writes, and what sign-out does to it.
 * `dashie_lite_prefs` is declared key by key in [LITE_PREFS_SCOPE]; everything else is uniform.
 *
 * Adding `getSharedPreferences("new_file")` or `File(context.filesDir, "new_dir")`? Declare it here or
 * `npm run lint:signout-scope` fails the build.
 */
object SignOutScopeManifest {

    val STORES: List<StoreDecl> = listOf(
        LITE_PREFS_SCOPE,

        // ══ The Dashie account: CLEAR ══
        wholeFile("cc_counts", CLEAR),                        // Control Center family/calendar counts, an auth-invalid email
        wholeFile("dashie_calendar_prefs", CLEAR),            // calendar enabled / scroll / week start / write access
        wholeFile("dashie_chores_prefs", CLEAR),              // participants_json holds family member names
        wholeFile("dashie_feature_visibility_prefs", CLEAR),  // tier / access level / hidden features
        wholeFile("dashie_locations_prefs", CLEAR),
        wholeFile("dashie_sports_prefs", CLEAR),              // team roster, kids' team names (the 09-16 leak)
        wholeFile("dashie_subscription_prefs", CLEAR),
        wholeFile("dashie_theme_prefs", CLEAR),               // Dashie dashboard theme + animations
        wholeFile("personality_picker_cache", CLEAR),         // the account's custom personalities
        wholeFile("dashie_weather_cache", CLEAR),             // weather for the household's location (O -27: follows zip)
        wholeFile("dashie_sample_uploader", CLEAR),           // voice-sample consent — the next household is asked again (John Q8)
        wholeFile("dashie_smart_home_household", CLEAR),      // the ACCOUNT's household device list, pulled from the cloud (Smart Home P1)
        wholeFile("dashie_smart_home_credentials", CLEAR),    // the account's Smart Home logins, SEALED to this device's key (Smart Home P2)
        wholeFile("dashie_smart_home_nonces", CLEAR),         // login-request ids this holder already answered (Smart Home P3 replay guard); no secrets
        wholeFile("dashie_kid_boot", CLEAR),                  // kid fast boot: a COPY of display.kidsMode (ACCOUNT, SO review row 119; JS sign-out sweeps its source) + test flags
        wholeFile("dashie_kids_refresh", CLEAR),              // Dashie Kids refresh token + its device id (KidsRefreshStore; sealed, the key stays)

        // ══ This panel / the house: KEEP ══
        wholeFile("dashie_api_prefs", KEEP),                  // local HTTP API + HA token copy
        wholeFile("dashie_power_config", KEEP),               // HA power entity
        wholeFile("dashie_smart_home_prefs", KEEP),           // Smart Home switch + last scan: the house's devices. Holds NO credentials — logins live in dashie_smart_home_credentials (CLEAR, P2)
        wholeFile("dashie_smart_home_ha_link", KEEP),         // the HOUSE's HA connection from Smart Home (HC 11-11), like the HA token copy in dashie_api_prefs: HA, not the Dashie account. NEVER DUMP (tokens)
        wholeFile("dashie_ha_ble_prefs", KEEP),               // Bluetooth for HA: THIS HA's webhook + what this radio learned; the house, not the account (P9, O F5)
        wholeFile("dashie_condition_alerts", KEEP),           // "tell me when this HA sensor…" (John Q9)
        wholeFile("dashie_dark_mode_prefs", KEEP),            // John Q11
        wholeFile("dashie_dark_schedule_prefs", KEEP),        // Light/Dark Mode: since 11-18 only dark_schedule_handled_at (runtime, LOCAL); the times moved to dashie_lite_prefs (A)
        wholeFile("dashie_speaker_recents", KEEP),            // Music Assistant speakers
        wholeFile("dashie_speaker_visibility", KEEP),
        wholeFile("dashie_music_strip", KEEP),
        wholeFile("dashie_music_search", KEEP),
        wholeFile("dashie_sendspin", KEEP),
        wholeFile("wake_word_prefs", KEEP),                   // on-device wake-word model
        wholeFile("wake_word_collector", KEEP),
        wholeFile("kokoro_voice_cache", KEEP),                // voice lists from the house's LAN engines
        wholeFile("piper_voice_cache", KEEP),
        wholeFile("dashie_device_identity", KEEP),
        wholeFile("dashie_install", KEEP),
        wholeFile("dashie_signout_state", KEEP),
        wholeFile("dashie_kiosk_provision_gate", KEEP),      // backoff after THIS HA box refused a kiosk provision; about the box, not the account
        wholeFile("dashie_onboarding_sweep", KEEP),
        wholeFile("dashie_permission_requests", KEEP),
        wholeFile("dashie_debug", KEEP),
        wholeFile("dashie_diagnostics", KEEP),
        wholeFile("dashie_diagnostics_state", KEEP),
        wholeFile("dashie_crash_recovery", KEEP),
        wholeFile("crash_banner_prefs", KEEP),
        wholeFile("dashie_service_prefs", KEEP),
        wholeFile("dashie_api_access_observe", KEEP),
        wholeFile("dashie_power_watchdog_state", KEEP),
        wholeFile("dashie_power_watchdog_log", KEEP),
        wholeFile("dashie_power_watchdog_history", KEEP),

        // ══ On disk ══
        directory(StoreRoot.FILES, "speakerid", CLEAR),              // family VOICEPRINTS + enrollment audio (biometric; always cleared)
        directory(StoreRoot.CACHE, "html_screensaver_cache", CLEAR), // household photos
        directory(StoreRoot.CACHE, "supabase_photo_cache", CLEAR),   // Dashie Cloud photos
        directory(StoreRoot.CACHE, "gdrive_photo_cache", CLEAR),     // the account's Google Drive photos
        directory(StoreRoot.CACHE, "immich_cache", KEEP),            // the house's Immich server
        directory(StoreRoot.CACHE, "ha_media_cache", KEEP),
        directory(StoreRoot.CACHE, "unsplash_cache", KEEP),
        directory(StoreRoot.CACHE, "video_thumbnails", KEEP),        // HA camera thumbnails
        directory(StoreRoot.CACHE, "dashie-update.apk", KEEP),
        directory(StoreRoot.FILES, "lovelace_config.json", KEEP),    // HA dashboard config snapshot
        directory(StoreRoot.FILES, "stt_models", KEEP),
        directory(StoreRoot.FILES, "wake_word_models", KEEP),
        directory(StoreRoot.FILES, "kid-bundle", KEEP),              // kid page bundle: downloaded, SIGNED public code (no user data), like the models; refused on another origin; used only while dashie_kid_boot (CLEAR) enables the layer
        directory(StoreRoot.FILES, "logs", KEEP),
        directory(StoreRoot.FILES, "crash_reports", KEEP),
        directory(StoreRoot.FILES, "silent_crash_reports", KEEP),
        directory(StoreRoot.FILES, "stt-bench", KEEP),
        directory(StoreRoot.EXTERNAL_FILES, "continuous-capture", KEEP), // dev capture tool
    )

    val byName: Map<String, StoreDecl> = STORES.associateBy { it.name }
}
