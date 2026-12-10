package com.dashieapp.Dashie.api

/**
 * What happens to the DEVICE when a setting is written over the :2323 API.
 *
 * ## Why this file exists (D-100)
 *
 * `ThatTallGuy21` (dashie-android-app #11, 2026-09-20) turned **Keep Screen On** OFF from Home
 * Assistant. The preference changed, Home Assistant reported success — and the screen stayed awake
 * for 20+ minutes against a five-minute timeout, because nothing touched the live window. His
 * workaround was to press Refresh WebView, which also resets the dashboard's audio session.
 *
 * That was not one broken key. Every remote setter wrote its preference and then did, or did not,
 * apply it according to **whether anyone had complained about that key yet**. `57c007eb`
 * (2026-07-07) fixed exactly this defect for `hideSidebar`/`hideHeader`, at the site of that
 * complaint, and left the same hole in every other key. Fixing `keepScreenOn` alone would have been
 * the third instance of one patch. John's call, 2026-09-22: fix the seam.
 *
 * ## What this table is for
 *
 * It makes the classification an ARTIFACT rather than a habit. Three consequences:
 *
 *  1. A key with no entry is a **failure**, not a default. [classOf] returns null and the caller
 *     logs a `DROP:`, so the next unapplied key is visible without a user reporting it first.
 *  2. `SettingsApplyPolicyTest` asserts every key the API accepts is classified, so adding a key
 *     without deciding this fails the build rather than shipping silently.
 *  3. The response tells the caller which happened, instead of saying "OK" to both.
 *
 * ## Classifying a new key
 *
 * Read the CONSUMER, not the setter. The question is *what holds this value while the app runs*:
 *  - something caches it in live state (a window flag, a service registration) -> [APPLIES_NOW],
 *    and the setter must actually do it;
 *  - the consumer re-reads the preference each time it acts -> [READ_ON_DEMAND];
 *  - neither -> [NOT_APPLIED], which is a defect waiting for someone to notice.
 *
 * "Should this take effect immediately or at the next cycle?" is a product question and belongs to
 * John. "Does anything read this live?" is answerable by reading the code, and is not his.
 */
enum class ApplyClass {
    /** Live state holds this; the setter re-applies it now. Effect is immediate. */
    APPLIES_NOW,

    /**
     * Nothing caches it — the consumer re-reads the preference when it next acts, so the write IS
     * the apply. Effect lands on the next screensaver / photo fetch / stream start, which is the
     * intended behaviour and not a bug. Each entry below names the consumer that makes it true.
     */
    READ_ON_DEMAND,

    /** Live state holds this and nothing re-applies it. A defect. Nothing should sit here. */
    NOT_APPLIED,
}

object SettingsApplyPolicy {

    /**
     * Every key `SettingsApiHandler` accepts. Verified at source 2026-09-22 by reading each
     * preference's consumers, not by reading the setters.
     *
     * ⚠️ AMENDED 2026-09-23 (D-117): that pass was 16 of 17 right, and the one it got wrong it got
     * wrong in the direction that hides a defect — `startUrl` was listed APPLIES_NOW, citing an
     * `ACTION_LOAD_URL` broadcast that **no receiver in the tree has ever handled**. So the HTTP
     * API answered "Start URL set to …" for a key that applied nothing, and this table was the
     * reason it sounded true.
     *
     * 🔑 **A SEND IS NOT A CONSUMER.** A `sendBroadcast` proves a message leaves; a consumer is a
     * registered receiver, an assigned callback, or a live re-read. When adding a row here, find
     * the thing that RECEIVES — and treat an absence as measured only against a control that would
     * have resolved (ACTION_HA_DISPLAY_CHANGED, ACTION_APPLY_ZOOM and ACTION_HA_CONFIG_CHANGED all
     * resolve to receivers; ACTION_LOAD_URL resolved to none, which is how it was caught).
     */
    private val POLICY: Map<String, ApplyClass> = mapOf(
        // ── APPLIES_NOW ──────────────────────────────────────────────────────────────
        "hideSidebar" to ApplyClass.APPLIES_NOW,        // ACTION_HA_DISPLAY_CHANGED -> HA page reload
        "hideHeader" to ApplyClass.APPLIES_NOW,         // same broadcast
        "hideTabs" to ApplyClass.APPLIES_NOW,           // alias of hideHeader
        "autoBrightness" to ApplyClass.APPLIES_NOW,     // setAutoBrightnessCallback -> LightSensorController
        "textScaling" to ApplyClass.APPLIES_NOW,        // ACTION_APPLY_ZOOM -> MainKioskController.applyDashboardZoom
        "rtspEnabled" to ApplyClass.APPLIES_NOW,        // onRtspToggle starts/stops the server
        "screenBrightness" to ApplyClass.APPLIES_NOW,   // setBrightness writes the system value directly
        // setStartUrlCallback -> DashieServiceManager (kiosk: loads the URL now), and the
        // HA-config broadcast -> handleHaConfigChanged (full mode: the HA widget re-reads it).
        // Both wired 2026-09-23; before that this row was false — see the amendment above.
        "startUrl" to ApplyClass.APPLIES_NOW,
        // D-100: these two were the hole. Live state holds them and nothing re-applied it.
        "keepScreenOn" to ApplyClass.APPLIES_NOW,       // FLAG_KEEP_SCREEN_ON on the live window
        "motionWakeMode" to ApplyClass.APPLIES_NOW,     // decides the camera foreground-service type

        // ── READ_ON_DEMAND — consumer named, because an unnamed one is an assumption ──
        "screensaverMode" to ApplyClass.READ_ON_DEMAND,        // HaliteScreenController.kt:497, at screensaver start
        "photoSource" to ApplyClass.READ_ON_DEMAND,            // ScreenDimmer.kt:515, at slideshow setup
        "haMediaFolder" to ApplyClass.READ_ON_DEMAND,          // HaMediaPhotoSource.kt:188, per fetch
        "screenOffMethod" to ApplyClass.READ_ON_DEMAND,        // ScreenDimmer.kt:1167, at dim time
        "rtspSoftwareEncoding" to ApplyClass.READ_ON_DEMAND,   // RtspCameraServer2.kt:286, at server start
        "startOnBoot" to ApplyClass.READ_ON_DEMAND,            // read by the boot receiver; nothing to apply
        "pin" to ApplyClass.READ_ON_DEMAND,                    // checked at unlock
    )

    /**
     * ⚠️ Known limit, recorded rather than smoothed over: READ_ON_DEMAND means the NEXT cycle reads
     * the new value. It does NOT mean a cycle already in progress switches. Changing `photoSource`
     * mid-slideshow, or `rtspSoftwareEncoding` while a stream runs, takes effect when that thing
     * next starts. Nobody has reported it and it is defensible; it is written down so the next
     * person does not rediscover it as a bug.
     */
    fun classOf(key: String): ApplyClass? = POLICY[key]

    /** Test seam: the classified key set, so a test can compare it with what the handler accepts. */
    fun classifiedKeys(): Set<String> = POLICY.keys
}
