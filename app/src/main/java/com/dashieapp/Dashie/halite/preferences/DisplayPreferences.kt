package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Display-related preferences for Dashie Kiosk.
 *
 * Manages:
 * - Clock format (12/24 hour)
 * - Auto-brightness settings (enabled, min, max, curve)
 * - Dashboard zoom level
 * - Low bandwidth mode (video display optimization)
 *
 * Uses the same SharedPreferences file as HalitePreferences for backward compatibility.
 */
class DisplayPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"

        // Clock & date format
        private const val KEY_USE_24_HOUR_CLOCK = "use_24_hour_clock"
        private const val KEY_DATE_FORMAT = "date_format"           // "mdy" or "dmy"
        private const val KEY_TEMPERATURE_UNIT = "temperature_unit" // "F" or "C"

        // Auto-brightness settings
        private const val KEY_AUTO_BRIGHTNESS_ENABLED = "auto_brightness_enabled"
        private const val KEY_AUTO_BRIGHTNESS_MIN = "auto_brightness_min"
        private const val KEY_AUTO_BRIGHTNESS_MAX = "auto_brightness_max"
        private const val KEY_AUTO_BRIGHTNESS_CURVE = "auto_brightness_curve"

        // UI tips (hint overlays on focused widgets)
        private const val KEY_SHOW_UI_TIPS = "show_ui_tips"

        // UI state tracking
        private const val KEY_BETA_WELCOME_SHOWN = "beta_welcome_shown"
        private const val KEY_SWIPE_TIP_SHOWN = "swipe_tip_shown"
        private const val KEY_SETUP_PENDING_STEP = "setup_pending_step"
        private const val KEY_TIMER_POSITIONS = "timer_positions"

        // Brightness response curve options
        const val BRIGHTNESS_CURVE_LINEAR = "linear"       // Default, even response
        const val BRIGHTNESS_CURVE_AGGRESSIVE = "aggressive" // Faster brightening at low lux
        const val BRIGHTNESS_CURVE_GENTLE = "gentle"       // Slower brightening

        // Dashboard zoom level (HA Dashboard widget — historic name kept)
        private const val KEY_DASHBOARD_ZOOM = "dashboard_zoom"
        const val DEFAULT_DASHBOARD_ZOOM = 100
        // Floor is 10, not 0: zoom 0 renders nothing and the shell's
        // width/height compensation (100vh / zoom) divides by zero.
        const val MIN_DASHBOARD_ZOOM = 10
        const val MAX_DASHBOARD_ZOOM = 300

        // Widget zoom level — applies to Dashie core widgets (calendar,
        // chores, rewards, locations, agenda, photos, etc.) independently
        // of HA Dashboard zoom. Default 100% per user-stated intent.
        private const val KEY_WIDGET_ZOOM = "widget_zoom"
        const val DEFAULT_WIDGET_ZOOM = 100
        const val MIN_WIDGET_ZOOM = 50
        const val MAX_WIDGET_ZOOM = 300

        // Font Size — percentage (75–200, 100 = base) applied to web widget
        // TEXT via --widget-font-scale (calendar, chores, weather, photos…).
        // Independent of zoom: grows text without changing layout. Mirrors
        // interface.widgetFontSize on the web side.
        private const val KEY_WIDGET_FONT_SIZE = "widget_font_size"
        const val DEFAULT_WIDGET_FONT_SIZE = 100
        const val MIN_WIDGET_FONT_SIZE = 75
        const val MAX_WIDGET_FONT_SIZE = 200

        // Weather card style — "dark" or "light", for the SCREENSAVER weather card.
        // Board D-026 (Atif, 09-11). It matters over PHOTOS: "photos" is the only
        // screensaver mode that never calls setDarkMode(true), so before this the
        // card sat light-on-photograph and was hard to read.
        // 🔴 DEFAULT IS DARK (John, 2026-09-21: "make it dark as the default"), which
        // is a deliberate change to how existing installs look: a light card over an
        // arbitrary photo is never the better choice, which is why weather/dim/black
        // modes already force dark. "light" is the escape hatch, not the norm.
        private const val KEY_WEATHER_CARD_STYLE = "weather_card_style"
        const val WEATHER_CARD_DARK = "dark"
        const val WEATHER_CARD_LIGHT = "light"
        const val DEFAULT_WEATHER_CARD_STYLE = WEATHER_CARD_DARK

        // ── Header text (John, 2026-10-01) ────────────────────────────────────────────────
        // What the dashboard header says: today's event/holiday line, the family name, or a
        // string the household types.
        //
        // 🔴 THESE KEYS MUST STAY IN THIS FILE, i.e. in `dashie_lite_prefs`. Their auto-sync is
        // NOT a property of the keys — it is a property of this PREFS FILE being in
        // `SettingsSyncNotifier.SYNCED_PREF_FILES`, plus their two PREF_KEY_TO_CATEGORY rows.
        // Move them to another prefs file and the rows stay, `lint:settings` stays GREEN, and
        // the sync dies silently (that gap is boarded as D-221). The notifier's own note names
        // `dashie_theme_prefs` as deliberately unwatched — which is where `animation_level`
        // lives, and why this feature does NOT copy animations' storage despite John's words.
        private const val KEY_HEADER_TEXT_MODE = "header_text_mode"
        private const val KEY_HEADER_TEXT_CUSTOM = "header_text_custom"
        const val HEADER_TEXT_EVENT_HOLIDAY = "event_holiday"
        const val HEADER_TEXT_FAMILY_NAME = "family_name"
        const val HEADER_TEXT_CUSTOM = "custom"
        const val DEFAULT_HEADER_TEXT_MODE = HEADER_TEXT_EVENT_HOLIDAY

        /**
         * 🔴 THE CANONICAL ID LIST, AND THE ONLY PLACE THESE THREE LITERALS APPEAR IN KOTLIN.
         *
         * `HeaderTextSubScreen.HEADER_TEXT_MODE_IDS` is this list, not a second copy, and the
         * picker builds its rows from it — so a value the picker can offer is always a value
         * [headerTextMode] will accept. Writing the ids again next to the labels is the
         * hand-mirror that lets a renamed id ship a row nobody can select.
         *
         * ⚠️ The cross-runtime parity gate (`check-header-text-options.mjs`, CL's) must read
         * THIS file — these `const val`s — not the sub-screen, which only references them.
         * Only the persisted IDS must agree across Kotlin / console / iOS; the LABELS are
         * per-platform (contract #16's rule, which that gate is cloned from).
         */
        val HEADER_TEXT_MODES = listOf(
            HEADER_TEXT_EVENT_HOLIDAY,
            HEADER_TEXT_FAMILY_NAME,
            HEADER_TEXT_CUSTOM
        )

        // Display Size — percentage (100–200, 100 = base) applied to NATIVE
        // chrome/overlays (sidebar, control center, music/video/timer/voice).
        // Independent of Font Size (web text) and Widget Zoom (web layout).
        // Read live by DisplaySizeScale.
        private const val KEY_DISPLAY_SIZE = "display_size"
        const val DEFAULT_DISPLAY_SIZE = 100
        const val MIN_DISPLAY_SIZE = 100
        const val MAX_DISPLAY_SIZE = 200

        // Low bandwidth mode
        private const val KEY_LOW_BANDWIDTH_MODE = "low_bandwidth_mode"
        private const val KEY_GPU_HARDWARE_LAYER = "gpu_hardware_layer_enabled"

        // Dash Menu sidebar
        private const val KEY_DASH_MENU_ENABLED = "dash_menu_enabled"
        private const val KEY_DASH_MENU_PINNED = "dash_menu_pinned"
        private const val KEY_SIDEBAR_ICON_SIZE = "sidebar_icon_size"

        // Layout mode
        private const val KEY_LAYOUT_MODE = "layout_mode"  // "single_panel" or "widgets"
        // D-017 (C): local layout choice not yet uploaded. SYNC_EXEMPT by design.
        private const val KEY_LAYOUT_MODE_PENDING_UPLOAD = "layout_mode_pending_upload"

        // Orientation lock — only meaningful in Widgets layout mode.
        // Auto follows the device sensor; the four explicit values map
        // directly to ActivityInfo.SCREEN_ORIENTATION_* flags so wall-
        // mounted devices (no usable accelerometer) can pin to a specific
        // rotation regardless of how the OS thinks the device is oriented.
        //   "landscape"         → SCREEN_ORIENTATION_LANDSCAPE   (0°)
        //   "landscape_reverse" → SCREEN_ORIENTATION_REVERSE_LANDSCAPE (180°)
        //   "portrait"          → SCREEN_ORIENTATION_PORTRAIT    (90°)
        //   "portrait_reverse"  → SCREEN_ORIENTATION_REVERSE_PORTRAIT  (270°)
        private const val KEY_ORIENTATION_LOCK = "orientation_lock"
        const val ORIENTATION_LOCK_AUTO = "auto"
        const val ORIENTATION_LOCK_LANDSCAPE = "landscape"
        const val ORIENTATION_LOCK_LANDSCAPE_REVERSE = "landscape_reverse"
        const val ORIENTATION_LOCK_PORTRAIT = "portrait"
        const val ORIENTATION_LOCK_PORTRAIT_REVERSE = "portrait_reverse"

        // Permission prompt
        private const val KEY_PERMISSION_PROMPT_DECLINED = "permission_prompt_declined"

        // Fire TV idle-kill warning dialog (Still Watching, etc.)
        private const val KEY_FIRETV_IDLE_WARNING_DISMISSED = "firetv_idle_warning_dismissed"

        // Countries that use Fahrenheit as their primary temperature unit
        private val FAHRENHEIT_COUNTRIES = setOf("US", "BS", "BZ", "KY", "PW", "MH", "FM")
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Retained for the per-device-class font-size default (WidgetFontScaling), which needs the
    // configuration's smallestScreenWidthDp + densityDpi. applicationContext so this cannot pin
    // an Activity.
    private val appContext: Context = context.applicationContext

    // ========== Clock Format ==========

    /**
     * Use 24-hour clock format throughout the app (e.g., 14:30 instead of 2:30 PM).
     * This is a universal preference that applies to screensaver clock, time pickers, etc.
     */
    var use24HourClock: Boolean
        get() = prefs.getBoolean(KEY_USE_24_HOUR_CLOCK, false)
        set(value) { prefs.edit().putBoolean(KEY_USE_24_HOUR_CLOCK, value).commit() }

    /**
     * Date format: "mdy" = "Month Day, Year", "dmy" = "Day Month Year".
     * Defaults based on device locale (US uses mdy, most other countries use dmy).
     */
    var dateFormat: String
        get() {
            val stored = prefs.getString(KEY_DATE_FORMAT, null)
            if (stored != null) return stored
            val country = java.util.Locale.getDefault().country?.uppercase()
            return if (country == "US") "mdy" else "dmy"
        }
        set(value) { prefs.edit().putString(KEY_DATE_FORMAT, value).commit() }

    /**
     * Temperature unit: "F" = Fahrenheit, "C" = Celsius.
     * Defaults based on device locale (Fahrenheit for US and a few others, Celsius elsewhere).
     */
    var temperatureUnit: String
        get() {
            val stored = prefs.getString(KEY_TEMPERATURE_UNIT, null)
            if (stored != null) return stored
            // Auto-detect from locale: only US and a handful of countries use Fahrenheit
            val country = java.util.Locale.getDefault().country?.uppercase()
            return if (country in FAHRENHEIT_COUNTRIES) "F" else "C"
        }
        set(value) { prefs.edit().putString(KEY_TEMPERATURE_UNIT, value).commit() }

    // ========== Auto-Brightness Settings ==========

    /**
     * Auto-brightness enabled (uses light sensor to adjust brightness)
     * When enabled, brightness is automatically adjusted between min and max based on ambient light
     */
    var autoBrightnessEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BRIGHTNESS_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_BRIGHTNESS_ENABLED, value).commit() }

    /**
     * Auto-brightness minimum level (0-100%)
     * Used as brightness when room is dark
     */
    var autoBrightnessMin: Int
        get() = prefs.getInt(KEY_AUTO_BRIGHTNESS_MIN, 10)
        set(value) { prefs.edit().putInt(KEY_AUTO_BRIGHTNESS_MIN, value.coerceIn(0, 100)).commit() }

    /**
     * Auto-brightness maximum level (0-100%)
     * Used as brightness when room is bright
     */
    var autoBrightnessMax: Int
        get() = prefs.getInt(KEY_AUTO_BRIGHTNESS_MAX, 100)
        set(value) { prefs.edit().putInt(KEY_AUTO_BRIGHTNESS_MAX, value.coerceIn(0, 100)).commit() }

    /**
     * Auto-brightness response curve: "linear", "aggressive", "gentle"
     * - linear: Even response across lux range (default)
     * - aggressive: Faster brightening at lower lux levels
     * - gentle: Slower brightening, stays dimmer longer
     */
    var autoBrightnessCurve: String
        get() = prefs.getString(KEY_AUTO_BRIGHTNESS_CURVE, BRIGHTNESS_CURVE_LINEAR) ?: BRIGHTNESS_CURVE_LINEAR
        set(value) { prefs.edit().putString(KEY_AUTO_BRIGHTNESS_CURVE, value).commit() }

    // ========== Dashboard Zoom ==========

    /**
     * Dashboard zoom level (50-200%, 100 = default)
     * Allows users to zoom in or out on the dashboard for better visibility on different screen sizes.
     */
    var dashboardZoom: Int
        get() = prefs.getInt(KEY_DASHBOARD_ZOOM, DEFAULT_DASHBOARD_ZOOM)
        set(value) { prefs.edit().putInt(KEY_DASHBOARD_ZOOM, value.coerceIn(MIN_DASHBOARD_ZOOM, MAX_DASHBOARD_ZOOM)).commit() }

    /**
     * Widget zoom level (50-200%, 100 = default). Applies only to Dashie
     * core widgets (calendar, chores, rewards, locations, etc.) — the HA
     * dashboard widget uses [dashboardZoom] independently.
     */
    var widgetZoom: Int
        get() = prefs.getInt(KEY_WIDGET_ZOOM, DEFAULT_WIDGET_ZOOM)
        set(value) { prefs.edit().putInt(KEY_WIDGET_ZOOM, value.coerceIn(MIN_WIDGET_ZOOM, MAX_WIDGET_ZOOM)).commit() }

    /**
     * Font Size (75–200%, 100 = default). Scales web widget TEXT via
     * --widget-font-scale without changing layout. Mirrors the web-side
     * interface.widgetFontSize; pushed to the WebView via
     * ACTION_APPLY_WIDGET_FONT_SIZE.
     */
    /**
     * 🔑 The default is PER DEVICE CLASS ([WidgetFontScaling]) — Fire ≈150, Samsung ≈120,
     * everything else 100. It is the **default argument**, so it applies only where the pref was
     * never written: a device someone deliberately set keeps its value. That is what makes this
     * satisfy John's *"I don't want 100 to be 150 on every device"* structurally rather than by
     * convention — there is no migration and nothing is rewritten.
     *
     * ⚠️ [DEFAULT_WIDGET_FONT_SIZE] is deliberately still 100 and still used by the two
     * `halitePrefs() ?: …` fallbacks (`JsBridgeDisplayDelegate.getWidgetFontSize`,
     * `MainBroadcastManager` ACTION_APPLY_WIDGET_FONT_SIZE). Those fire only when the prefs
     * provider is absent, where there is no device to classify — 100 is the unchanged direction.
     */
    var widgetFontSize: Int
        get() = prefs.getInt(KEY_WIDGET_FONT_SIZE, WidgetFontScaling.defaultFor(appContext))
        set(value) { prefs.edit().putInt(KEY_WIDGET_FONT_SIZE, value.coerceIn(MIN_WIDGET_FONT_SIZE, MAX_WIDGET_FONT_SIZE)).commit() }

    /**
     * Whether a human (or a sync) has actually written this device's font size, as opposed to it
     * resolving to the [WidgetFontScaling] default.
     *
     * 🔴 Exists for the UPLOAD path. `getWidgetFontSize()` feeds BOTH rendering (via the
     * `nativeGet` in `SETTINGS_KEY_MAP:245`) and the cloud upload payload
     * (`getCurrentDeviceSettings`) — the ACTION_APPLY broadcast fires only on *change*, never at
     * boot, so there is no second Kotlin-side path to separate them. Before this change the two
     * defaults matched (Kotlin 100 == JS `DEFAULT_FONT_PCT` 100) so a not-yet-hydrated upload wrote
     * 100 over 100 and was harmless — the *displaySize/widgetFontSize revert bug, June 2026*.
     * Making the defaults differ means a Fire could upload 150 over a stored 100 for its own
     * device row (`scope: 'device'` — one device, not the household).
     *
     * ⚠️ Reading this is NOT sufficient on its own: the upload runs on the JS side, so closing that
     * gap needs a bridge method plus a JS change, i.e. a web deploy as well as an APK. Exposed here
     * so that follow-up is additive rather than a rewrite.
     */
    val widgetFontSizeIsExplicit: Boolean
        get() = prefs.contains(KEY_WIDGET_FONT_SIZE)

    /**
     * Screensaver weather card style — [WEATHER_CARD_DARK] (default) or [WEATHER_CARD_LIGHT].
     *
     * Read at overlay construction (WeatherOverlayController.setupOverlay), so a change lands
     * the next time the screensaver activates — the right trade for a surface that is by
     * definition not on screen while the user is in Settings changing it.
     *
     * ⚠️ Unrecognised values coerce to the default rather than throwing: this string crosses the
     * cloud and a device on an older build could write something this one has never heard of.
     */
    var weatherCardStyle: String
        get() = prefs.getString(KEY_WEATHER_CARD_STYLE, DEFAULT_WEATHER_CARD_STYLE)
            ?.takeIf { it == WEATHER_CARD_DARK || it == WEATHER_CARD_LIGHT }
            ?: DEFAULT_WEATHER_CARD_STYLE
        set(value) {
            val safe = if (value == WEATHER_CARD_LIGHT) WEATHER_CARD_LIGHT else WEATHER_CARD_DARK
            prefs.edit().putString(KEY_WEATHER_CARD_STYLE, safe).commit()
        }

    /**
     * Which text the dashboard header shows: [HEADER_TEXT_EVENT_HOLIDAY] (the default and the
     * behaviour every install had before this setting existed), [HEADER_TEXT_FAMILY_NAME], or
     * [HEADER_TEXT_CUSTOM].
     *
     * 🔴 PER DISPLAY, NOT PER HOUSEHOLD (John, 2026-10-01: *"this should be per display like
     * animations"*). So a three-screen household sets this three times and the TV may differ
     * from the kitchen tablet. **Do not add a household fallback to be helpful** — that is the
     * behaviour he was offered and declined.
     *
     * ⚠️ "like animations" was his answer to a SCOPE question, not a storage instruction, and he
     * confirmed that reading. It is why this lives here rather than beside `animation_level`.
     *
     * ⚠️ Unrecognised values coerce to the default rather than throwing — same reason as
     * [weatherCardStyle]: this string crosses the cloud, so a device on a newer build can write
     * a mode this one has never heard of, and a header is not worth a crash.
     */
    var headerTextMode: String
        get() = prefs.getString(KEY_HEADER_TEXT_MODE, DEFAULT_HEADER_TEXT_MODE)
            ?.takeIf { it in HEADER_TEXT_MODES }
            ?: DEFAULT_HEADER_TEXT_MODE
        set(value) {
            val safe = if (value in HEADER_TEXT_MODES) value else DEFAULT_HEADER_TEXT_MODE
            prefs.edit().putString(KEY_HEADER_TEXT_MODE, safe).commit()
        }

    /**
     * The household's own header string, used only while [headerTextMode] is
     * [HEADER_TEXT_CUSTOM].
     *
     * 🔴 STORED VERBATIM, AND THAT IS LOAD-BEARING. The renderer's `updateFamilyName` FORMATS
     * what it is given — it strips a leading "The " and a trailing " Family" and re-wraps as
     * "The X Family", so a household typing "Smith Reunion" would read "The Smith Reunion
     * Family" on the wall (found by CL, 2026-10-01). Custom renders unformatted, so nothing on
     * this side may normalise it either. The settings dialog trims surrounding whitespace and
     * writes exactly what was typed.
     *
     * ⚠️ KEPT WHEN THE MODE CHANGES. Switching to Family-name-only and back must not destroy
     * what the household typed, which is why this is a second key rather than a payload inside
     * the mode. Empty-after-trim is a real stored value, not an error; the RENDERER decides what
     * an empty custom string shows (it falls back to the family name — the header widget's
     * standing rule is never a blank header), and this class does not second-guess it.
     */
    var headerTextCustom: String
        get() = prefs.getString(KEY_HEADER_TEXT_CUSTOM, "") ?: ""
        set(value) { prefs.edit().putString(KEY_HEADER_TEXT_CUSTOM, value).commit() }

    /**
     * Display Size (100–200%, 100 = default). Scales native chrome/overlays
     * (sidebar, control center, music/video/timer/voice) via DisplaySizeScale.
     * Native-only — does not affect the WebView.
     */
    var displaySize: Int
        get() = prefs.getInt(KEY_DISPLAY_SIZE, DEFAULT_DISPLAY_SIZE)
        set(value) { prefs.edit().putInt(KEY_DISPLAY_SIZE, value.coerceIn(MIN_DISPLAY_SIZE, MAX_DISPLAY_SIZE)).commit() }

    // ========== Low Bandwidth Mode ==========

    /**
     * Low bandwidth mode - hides video controls and loading spinners on camera/WebRTC cards.
     * Useful for low-powered tablets that can't keep up with high-resolution video streams.
     * When the decoder drops frames, native video controls (scrub bar, loading spinner) appear
     * repeatedly which is distracting. This hides those controls so the video just shows
     * the last decoded frame without the distracting UI elements.
     * Default: false (show native controls)
     */
    var lowBandwidthMode: Boolean
        get() = prefs.getBoolean(KEY_LOW_BANDWIDTH_MODE, false)
        set(value) { prefs.edit().putBoolean(KEY_LOW_BANDWIDTH_MODE, value).commit() }

    /**
     * Force the WebView's compositor to use LAYER_TYPE_HARDWARE.
     * Workaround for camera cards (Advanced Camera Card, WebRTC, etc.)
     * going blank a few seconds after page load and only repainting on
     * layout reflow. Off by default — risks rendering the dashboard
     * entirely blank on some Fire TVs / older GPUs that fail HARDWARE
     * texture allocation. Requires app restart to take effect since the
     * layer type is set during WebView init.
     */
    var gpuHardwareLayerEnabled: Boolean
        get() = prefs.getBoolean(KEY_GPU_HARDWARE_LAYER, false)
        set(value) { prefs.edit().putBoolean(KEY_GPU_HARDWARE_LAYER, value).commit() }

    // ========== Dash Menu ==========

    /**
     * Show the Dash Menu sidebar (JS-rendered icon strip on left edge).
     * Currently debug-only. Requires app restart to take effect.
     */
    var dashMenuEnabled: Boolean
        get() = prefs.getBoolean(KEY_DASH_MENU_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_DASH_MENU_ENABLED, value).commit() }

    /**
     * Whether the dash menu sidebar is pinned (always visible) or overlay (swipe to reveal).
     * Default false — unpinned (overlay) mode; user swipes to reveal.
     */
    var dashMenuPinned: Boolean
        get() = prefs.getBoolean(KEY_DASH_MENU_PINNED, false)
        set(value) { prefs.edit().putBoolean(KEY_DASH_MENU_PINNED, value).commit() }

    /**
     * Sidebar icon size multiplier: "0.75", "0.9", "1", "1.15", "1.3".
     *
     * 🔴 RETIRED 2026-09-30 (John: *"Yes - let's remove sidebar icon size"*). NOTHING READS THIS ANY
     * MORE — `SidebarScaling.effectiveMultiplier` uses a literal 1f, and the Settings row, subscreen
     * and value providers are gone. It multiplied into the same pixels as Display Size, so the sidebar
     * had two knobs and one outcome.
     *
     * The property is kept ON PURPOSE, not by omission: the bridge getter and the settings dump still
     * report it so the Console keeps its historical view, and the SETTINGS_KEY_MAP readback entry stays
     * consistent with this repo for `npm run lint:settings`. ⚠️ Do not resurrect it as a live factor
     * without reading the retirement note in DisplayPageSchema.kt first — re-reading it would strand
     * old non-default values with no UI to change them, which is why the read was removed too.
     */
    var sidebarIconSize: String
        get() = prefs.getString(KEY_SIDEBAR_ICON_SIZE, "1") ?: "1"
        set(value) { prefs.edit().putString(KEY_SIDEBAR_ICON_SIZE, value).commit() }

    /**
     * Dashboard layout mode:
     * - "widgets" — standard grid layout (layout canvas, default)
     * - "single_panel" — full-screen single widget with rotation
     * - "kiosk" — HA-only kiosk mode (switches to kiosk shell)
     * - "legacy" — old Dashboard module (pre-layout-system)
     * - "canvas" — freeform drag/drop layout designer (dev)
     */
    var layoutMode: String
        get() = prefs.getString(KEY_LAYOUT_MODE, "widgets") ?: "widgets"
        set(value) { prefs.edit().putString(KEY_LAYOUT_MODE, value).commit() }

    /**
     * **D-017 (C): this device holds a [layoutMode] choice that has not reached the cloud yet.**
     *
     * Set when the user picks a layout locally, cleared only when the upload is confirmed.
     *
     * 🔴 **THE KIOSK REFUSAL DOES NOT READ THIS FLAG — corrected 2026-09-27 (X), and the comment it
     * replaces asserted the opposite.** That comment said that while the flag is set,
     * [com.dashieapp.Dashie.halite.preferences.KioskModeWriter.shouldRefuseCloudKioskClear] "must
     * refuse a cloud clear **unconditionally**". **That reader was never built:**
     * `shouldRefuseCloudKioskClear(applyInFlight, currentMode, incomingMode)` does not take this
     * flag, and D-017 residue ① is still open.
     *
     * ✏️ **NARROWED the same evening, because the wider claim expired within hours.** This first read
     * "WRITTEN, NEVER READ", with the three writes in `SettingsCallbackWiring` named as the only code
     * touching the value. **That is no longer true and was a universal negative in a repo with
     * concurrent threads** — KS then added the kid-tablet readers (`JsBridgeSystemDelegate.kt:576`
     * and `:636` via `shouldRefusePendingUploadReplay`, plus a dashboard-ready re-dispatch at
     * `wiring/SensorComponentWiring.kt:447`) and two more writes in
     * `settings/pages/display/LayoutModeDialog.kt:121`/`:125`. **The flag now has readers.** What is
     * unchanged, and is the only claim this KDoc should ever have made, is the specific one: **the
     * KIOSK refusal keys on `applyInFlight` alone.** ⚠️ **KS's reader does NOT discharge residue ①** —
     * it says so itself at `JsBridgeSystemDelegate.kt:632-635`.
     *
     * **What ships instead, and it is BROADER:** the refusal keys on `applyInFlight`
     * (`SettingsSyncNotifier.isApplying`), so a cloud kiosk-clear is refused during ANY settings
     * apply — including a deliberate remote un-kiosk from the console or another device. That width
     * is **John's explicit call, verbatim "broad"** (`KioskModeWriter.kt:48-50`). Keying the refusal
     * on this flag instead would NARROW it, which is a behavior change **John has not been asked to
     * accept** — so the reader is a pending DECISION, not forgotten work. Board row D-017, residue ①.
     *
     * ⚠️ **Why the old comment was dangerous rather than merely stale:** the kiosk caller works by
     * accident — `currentMode == "kiosk"` is itself the evidence that a local choice was made, so
     * nothing ever needed the flag and nothing ever failed. A second caller whose current mode is
     * not self-evidencing (leaving kid mode) is the first one that would rely on a guarantee that
     * does not exist, and KS nearly built on this comment's promise in 2026-09 before reading the
     * code. **If you are about to add a reader for your own path, it does not discharge residue ①** —
     * the kiosk path still will not read it.
     *
     * 🔴 **Deliberately SYNC_EXEMPT: it describes the state of syncing, so syncing it is circular**
     * — and a synced copy could be replayed by a cloud apply onto a device whose real pending state
     * is different, which is the same class of bug D-017 already is.
     *
     * Why a flag and not a timestamp comparison: we cannot compare against the cloud without
     * reaching it, and the case that matters is precisely the one where we cannot reach it.
     */
    var layoutModePendingUpload: Boolean
        get() = prefs.getBoolean(KEY_LAYOUT_MODE_PENDING_UPLOAD, false)
        set(value) { prefs.edit().putBoolean(KEY_LAYOUT_MODE_PENDING_UPLOAD, value).commit() }

    /**
     * Orientation lock for the widgets dashboard. Only honored when
     * [layoutMode] == "widgets" — single_panel / kiosk keep the device's
     * current orientation. Values: "auto" | "landscape" | "portrait".
     */
    var orientationLock: String
        get() = prefs.getString(KEY_ORIENTATION_LOCK, ORIENTATION_LOCK_AUTO) ?: ORIENTATION_LOCK_AUTO
        set(value) { prefs.edit().putString(KEY_ORIENTATION_LOCK, value).commit() }

    // ========== UI Tips ==========

    /**
     * Show on-widget UI tip strips when a native widget is d-pad-activated
     * (e.g. "◀ ▶ next / prev · ● full screen" on the photo widget).
     * Default: true.
     */
    var showUiTips: Boolean
        get() = prefs.getBoolean(KEY_SHOW_UI_TIPS, true)
        set(value) { prefs.edit().putBoolean(KEY_SHOW_UI_TIPS, value).commit() }

    // ========== UI State ==========

    /** Beta welcome dialog shown. Default: false */
    var betaWelcomeShown: Boolean
        get() = prefs.getBoolean(KEY_BETA_WELCOME_SHOWN, false)
        set(value) { prefs.edit().putBoolean(KEY_BETA_WELCOME_SHOWN, value).commit() }

    /** Swipe tip popup shown. Default: false */
    var swipeTipShown: Boolean
        get() = prefs.getBoolean(KEY_SWIPE_TIP_SHOWN, false)
        set(value) { prefs.edit().putBoolean(KEY_SWIPE_TIP_SHOWN, value).commit() }

    /**
     * Tracks which step of the first-launch permission setup flow is pending.
     * 0 = idle, 1 = awaiting overlay return, 2 = awaiting exact alarm return, 3 = awaiting device admin return
     */
    var setupPendingStep: Int
        get() = prefs.getInt(KEY_SETUP_PENDING_STEP, 0)
        set(value) { prefs.edit().putInt(KEY_SETUP_PENDING_STEP, value).commit() }

    /** Timer overlay positions (JSON map of timer ID -> {x, y}). */
    var timerPositions: String
        get() = prefs.getString(KEY_TIMER_POSITIONS, "{}") ?: "{}"
        set(value) { prefs.edit().putString(KEY_TIMER_POSITIONS, value).commit() }

    /** User declined the device permissions prompt permanently. Can be re-enabled from API settings. */
    var permissionPromptDeclined: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_PROMPT_DECLINED, false)
        set(value) { prefs.edit().putBoolean(KEY_PERMISSION_PROMPT_DECLINED, value).commit() }

    /**
     * User checked "Don't show again" on the Fire TV idle-kill warning dialog
     * (e.g. "Still Watching" closed Dashie overnight). When true, the dialog is
     * suppressed even if a known idle-killer is detected at next onResume.
     */
    var firetvIdleWarningDismissed: Boolean
        get() = prefs.getBoolean(KEY_FIRETV_IDLE_WARNING_DISMISSED, false)
        set(value) { prefs.edit().putBoolean(KEY_FIRETV_IDLE_WARNING_DISMISSED, value).commit() }
}
