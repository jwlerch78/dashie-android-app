package com.dashieapp.Dashie.halite.preferences.scope

/**
 * `dashie_lite_prefs` — the one file that mixes account, panel and house state (24 source files open it),
 * so it is declared key by key. Decisions: dashieapp_staging `.reference/threads/SO-settings-scope-review.md`
 * (per-key review + John's 12 answers, 2026-09-17). Grouped by the class that owns each key.
 *
 * Adding a key to any class that writes this file? Declare it here, or `npm run lint:signout-scope` fails
 * the build. Ask: does it belong to the Dashie ACCOUNT (clear) or to this panel / the house (keep)?
 *
 * Every key also declares a `SettingScope` — WHO OWNS the value, independent of what sign-out does
 * to it (`zip_code` and `temperature_unit` are both HOUSEHOLD; one is CLEAR, the other KEEP). See
 * `SettingScope` in SignOutScope.kt. Generated 2026-09-17 by deriving from SYNC_EXEMPT reason
 * classes, PREF_KEY_TO_CATEGORY, the Kotlin-owned `home_assistant` blob and OVERRIDE_SPECS; class
 * defaults ruled by John the same day. Plan: `.reference/build-plans/20260917_CONSOLE_SCHEMA_ALIGNMENT.md`.
 */
internal val LITE_PREFS_SCOPE: StoreDecl.KeyedFile = keyed("dashie_lite_prefs") {
    // ══ RESET — set to a no-account value instead of removed ══
    // Voice: the cloud pipeline reverts to HA Voice Assist (today's de-auth floor, John Q7/Q10).
    // Split by SCOPE, not by behaviour — all seven still revert together. `stt_provider`/`tts_provider`
    // are OVERRIDE_SPECS device slots (device ?? account); the preset, control method and AI model are
    // the household's pipeline choice; `agent_mode` is SYNC_EXEMPT local-only (dev/experimental) and
    // `cloud_share_available` is a runtime probe cache.
    reset(SignOutReset.REVERT_VOICE_OFF_CLOUD, SettingScope.DEVICE,
        "stt_provider", "tts_provider")
    reset(SignOutReset.REVERT_VOICE_OFF_CLOUD, SettingScope.HOUSEHOLD,
        "voice_control_method", "ai_model", "pipeline_preset")
    reset(SignOutReset.REVERT_VOICE_OFF_CLOUD, SettingScope.LOCAL,
        "agent_mode", "cloud_share_available")
    // Layout: widgets / single panel → default; kiosk stays (John Q5).
    reset(SignOutReset.RESET_LAYOUT_UNLESS_KIOSK, SettingScope.DEVICE,
        "layout_mode")
    // Photos: the account's source (Dashie, Google Drive, Google Photos) → none; house sources stay (John Q6).
    reset(SignOutReset.CLEAR_PHOTO_SOURCE_IF_ACCOUNT, SettingScope.DEVICE,
        "photo_source_type")

    // ══ Dynamic keys ══
    // ⚠️ Prefixes carry NO SettingScope yet: the gate's `clearPrefix|keepPrefix` regex requires the
    // closing paren immediately after the quoted prefix, so adding an argument here breaks parsing.
    // They gain a scope in the ENFORCE commit, where that regex is relaxed in the same change.
    keepPrefix("video_feed_pos_")   // per-feed card positions (HA cameras)
    keepPrefix("ma_user_token_")    // Music Assistant per-user tokens (the house's MA server)
    // PerformancePreferences — BACKLOG 220: WebView remote debugging goes back to OFF when the account leaves,
    // so a tablet that changes hands never keeps DevTools open.
    clear(SettingScope.LOCAL,
        "web_debugging_enabled")
    // AccountPreferences
    clear(SettingScope.LOCAL,
        "dashie_account_email", "dashie_account_linked", "dashie_auth_user_id", "ha_only_voice_signup",
        "kiosk_from_ha_only", "kiosk_provisioned_session")
    // AiPreferences
    clear(SettingScope.DEVICE,
        "ai_personality_id")
    clear(SettingScope.LOCAL,
        "ai_conversation_context_enabled", "ai_conversation_timeout", "ai_personality_display_name",
        "ai_personality_inheriting", "ai_prompt_for_feedback", "ai_retrieve_pictures_enabled",
        // Picture source (John 10-13): the account's "use Google, pay with credits" choice. CLEAR, like Retrieve
        // Pictures beside it: a surviving "google" could spend the NEXT account's credits on a shared tablet, while a
        // cleared key reads "free" (AiPreferences default), which costs nothing. Fail-safe direction is one way.
        "ai_picture_source",
        "ai_voice_key_default_key", "ai_voice_key_inheriting", "ai_wake_word_default_id",
        "ai_wake_word_inheriting", "ai_web_search_enabled", "voice_always_use_ai",
        // The five PIPELINE inherit hints + their household values (voice-profiles §12.1).
        // CLEAR, like the three aiVoice hints above and for the same reason: an inherit hint
        // is DERIVED from the signed-in account's values. Sign out and that account is gone,
        // so a surviving hint would tell the NEXT account's device it is "following the
        // household" for a household it has never seen — a stale claim about a relationship,
        // which is the failure class this whole feature exists to remove.
        "voice_stt_provider_inheriting", "voice_stt_provider_default",
        "voice_tts_provider_inheriting", "voice_tts_provider_default",
        "voice_ha_stt_engine_inheriting", "voice_ha_stt_engine_default",
        "voice_ha_tts_engine_inheriting", "voice_ha_tts_engine_default",
        "voice_ha_tts_voice_inheriting", "voice_ha_tts_voice_default")
    // ConnectionPreferences
    clear(SettingScope.LOCAL,
        "active_music_profile_id", "supabase_jwt", "supabase_jwt_expiry", "supabase_session_checked_at",
        "supabase_user_id")
    // DisplayPreferences
    //
    // `header_text_mode` / `header_text_custom` (John, 2026-10-01) — CLEAR, and the custom
    // string is the one that decides it. It is FREE TEXT a household typed into a box labelled
    // "Header Text", so the thing they overwhelmingly type is their own surname. KEEPING it
    // leaves the previous household's name across the TOP OF THE DASHBOARD after sign-out —
    // the most visible possible way to get this rule wrong, and visible before anything else
    // on the screen has loaded.
    //
    // ⚠️ THE MODE MUST CLEAR WITH THE STRING, not be reasoned about separately: keeping the
    // mode while clearing the text would strand the next household in `custom` with an empty
    // value, and keeping the text while clearing the mode would leave a stranger's surname
    // sitting in the box for whoever picks Custom next. They are one decision.
    //
    // 📌 NOT the same call as `animation_level`, despite John's "like animations" — that lives
    // in `dashie_theme_prefs`, which Kotlin clears WHOLESALE, so it never needed a row here.
    // These are in `dashie_lite_prefs`, declared key by key, and the file is genuinely mixed:
    // zoom / display size / brightness / screensaver are `keep` (how the panel behaves in the
    // room), `widget_font_size` and `widget_zoom` are `clear` (they scale the ACCOUNT's
    // dashboard). Header text is account content, not panel hardware.
    clear(SettingScope.DEVICE,
        "header_text_custom", "header_text_mode",
        "orientation_lock", "widget_font_size", "widget_zoom")
    // show_ui_tips is HOUSEHOLD: SettingsSyncNotifier lists it `// account-level (user_settings)`,
    // and it is deliberately absent from SETTINGS_KEY_MAP so it is not double-persisted.
    clear(SettingScope.HOUSEHOLD,
        "show_ui_tips")
    // voice_profile_id (CONTRACTS #148): the id names a profile inside ONE household's
    // user_settings.voiceProfiles. Carrying it across a sign-out would point the device at an
    // id belonging to a different account — which does not error: it either dangles (falls back
    // to the account layer, silently) or, worse, collides with a same-named profile in the new
    // household and quietly applies a stranger's voice setup. DEVICE scope would be wrong for
    // exactly that reason: the pointer is per-device, but what it points AT is per-household.
    clear(SettingScope.HOUSEHOLD,
        "voice_profile_id")
    // layout_mode_pending_upload (X, D-017 C, 09-17): the kiosk LAYOUT survives sign-out — `layout_mode`
    // is reset-unless-kiosk (John Q5) and `force_kiosk_mode` is keep — but the OBLIGATION this flag
    // records does not. It means "this device's layout_mode is not yet confirmed into `user_devices`",
    // and that row is keyed UNIQUE (auth_user_id, device_id), so the debt dies with the account; the
    // next account's row is written fresh at registration. It is a latch with one narrow clearer, so
    // keeping it would carry a stuck `true` across a change of hands. NOT the question its
    // SYNC_EXEMPT comment answers — that one is about replay during a cloud apply.
    // LOCAL scope for the same reason: it describes this device's upload debt, never a user choice.
    clear(SettingScope.LOCAL,
        "layout_mode_pending_upload")
    // GeneralPreferences
    clear(SettingScope.HOUSEHOLD,
        "zip_code", "home_address")
    // HouseholdPinStore (KS B1, 10-09): the household PIN's hash, pushed from family.householdPin. It belongs to
    // the household that left, like home_address; the next account pushes its own (or none).
    clear(SettingScope.HOUSEHOLD,
        "household_pin")
    // DevicePinPolicy (PIN unify B, KS 10-12): "Use your household PIN" shown once. Cleared WITH household_pin, so
    // the next household, whose PIN this tablet then starts asking for, is told once too.
    clear(SettingScope.HOUSEHOLD,
        "household_pin_notice_shown")
    clear(SettingScope.LOCAL,
        "resolved_timezone", "weather_web_latitude", "weather_web_location_key", "weather_web_longitude")
    // ScheduledActionStore
    clear(SettingScope.HOUSEHOLD,
        "scheduled_actions", "scheduled_actions_next_id")
    // ScreensaverPreferences
    clear(SettingScope.LOCAL,
        "google_photos_album_id", "google_photos_refresh_token")
    // VoicePreferences
    clear(SettingScope.DEVICE,
        "sample_collection_enabled", "voice_id", "voice_key")
    clear(SettingScope.HOUSEHOLD,
        "always_open_dialog", "conversation_voice", "entity_source", "live_byok")
    clear(SettingScope.LOCAL,
        "conversation_always", "conversation_model", "sample_collection_consent")
    // AccountPreferences
    keep(SettingScope.LOCAL,
        "dashie_url", "first_kiosk_to_widgets_auto_pin_done", "force_kiosk_mode", "ha_only_display")
    // AlertPreferences
    keep(SettingScope.DEVICE,
        "alert_volume")
    // CameraPreferences
    keep(SettingScope.DEVICE,
        "camera_motion_enabled", "camera_permission_requested", "ha_sensor_enabled",
        "ha_sensor_face_enabled", "ha_sensor_motion_enabled", "rtsp_auth_enabled", "rtsp_auth_user",
        "rtsp_bitrate", "rtsp_custom_height", "rtsp_custom_width", "rtsp_disable_mirror_correction",
        "rtsp_enabled", "rtsp_force_software_encoding", "rtsp_fps", "rtsp_motion_detection", "rtsp_port",
        "rtsp_portrait_stream", "rtsp_resolution", "rtsp_rotate_stream_180", "stop_stream_when_no_clients")
    // 🔴 rtsp_auth_password is the one camera key that is NOT device-scoped. Its 20 siblings ride the
    // Kotlin-owned `home_assistant.camera` blob into `user_devices`; this one does not, because
    // `buildHaCameraJson` excludes it by name ("rtspAuthPassword intentionally excluded"). A camera
    // credential must not reach the cloud, so it is LOCAL. ⚠️ A class-level label would have marked it
    // DEVICE along with the rest and the gate would have passed — this is exactly the case the
    // spot-check against the live tables exists to catch.
    keep(SettingScope.LOCAL,
        "rtsp_auth_password")
    // ConnectionPreferences
    keep(SettingScope.DEVICE,
        "advanced_tablet_controls_enabled", "api_enabled", "api_port", "auto_build_url", "custom_url",
        "dashboard_name", "ha_base_url", "ha_enabled", "ha_smart_home_connection", "ha_url", "hide_assistant", "hide_search",
        "hide_sidebar", "hide_tabs", "keep_logged_in", "setup_complete", "show_ha_dashboard", "ssdp_enabled",
        "use_custom_url", "use_native_login")
    keep(SettingScope.LOCAL,
        "addon_mode", "addon_url", "allow_offline_mode", "api_password", "dev_server_url",
        "device_friendly_name", "device_name", "device_uuid", "ha_access_token", "ha_password",
        "ha_refresh_token", "ha_token_expiry", "ha_username", "has_connected_before", "ma_api_token",
        "ma_api_url", "ma_server_url", "ma_token_expired", "ma_token_long_lived",
        "music_player_default_entity_id", "music_player_display_name", "music_player_enabled",
        "music_player_entity_id", "music_player_fullscreen_on_play", "music_player_last_album_art",
        "music_player_last_artist", "music_player_last_track", "music_player_mini_pos",
        "music_player_normal_pos", "music_player_show_with_screensaver", "music_player_was_shown",
        "music_speaker_only", "music_use_ha_integration", "pending_ha_login_request",
        "pending_ha_login_success", "pending_ha_login_url", "pending_ha_setup",
        "recent_music_player_entity_ids", "show_floating_back_button", "speaker_only_ma_url")
    // CrashReportSections
    keep(SettingScope.LOCAL,
        "lovelace_config_time", "snapshot_camera_count", "snapshot_cards_json", "snapshot_custom_card_count",
        "snapshot_custom_cards_json", "snapshot_dom_nodes", "snapshot_entity_count",
        "snapshot_js_heap_limit_mb", "snapshot_js_heap_mb", "snapshot_media_json", "snapshot_time",
        "snapshot_total_cards", "snapshot_view_count")
    // TelemetryDelegate — when the last anonymous dashboard-telemetry UPLOAD went out (device rate limit)
    keep(SettingScope.LOCAL,
        "telemetry_last_sent_at_ms")
    // DarkModeSchedulePreferences (A, 11-18): the Light/Dark schedule, KEEP like the sleep schedule beside it - a fact
    // about this screen. dark_schedule_handled_at is NOT here: it lives in the unwatched dashie_dark_schedule_prefs
    // (SignOutScopeManifest, wholeFile KEEP).
    keep(SettingScope.DEVICE,
        "dark_schedule_dark_at", "dark_schedule_enabled", "dark_schedule_light_at")
    // DisplayPreferences
    // `weather_card_style` (D-026): the SCREENSAVER forecast card's light/dark choice. KEEP —
    // SO-settings-scope-review.md:65 names it ("screensaver … forecast card … Recommendation:
    // keep (DEVICE-HOUSE). It is how the panel behaves in the room"), and the screensaver runs
    // on an HA-only panel with no Dashie account. Contrast `widget_font_size` / `widget_zoom`
    // in the clear() block above: those scale the ACCOUNT's dashboard widgets, which leave with
    // the account. This is a legibility choice about this screen in this room, like
    // `display_size` and `auto_brightness_enabled` beside it.
    keep(SettingScope.DEVICE,
        "auto_brightness_enabled", "dashboard_zoom", "display_size", "sidebar_icon_size",
        "weather_card_style")
    keep(SettingScope.HOUSEHOLD,
        "date_format", "temperature_unit", "use_24_hour_clock")
    keep(SettingScope.LOCAL,
        "auto_brightness_curve", "auto_brightness_max", "auto_brightness_min", "beta_welcome_shown",
        "dash_menu_enabled", "dash_menu_pinned", "firetv_idle_warning_dismissed",
        "gpu_hardware_layer_enabled", "low_bandwidth_mode", "permission_prompt_declined",
        "setup_pending_step", "swipe_tip_shown", "timer_positions")
    // GeneralPreferences
    keep(SettingScope.HOUSEHOLD,
        "language")
    // use_ha_for_time / use_ha_for_weather are DEVICE, not local. The console's Preferences page states
    // it outright (dashie-ha-console `js/pages/preferences.js` header): *"The 'Use HA for time/weather'
    // toggles are per-device in Kotlin; here they act as the account default a new device picks up at
    // registration."* So the pref is this screen's value over an account default at `time.useHa` /
    // `weather.useHa` — the override shape. There is no OVERRIDE_SPECS row yet, so DEVICE is the honest
    // label; if one is added later this is where it joins.
    // ⚠️ First ruled LOCAL and corrected on review (2026-09-17): the account half lives in a repo the
    // derivation never reads, so no amount of care inside dashie-android would have found it.
    keep(SettingScope.DEVICE,
        "use_ha_for_time", "use_ha_for_weather")
    // auto_update_check_enabled: SYNC_EXEMPT states local-only outright — "a tablet on a metered
    // connection should be able to stop checking without switching the whole family off".
    // The weather_cached_* trio and cc_hide_inactive_controls are derived caches / per-panel UI state.
    keep(SettingScope.LOCAL,
        "auto_update_check_enabled", "cc_hide_inactive_controls",
        "weather_cached_latitude", "weather_cached_location_key", "weather_cached_longitude")
    // LockPreferences
    keep(SettingScope.LOCAL,
        "hide_nav_bars", "kiosk_locked", "lock_app_exit", "lock_pin", "lock_pin_length",
        "lock_recovery_email", "lock_settings", "pin_app_when_locked", "unlock_interface",
        "unlock_mechanism")
    // `dashboard_locked` (KS, 2026-10-08): KEEP, like the kiosk-lock keys above, because on a dashboard
    // it IS that lock, synced. DeviceLockPolicy.localLockChanged writes it from the Lock App dialog and
    // the :2323 API, and the phone's Lock writes it from the other side; `lock_app_exit` holds the
    // engine's state. Clearing it alone splits the two: the tablet stays locked while the flag says
    // unlocked, and the next recompute (any later input change) would unlock it with no one asking.
    // Clearing both would make sign-out unlock a locked kiosk, which the scope review lists as a bug
    // of the old account-delete path (SO-settings-scope-review.md:82, :262). The house unlocks with
    // `lock_pin`, which is kept too. DEVICE scope: SETTINGS_KEY_MAP `display.dashboardLocked` is
    // `scope: 'device', perScreen`.
    keep(SettingScope.DEVICE,
        "dashboard_locked")
    // KidLockPreferences (KS B2, John 2026-10-09 "Agree"): CLEAR, unlike dashboard_locked. They belong to the
    // household's device row that left; the next household sets its own lock from its phone (or none). The engine
    // follows on the next recompute, which for a kid lock is the point: a signed-out tablet is not still locked
    // to a schedule nobody in the new household can see.
    clear(SettingScope.DEVICE,
        "kid_lock_mode", "kid_lock_at", "kid_unlock_at", "kid_lock_days", "kid_lock_take_back", "kid_unlocked_until")
    // MqttPreferences
    keep(SettingScope.LOCAL,
        "mqtt_base_topic", "mqtt_broker_host", "mqtt_broker_port", "mqtt_enabled", "mqtt_ha_discovery",
        "mqtt_last_error", "mqtt_last_status", "mqtt_password", "mqtt_publish_interval_sec",
        "mqtt_publish_on_change", "mqtt_sensor_audio", "mqtt_sensor_battery", "mqtt_sensor_device_info",
        "mqtt_sensor_face", "mqtt_sensor_light", "mqtt_sensor_motion", "mqtt_sensor_screen", "mqtt_use_tls",
        "mqtt_username")
    // PerformancePreferences
    keep(SettingScope.LOCAL,
        "app_start_time", "app_was_running", "auto_reload_on_crash", "auto_reload_stale_minutes",
        "battery_optimization_prompted", "crash_restore_url", "critical_heap_percent",
        "critical_ram_percent", "custom_refresh_test_time", "daily_refresh_hour", "daily_refresh_hours",
        "dashboard_telemetry_consent", "dashboard_telemetry_enabled", "diagnostics_mode_enabled",
        "emergency_recovery_enabled", "emergency_threshold_mb", "emergency_threshold_mode",
        "enhanced_logging_enabled", "hourly_heap_trend", "hourly_pss_trend", "hourly_ram_trend",
        "idle_heap_percent", "idle_ram_percent", "interaction_priority_enabled", "last_app_memory_breakdown",
        "last_app_version", "last_ha_iframe_url", "last_memory_reading_mb", "last_ram_percent",
        "last_system_meminfo", "last_webview_url", "local_ha_url", "log_webview_api_requests",
        "memory_recovery_enabled", "migration_ran_stealth_default_2_24_15", "performance_overlay_enabled",
        "performance_overlay_position", "proactive_refresh_hours", "renderer_recovery_pending",
        "restart_rtsp_on_memory_pressure", "return_home_timeout", "smart_reconnect_enabled",
        "stealth_refresh_enabled", "stealth_refresh_interval_minutes", "use_exact_alarms",
        "websocket_ping_enabled", "wifi_lock_enabled")
    // SchemaSettingsFragment
    keep(SettingScope.LOCAL,
        "sub_screen_id")
    // ScreensaverPreferences
    keep(SettingScope.DEVICE,
        "dim_brightness", "ha_media_folder", "launch_app_label", "launch_app_package", "motion_wake_mode",
        "photo_fit", "reduce_brightness_on_black", "screensaver_ha_page_path", "screensaver_mode",
        "screensaver_timeout", "screensaver_url", "show_clock", "show_date", "show_metadata",
        "slideshow_interval", "slideshow_shuffle", "slideshow_transition", "unsplash_artist_hyperlinks",
        "unsplash_query", "weather_entity_id", "weather_overlay_enabled")
    // `brightness_wake_lux` (D-027) sits with `camera_wake_threshold` and `face_wake_distance`
    // for the same reason: it is a CALIBRATION of one sensor in one room. Keeping it is obvious
    // (it is not the account's), and LOCAL rather than DEVICE because it must not travel — the
    // useful lux delta depends on this panel's sensor and its lighting, so another device
    // inheriting it would be worse than that device having no value at all.
    keep(SettingScope.LOCAL,
        "brightness_wake_lux", "sound_wake_db",
        "camera_wake_threshold", "clock_font_size", "clock_position", "clock_size", "face_wake_distance",
        "forecast_card_size", "immich_access_token", "immich_selected_albums", "immich_server_url",
        "local_photo_folder", "local_photo_folder_uri", "motion_wake_enabled", "show_preview_on_wake",
        "weather_mode",
        // RetiredPhotoSourceMigration's marker: when THIS device was moved off the deleted local-folder source. A device
        // fact, so it survives sign-out (answers "why are my photos stock photos?" for whoever signs in next).
        "retired_local_photo_source_migrated_at")
    // SleepPreferences
    keep(SettingScope.DEVICE,
        "hardware_screen_off", "inactivity_timeout", "motion_wake_for_sleep", "reduce_brightness_on_sleep",
        "resleep_timeout", "sleep_enabled", "sleep_method", "sleep_show_clock", "sleep_time", "wake_time")
    keep(SettingScope.LOCAL,
        "keep_screen_on", "launch_on_wake", "motion_wake_camera_active", "start_on_boot",
        "was_in_screen_off_mode")
    // UpdateBackend
    keep(SettingScope.LOCAL,
        "update_snooze_until", "update_tonight_pending")
    // VideoFeedPreferences
    keep(SettingScope.DEVICE,
        "video_feed_alerts_muted", "video_feed_alert_level", "video_feed_alert_level_last_on",
        "video_feed_audio_on_open", "video_feed_config_json", "video_feed_enabled",
        "video_feed_last_availability", "video_feed_layout", "video_feed_location",
        "video_feed_popups_paused", "video_feed_size", "video_feed_stream_transport")
    // VoicePreferences
    keep(SettingScope.DEVICE,
        "confirmation_tone_type", "confirmation_tone_volume", "ha_stt_engine", "ha_tts_engine",
        "ha_tts_voice", "response_handling", "voice_display_format", "voice_enabled",
        // D-274 wake beep — KEEP, same as the two confirmation_tone_* keys beside it and for
        // the same reason: it is a property of this PANEL's sounds, not of the Dashie account.
        // Signing out of a tablet in a kitchen should not silently change what that tablet
        // does when someone says the wake word.
        "wake_beep_enabled",
        // "Simple Cloud" (John 11-16) — KEEP: a property of this panel, like the wake beep. A re-sign-in should not
        // flip a tablet's Voice & AI page back to the full one.
        "voice_simple_cloud")
    keep(SettingScope.HOUSEHOLD,
        "customize_voice_pipeline", "local_engines", "local_llm_key_set", "local_llm_model", "local_llm_url",
        "local_stt_url", "local_tts_url", "local_tts_voice")
    keep(SettingScope.LOCAL,
        "brain_route_cached", "brain_route_checked_at", "cascade_aec", "cloud_share_checked_at",
        "cloud_tts_vendor", "deepgram_api_key", "hub_brand", "kiosk_agent_mode", "kiosk_retrieve_pictures",
        "mic_muted", "mww_sensitivity", "prefer_deepgram_stt", "preferred_pipeline_cached_name",
        "read_responses_aloud", "realtime_aec", "show_responses", "use_local_brain", "use_overlay_nlp",
        "voice_device_id", "voice_license_derived", "voice_license_email", "voice_license_last_check",
        "voice_license_status", "voice_pipeline_id", "voice_pipeline_mode", "voice_pipeline_name",
        "voice_trial_expiry", "voice_trial_start", "web_search_backend")
}
