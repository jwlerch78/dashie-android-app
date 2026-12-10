package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.settings.pages.kidtablet.createKidTabletParentFragment
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.fragments.BaseSettingsFragment
import com.dashieapp.Dashie.halite.settings.pages.checkMaTokenRole
import com.dashieapp.Dashie.halite.settings.pages.createAccountFragment
import com.dashieapp.Dashie.halite.settings.pages.calendar.createCalendarFragment
import com.dashieapp.Dashie.halite.settings.pages.sports.showYouthTeamEditor
import com.dashieapp.Dashie.halite.settings.pages.sports.createSportsFragment
import com.dashieapp.Dashie.halite.settings.pages.createBatteryChargingFragment
import com.dashieapp.Dashie.halite.settings.pages.createFamilyFragment
import com.dashieapp.Dashie.halite.settings.pages.createHomeAssistantFragment
import com.dashieapp.Dashie.halite.settings.pages.createMusicFragment
import com.dashieapp.Dashie.halite.settings.pages.createVideoFeedsFragment
import com.dashieapp.Dashie.halite.settings.pages.createPhotosFragment
import com.dashieapp.Dashie.halite.settings.pages.createScreensaverFragment
import com.dashieapp.Dashie.halite.settings.pages.stopCameraStatusPoll
import com.dashieapp.Dashie.halite.settings.pages.createVoiceAiFragment
import com.dashieapp.Dashie.halite.settings.pages.createVoiceAssistantFragment
import com.dashieapp.Dashie.halite.settings.pages.createWakeModeFragment
import com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring

/**
 * Native settings activity with iOS-style modal appearance.
 * Replaces the WebView overlay settings modal for better compatibility
 * with older WebView variants that don't render transparency correctly.
 */
class SettingsActivity : AppCompatActivity() {

    companion object {
        /** Result code: re-open Control Center after settings closes */
        const val RESULT_REOPEN_CC = RESULT_FIRST_USER
        /** Result code: open the auto-brightness settings dialog */
        const val RESULT_OPEN_BRIGHTNESS_SETTINGS = RESULT_FIRST_USER + 1
        /** Result code: close settings without re-opening Control Center (e.g. sign-in navigation) */
        const val RESULT_CLOSE_NO_CC = RESULT_FIRST_USER + 2

        /**
         * Resolve MainActivity's WebView **live, per call**. The ONE stored thing; [webViewRef]
         * below derives from it.
         *
         * ## 🔴 The field defect this exists to end (Debbie Elmer, Fire TV, 2026-08-29)
         * Calendar toggles silently never landed and the switch lied. This used to STORE a
         * `WeakReference` taken at Control-Center-open time — and on a memory-tight device the
         * dashboard WebView is collectable while Settings is in front, so `.get()` returned null,
         * the bare `?: return` at the call site swallowed it, and no JS ran, no DB write happened,
         * no toast appeared, and the switch flipped anyway. Server-side evidence: her
         * `active_calendar_ids` was frozen at 11:02:36Z while she kept toggling until 11:37.
         * Clearing the app cache could not help her — the stale list was server-side.
         *
         * ⚠️ **TWO DISTINCT MODES, and only one of them was already handled** (X, and it is the
         * trap in reading this code):
         *  1. **STALE** — the ref outlives a `recreateWebView()`. *Already handled*: the
         *     recreation path re-points it (`MainWebViewRecreation.kt`).
         *  2. **CLEARED BY GC** — no recreation happens at all; the referent is simply collected.
         *     **This is Debbie's mode**, and the re-point never runs for it. Finding the re-point
         *     and concluding "documented pattern, covered" reads the evidence correctly and is
         *     still wrong.
         *
         * A provider resolves live, so it covers BOTH modes by construction. This is the pattern
         * memory `stale_webview_refs` prescribes — *inject a `() -> WebView`, never hold the ref*
         * — and the irony worth noting is that the set-site already HAD the provider lambda in
         * hand and dereferenced it immediately into a `WeakReference`.
         */
        var webViewProvider: (() -> android.webkit.WebView?)? = null

        /** Live read of the kid-tablet DEVICE bit (KidTabletDeviceGate), set by SensorComponentWiring. Lets the
         *  Layout dialog know it is LEAVING kid mode without waiting for JS's device-mode answer. */
        var kidTabletDeviceProvider: (() -> Boolean)? = null

        /**
         * Legacy accessor — **derived**, never stored, so the ~30 call sites that still say
         * `webViewRef?.get()` now resolve live and cannot observe a collected referent.
         *
         * 📌 Deliberately left in place rather than migrated in this change: 35 call sites, 17 of
         * them bare `?: return` (the same silent-drop class as the defect above) on screens this
         * fix does not touch. Migrating them is BACKLOG 37 and wants its own reasoning per site —
         * but the CORRECTNESS half must not wait for it, so it is fixed here at the source. The
         * deprecation warning is the migration worklist.
         */
        @Deprecated(
            "Holding a WebView ref is the Debbie defect (2026-08-29). Resolve live instead.",
            ReplaceWith("webViewProvider?.invoke()")
        )
        val webViewRef: java.lang.ref.WeakReference<android.webkit.WebView>?
            get() = webViewProvider?.invoke()?.let { java.lang.ref.WeakReference(it) }

        /** Reference to the JS bridge for settings data delegate access (family, calendar) */
        var jsBridgeRef: com.dashieapp.Dashie.webview.DashieJSBridge? = null

        /** MainActivity's update controller, resolved live (the kid tablet Parents page's Software update tile). */
        var updateControllerProvider: (() -> com.dashieapp.Dashie.halite.update.DashieUpdateController?)? = null

        /** Provider for RTSP server running state (set by MainActivity before launch) */
        var isRtspRunning: (() -> Boolean)? = null

        /** Provider for RTSP server failed state (set by MainActivity before launch) */
        var hasRtspFailed: (() -> Boolean)? = null

        /** Provider for RTSP failure reason (set by MainActivity before launch) */
        var getRtspFailureReason: (() -> String?)? = null

        /** Provider for RTSP stream URL (set by MainActivity before launch) */
        var getRtspStreamUrl: (() -> String)? = null

        /** Provider for RTSP client count (set by MainActivity before launch) */
        var getRtspClientCount: (() -> Int)? = null

        /** Provider for camera preview frame (JPEG bytes from RTSP server) */
        var getCameraPreviewFrame: (() -> ByteArray?)? = null

        /** Callback to notify the power watchdog of a manual switch toggle.
         *  overrideTarget: null = normal toggle, 100 = charge to full, 5 = discharge to 5%. */
        var onPowerManualToggle: ((turnedOn: Boolean, overrideTarget: Int?) -> Unit)? = null

        // ── Power management state (mutable, updated by toggle callback + battery poll) ──
        @Volatile var powerSwitchState: Boolean = false
        @Volatile var powerSwitchReachable: Boolean? = null // null = not yet checked
        @Volatile var currentBatteryLevel: Int? = null
        @Volatile var currentBatteryCharging: Boolean? = null
    }

    /** Schema context (value provider + callbacks) — initialized once, shared across fragments */
    lateinit var schemaContext: SettingsSchemaWiring.SchemaContext
        private set

    /** Shared ViewHolder pool across all settings fragments — survives fragment swaps */
    val sharedViewPool = androidx.recyclerview.widget.RecyclerView.RecycledViewPool()

    /** Whether this was launched as a deep-link from CC (no root fragment) */
    private var isDeepLinked = false

    /** Throttle touch broadcasts to avoid flooding the main thread */
    private var lastTouchBroadcastTime = 0L
    private val TOUCH_BROADCAST_THROTTLE_MS = 500L

    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsTrace.shown("Activity/SettingsActivity intent.navigate_to=${intent?.getStringExtra("navigate_to")}")
        val onCreateToken = SettingsProfiler.start("Activity.onCreate (total)")

        // Apply dark mode preference before super.onCreate so DayNight theme is correct
        // Uses AppCompat variant since SettingsActivity extends AppCompatActivity
        SettingsProfiler.measure("Activity.applyDarkMode") {
            com.dashieapp.Dashie.devicecontrols.DarkModeManager.applyStoredPreferenceAppCompat(this)
        }
        SettingsProfiler.measure("Activity.super.onCreate") {
            super.onCreate(savedInstanceState)
        }
        // Before any exit below (denied PIN, feature gate, missing page) can finish() without a result.
        SettingsReturnTarget.markEntry(this)

        // Allow settings to show over the *Android lockscreen* (same as
        // MainActivity) — unrelated to the kiosk lockSettings PIN gate below.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }

        // Inflate layout and start slide animation FIRST for immediate visual feedback
        SettingsProfiler.measure("Activity.setContentView") {
            setContentView(R.layout.activity_settings)
        }
        SettingsLiveTheme.remember(this)  // D-627: so a live dark flip can re-theme the open sheet (SettingsLiveTheme.kt)

        chrome.enableImmersiveMode()

        // Handle backdrop click to close
        val rootView = findViewById<View>(R.id.settingsRoot)
        rootView.setOnClickListener { finishWithReopenCC() }
        rootView.isFocusable = false

        // Prevent clicks on container from closing
        val containerView = findViewById<View>(R.id.settingsContainer)
        containerView.setOnClickListener { }
        containerView.isFocusable = false

        // Kiosk lock (lockSettings): SettingsActivity is Intent-reachable from
        // many callers (credit prompt "Use local voice", calendar reauth pill,
        // music sign-in, JS bridge, CC cards) — guard on entry so every path,
        // including ones added later, is covered. Within the LockGate grace
        // window (e.g. the Control Center just prompted) this passes
        // synchronously. While the PIN prompt is up, the content stays hidden
        // behind the dimmed backdrop; cancel/failure closes the activity.
        // A Settings entry another gate already paid for (the kid tablet's parent page) is used up HERE, once.
        // D-530: in Dashie Kids this activity IS the parent area, so its entry asks the household PIN (KidsParentsEntry).
        // C (KS 11-20): in Kids, this page closes when the app leaves the screen (KidsParentsCloseOnLeave). Registered BEFORE
        // the entry decision, which may mark the session verified.
        com.dashieapp.Dashie.halite.lock.KidsParentsCloseOnLeave.entered(this)
        val entry = com.dashieapp.Dashie.halite.lock.KidsParentsEntry.decide(this, restored = savedInstanceState != null)
        val lockGatePassed = entry == com.dashieapp.Dashie.halite.lock.KidsParentsEntry.Decision.ENTER
        if (!lockGatePassed) {
            containerView.visibility = View.INVISIBLE
            val show = {
                containerView.visibility = View.VISIBLE
                if (savedInstanceState == null) {
                    chrome.animateContainerIn()
                }
            }
            if (entry == com.dashieapp.Dashie.halite.lock.KidsParentsEntry.Decision.ASK_KID_PIN) {
                com.dashieapp.Dashie.halite.lock.KidsParentsEntry.askKidPin(this, onDenied = { finish() }, onAllowed = show)
            } else com.dashieapp.Dashie.halite.LockGate.requirePin(
                this,
                onDenied = { finish() }
            ) { show() }
        }

        // Match Control Center sizing
        chrome.applyResponsiveLayout()

        // Start slide animation immediately — heavy init happens during the animation
        if (savedInstanceState == null && lockGatePassed) {
            chrome.animateContainerIn()
        }

        // Initialize schema wiring (maps setting keys → SharedPreferences)
        // Runs while slide animation is playing so the delay is masked
        schemaContext = SettingsProfiler.measure("SchemaWiring.create (all prefs + registration)") {
            SettingsSchemaWiring.create(this)
        }

        // Load initial fragment (schemaContext is now ready).
        // SettingsActivity is only ever launched deep-linked from Control Center with a
        // navigate_to extra. Finish defensively if that contract is ever broken.
        if (savedInstanceState == null) {
            val navigateTo = intent?.getStringExtra("navigate_to")
            if (navigateTo == null) {
                finish()
                return
            }
            isDeepLinked = true
            navigateToPage(navigateTo)
        }

        SettingsProfiler.end(onCreateToken)

        // Measure time from onCreate to first frame drawn
        val firstFrameToken = SettingsProfiler.start("Activity.onCreate → firstFrame")
        window.decorView.post {
            SettingsProfiler.end(firstFrameToken)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Re-declared per intent, so an earlier dashboard launch cannot leak into a Control Center one.
        setResult(SettingsReturnTarget.closeResult(intent))

        val navigateTo = intent?.getStringExtra("navigate_to") ?: return

        // Clean up any running polls from the previous page
        stopCameraStatusPoll()

        // Clear back stack so back from the new page closes settings
        supportFragmentManager.popBackStackImmediate(
            null,
            androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
        )

        isDeepLinked = true
        navigateToPage(navigateTo)
    }

    /**
     * Some feature pages stay reachable even when the synced feature-visibility
     * cache marks them hidden. Voice & AI is a *core* feature in HA-only kiosk
     * mode (HA voice assistant, timers, HA control) — the `ai_voice` tier gate
     * only makes sense for cloud accounts. So don't block it when HA is
     * configured or the device has alpha access. Mirrors the requiresHaOrAlpha
     * rule in the JS settings menu, and is robust against a stale/never-synced
     * feature cache (e.g. a kiosk device that last synced as a non-alpha tier).
     */
    private fun isFeatureGateBypassed(
        navigateTo: String,
        featurePrefs: com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
    ): Boolean {
        if (navigateTo != "voice_ai") return false
        val haConfigured = com.dashieapp.Dashie.halite.preferences.HaConfigured.of(
            com.dashieapp.Dashie.halite.HalitePreferences(this).connection)
        // Cloud Voice/AI moved alpha→beta (2026-07-03 access-tier restructure) → beta+ bypasses.
        val isBeta = featurePrefs.hasBetaAccess()
        return haConfigured || isBeta
    }

    /**
     * Navigate to a deep-linked settings page by tag name.
     * Used by both onCreate() and onNewIntent().
     */
    private fun navigateToPage(navigateTo: String) {
        SettingsTrace.shown("SettingsActivity/navigate_to=$navigateTo")
        // Dashie Kids FIRST: a deep link opens only the Parents page, so no HA or other family page is reachable.
        if (com.dashieapp.Dashie.halite.settings.pages.kidtablet.refuseKidsDeepLink(this, navigateTo)) return

        // Alpha pages FIRST, on the shared decision (AlphaSurfaces via SettingsPageGate). The isHidden map below
        // fails open, so it cannot be the gate for an alpha page (release gate, O -3d 2026-09-14).
        val gatePrefs = com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(this)
        val gateConn = com.dashieapp.Dashie.halite.HalitePreferences(this).connection
        val haConfigured = com.dashieapp.Dashie.halite.preferences.HaConfigured.of(gateConn)
        SettingsPageGate.refusal(navigateTo, gatePrefs.accessLevel, haConfigured)?.let { reason ->
            android.util.Log.w("SettingsActivity", "DROP: SETTINGS deep link '$navigateTo' refused - $reason")
            android.widget.Toast.makeText(this, "Feature not available", android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Reject deep-links to features the JS featureAccessService has
        // told us are hidden for this user (rollout-status / access-level
        // gates — e.g. Locations / Ask Dashie for default beta users).
        // Defense for direct intent routing; the Control Center already
        // omits these cards. See §1.6 of cloud beta plan.
        // Map page tag → JS feature_id. Tags not in this map are not
        // gated by feature visibility (e.g. account, preferences, advanced).
        val featureIdForPage: String? = when (navigateTo) {
            "calendar" -> "calendar"
            "photos" -> "photos"
            "chores_rewards" -> "chores"
            "locations" -> "gps"
            "voice_ai" -> "ai_voice"
            "video_feeds" -> "video_feeds"
            // "sports" is NOT here: SettingsPageGate (above) refuses it on the positive alpha decision.
            else -> null
        }
        if (featureIdForPage != null) {
            val featurePrefs = com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(this)
            if (featurePrefs.isHidden(featureIdForPage) && !isFeatureGateBypassed(navigateTo, featurePrefs)) {
                android.widget.Toast.makeText(
                    this,
                    "Feature not available",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                finish()
                return
            }
        }

        // The game card's "Add as kids' team" (sports-youth-new:<calendar>): the Sports page as the root, then the
        // existing Add-a-team editor on top with that calendar ticked — so Save and Back land on the team list,
        // exactly as if the household had walked there. Gated above as the Sports page (SettingsSubScreenLinks.pageOf).
        SettingsSubScreenLinks.youthNewCalendarId(navigateTo)?.let { calendarId ->
            showFragment(createSportsFragment(), SettingsPageGate.PAGE_SPORTS, addToBackStack = false)
            showYouthTeamEditor(null, prefillCalendarId = calendarId.ifEmpty { null })
            return
        }

        val fragment = when (navigateTo) {
            "voice_ai" -> createVoiceAiFragment()
            "voice_assistant" -> createVoiceAssistantFragment()
            "preferences" -> com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment.create(
                schemaProvider = com.dashieapp.Dashie.halite.settings.schemas.PreferencesPageSchema::create,
                valueProvider = schemaContext.valueProvider,
                callbackRegistry = schemaContext.callbackRegistry
            )
            "home_assistant" -> createHomeAssistantFragment()
            // Deep-link straight to the URL config fragment (skipping the
            // parent HA settings page). Reserved for callers that want
            // to drop the user directly into URL setup.
            "home_assistant_url" -> com.dashieapp.Dashie.halite.settings.fragments.SettingsHaUrlFragment()
            "music" -> createMusicFragment()
            "photos" -> createPhotosFragment()
            "camera" -> createCameraFragment()
            "battery_charging" -> createBatteryChargingFragment()
            "connections" -> createConnectionsFragment()
            "video_feeds" -> createVideoFeedsFragment()
            "screensaver" -> createScreensaverFragment()
            "sleep" -> createSleepFragment()
            "advanced" -> createAdvancedFragment()
            "account" -> createAccountFragment()
            "display" -> createDisplayFragment()
            "locations" -> createLocationsFragment()
            "chores_rewards" -> createChoresRewardsFragment()
            "family" -> createFamilyFragment()
            "calendar" -> createCalendarFragment()
            "sports" -> createSportsFragment()
            "smart_home" -> com.dashieapp.Dashie.halite.settings.fragments.SmartHomeFragment()
            // The kid tablet's parent page (KS 10-13) - opened only by openKidTabletParent(), after the household PIN.
            com.dashieapp.Dashie.halite.settings.schemas.KidTabletParentSchema.PAGE_ID ->
                createKidTabletParentFragment()
            // A sub-screen deep link (the header chooser's "Change default theme" → "display-theme").
            in SettingsSubScreenLinks.DISPLAY -> createDisplaySubScreenFragment(navigateTo)
            // Standing rule 2 — no silent drops. Falling through here launches the Activity and
            // returns with no fragment: a BLANK page, which reads as a rendering bug rather than
            // a missing routing row. Gated statically by `lint:cc-card-routing` (contract 106).
            else -> {
                android.util.Log.w("SettingsActivity",
                    "DROP: no fragment for page '$navigateTo' — the Activity opened and will show " +
                        "nothing. Add the branch, and check all four Control Center routing rows.")
                return
            }
        }
        showFragment(fragment, navigateTo, addToBackStack = false)
    }


    /** Cached MA user display names (ma_user_id → display_name) for music profile UI */
    internal var maUserNames: Map<String, String> = emptyMap()
    /** Current MA token user info (checked on music page load) */
    internal var maCurrentUserName: String? = null
    internal var maIsAdmin: Boolean? = null  // null = still checking

    internal var cameraStatusPollHandler: android.os.Handler? = null
    internal var cameraStatusPollRunnable: Runnable? = null

    // ── Family (JS bridge-backed) ───────────────────────────────────

    /** In-memory cache of family members loaded from Supabase via JS bridge */
    internal var familyMembers: List<com.dashieapp.Dashie.halite.settings.data.FamilyMember> = emptyList()
    internal var familyLoading: Boolean = true

    /** Currently editing member ID (null = adding new member) */
    internal var editingMemberId: String? = null

    // ── Calendar (JS bridge-backed) ────────────────────────────────

    internal var calendarAccounts: List<com.dashieapp.Dashie.halite.settings.data.CalendarAccount> = emptyList()
    internal var calendarLoading: Boolean = true

    /** Writable calendars for the Sports games-calendar picker, pushed up from JS (row 107). */
    internal var sportsCalendars: List<com.dashieapp.Dashie.halite.settings.pages.sports.WritableCalendar> = emptyList()

    /** True between asking JS for the list and the answer landing. Distinguishes "still loading"
     *  from a genuine "you have no writable calendars" — they render identically otherwise. */
    internal var sportsLoading: Boolean = true

    /**
     * The roster version the DASHBOARD JS speaks, as last answered by `dashieSports.rosterVersion()`.
     *
     * 🔴 **STARTS AT 0, AND THAT DEFAULT IS THE SAFE ONE.** 0 means "not answered yet", which is
     * treated exactly like old JS: a toggle carrying anything the pre-v2 filter would strip is
     * refused until a real version lands. Defaulting to [SportsRoster.VERSION] would make the
     * window between opening the page and the answer arriving a window in which a household's
     * youth teams can be silently deleted — the failure is unobservable afterwards, because old JS
     * still answers `ok:true`.
     */
    internal var sportsJsRosterVersion: Int = 0

    /** Team catalogue for the picker, pushed up from JS (row 107). */
    internal var sportsLeagues: List<Pair<String, String>> = emptyList()
    internal var sportsTeams: Map<String, List<com.dashieapp.Dashie.halite.settings.pages.sports.CatalogueTeam>> = emptyMap()
    internal var sportsGroups: Map<String, List<String>> = emptyMap()

    /** True between asking JS for the catalogue and the answer landing — kept separate from
     *  [sportsLoading] so the two Sports screens cannot show each other's spinner. */
    internal var sportsTeamsLoading: Boolean = true

    /** Teams whose Google team calendar the household already has but does not follow (2026-09-16).
     *  Empty until JS answers, and empty is also every failure's answer — the section simply does
     *  not render, which is why `loadDetectedTeamsFromJs` logs which case it was. */
    internal var sportsDetected: List<com.dashieapp.Dashie.halite.settings.pages.sports.DetectedTeam> = emptyList()


    // ── Categorize & Assign ────────────────────────────────────────

    /** Assignment types, tags, display names, and color overrides for the categorization screen */
    internal var calendarAssignmentTypes: MutableMap<String, String> = mutableMapOf()
    internal var calendarTags: MutableMap<String, List<String>> = mutableMapOf()
    internal var calendarDisplayNames: MutableMap<String, String> = mutableMapOf()
    internal var calendarColorOverrides: MutableMap<String, String> = mutableMapOf()

    internal var categorizeDataLoading = true


    // ── Sleep / Wake ─────────────────────────────────────────────────────

    /**
     * Navigate to a new fragment with slide animation.
     */
    fun showFragment(
        fragment: Fragment,
        tag: String,
        addToBackStack: Boolean = true
    ) {
        val token = SettingsProfiler.start("showFragment($tag)")
        SettingsTrace.shown("SettingsActivity.showFragment/${fragment::class.simpleName} tag=$tag")

        val transaction = supportFragmentManager.beginTransaction()

        if (addToBackStack) {
            transaction.setCustomAnimations(
                R.anim.settings_slide_in_right,
                R.anim.settings_slide_out_left,
                R.anim.settings_slide_in_left,
                R.anim.settings_slide_out_right
            )
            transaction.addToBackStack(tag)
        }

        transaction.replace(R.id.settingsFragmentContainer, fragment, tag)
        transaction.commit()

        SettingsProfiler.end(token)
    }

    /**
     * Navigate to a schema-driven settings page.
     */
    fun showSchemaPage(
        schemaProvider: () -> com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema,
        tag: String
    ) {
        val fragment = com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment.create(
            schemaProvider = schemaProvider,
            valueProvider = schemaContext.valueProvider,
            callbackRegistry = schemaContext.callbackRegistry
        )
        showFragment(fragment, tag)
    }

    /**
     * Navigate back to the previous fragment.
     * Delegates to the current fragment's navigateBack() so it can intercept
     * (e.g. to show a reload prompt after URL/display changes).
     * Returns true if there was a fragment to go back to.
     */
    /**
     * Navigate back, delegating to the current fragment's navigateBack() so it can
     * intercept (e.g. to show a reload prompt). Called by hardware back key.
     */
    fun navigateBack(): Boolean {
        val current = supportFragmentManager.findFragmentById(R.id.settingsFragmentContainer)
        if (supportFragmentManager.backStackEntryCount > 0) {
            if (current is BaseSettingsFragment) {
                current.navigateBack()
            } else {
                supportFragmentManager.popBackStack()
            }
            return true
        }
        // Deep-linked (no back stack) — still let the fragment intercept
        if (isDeepLinked && current is BaseSettingsFragment) {
            current.navigateBack()
            return true
        }
        return false
    }

    /**
     * Pop the back stack directly, bypassing fragment interception.
     * Used by BaseSettingsFragment.navigateBack() to avoid infinite recursion.
     */
    fun popBackStackDirect(): Boolean {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            return true
        }
        return false
    }

    /**
     * Check if we can navigate back (not at root).
     */
    fun canNavigateBack(): Boolean = supportFragmentManager.backStackEntryCount > 0

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (!navigateBack()) {
                    finishWithReopenCC()
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Use navigateBack() instead")
    override fun onBackPressed() {
        if (!navigateBack()) {
            finishWithReopenCC()
        }
    }

    /**
     * Finish settings and signal MainActivity to re-open the Control Center.
     * Checks if any visible fragment has an exit interceptor (e.g. reload prompt).
     */
    fun finishWithReopenCC() {
        // Check the current fragment and any in the back stack for exit interceptors
        val current = supportFragmentManager.findFragmentById(R.id.settingsFragmentContainer)
        if (current is com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment &&
            current.interceptExit()) return

        // Also check fragments in the back stack (e.g. HA page while on URL sub-screen)
        for (fragment in supportFragmentManager.fragments) {
            if (fragment !== current &&
                fragment is com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment &&
                fragment.interceptExit()) return
        }

        doFinishWithReopenCC()
    }

    /**
     * Actually finish with reopen CC result (no interceptor check).
     */
    fun doFinishWithReopenCC() {
        // The Control Center result unless the caller declared the dashboard (SettingsReturnTarget).
        setResult(SettingsReturnTarget.closeResult(intent))
        chrome.animateContainerOut { finish() }
    }

    /**
     * Finish settings and signal MainActivity to show the brightness settings dialog.
     */
    fun finishWithBrightnessSettings() {
        setResult(RESULT_OPEN_BRIGHTNESS_SETTINGS)
        chrome.animateContainerOut { finish() }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        SettingsLiveTheme.onConfigurationChanged(this, newConfig)  // D-627; night changes only, rotation is a no-op
    }

    override fun onResume() {
        super.onResume()
        chrome.enableImmersiveMode()
        // Complete pending music enable after returning from MA login
        com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring.checkPendingMusicEnable(
            com.dashieapp.Dashie.halite.HalitePreferences(this), this
        )
        // Complete pending Immich login after returning from ImmichLoginActivity
        com.dashieapp.Dashie.halite.settings.schema.SettingsSchemaWiring.checkPendingImmichLogin(
            com.dashieapp.Dashie.halite.HalitePreferences(this), this
        )
        // Re-check MA token role (e.g., after returning from MA re-login)
        checkMaTokenRole()
    }

    /** Modal sizing, slide in/out, immersive mode: [SettingsActivityChrome] (KS 11-21, the size budget). */
    private val chrome = SettingsActivityChrome(this)

    /**
     * Reset the screensaver/sleep timer on any touch activity.
     * This prevents the screen from dimming while the user is interacting with settings.
     */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            // Throttle broadcast to avoid flooding MainActivity with evaluateJavascript calls
            val now = System.currentTimeMillis()
            if (now - lastTouchBroadcastTime >= TOUCH_BROADCAST_THROTTLE_MS) {
                lastTouchBroadcastTime = now
                sendBroadcast(
                    Intent("com.dashieapp.Dashie.ACTION_RESET_TIMER").apply {
                        setPackage(packageName)
                    }
                )
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        stopCameraStatusPoll()
        // 🔴 BOUND THE HOLD. [webViewProvider] is a lambda that captures MainActivity (its
        // `webView` is a property, so `{ webView }` captures `this@MainActivity`), and this is a
        // COMPANION field — i.e. static. Leaving it set outlives Settings and pins MainActivity
        // and its WebView forever, which on a memory-tight Fire TV is both a leak and an irony:
        // it would worsen the memory pressure whose consequence we are fixing.
        //
        // ⚠️ The `WeakReference` this replaced was NOT sloppiness — it was what kept this static
        // from leaking the Activity, and it self-cleared as a side effect. Swapping it for a
        // strong provider without bounding the lifetime traded a null-ref bug for a leak. Holding
        // strongly FOR THE SETTINGS SESSION is the intended behaviour (it is exactly what makes a
        // toggle unable to fail mid-session); holding beyond it is not.
        SettingsActivity.webViewProvider = null
        com.dashieapp.Dashie.halite.lock.KidsParentsCloseOnLeave.left(this)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        // Suppress default activity transition — we animate the container ourselves
        overridePendingTransition(0, 0)
    }

}
