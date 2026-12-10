package com.dashieapp.Dashie.halite.settings.schema

import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.dashieapp.Dashie.halite.settings.adapters.SettingsAppearance
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsProfiler
import com.dashieapp.Dashie.halite.settings.SettingsTrace
import com.dashieapp.Dashie.halite.settings.fragments.BaseSettingsFragment
import com.dashieapp.Dashie.halite.settings.items.SettingsItem

/**
 * Fragment that renders a [SettingsPageSchema] (or [SubScreenSchema]) into the
 * existing RecyclerView-based settings UI.
 *
 * Converts schema items → [SettingsItem] list, delegates reads/writes to
 * [SettingsValueProvider], evaluates conditions via [ConditionEvaluator],
 * and fires side-effects via [SettingsCallbackRegistry].
 *
 * Usage:
 * ```kotlin
 * SchemaSettingsFragment.create(
 *     schemaProvider = { DisplayPageSchema.create() },
 *     valueProvider = valueProvider,
 *     callbackRegistry = callbackRegistry
 * )
 * ```
 */
class SchemaSettingsFragment : BaseSettingsFragment() {

    companion object {
        private const val TAG = "SchemaSettings"
        private const val ARG_SUB_SCREEN_ID = "sub_screen_id"

        /**
         * Create a fragment for a top-level schema page.
         *
         * @param navigationCallback Optional handler for navigation targets not found
         *   in the schema's sub-screens (e.g. custom fragments). Return true if handled.
         * @param backNavigationInterceptor Optional handler called before back navigation.
         *   Return true if the interceptor handled it (e.g. showed a dialog); false to proceed normally.
         */
        fun create(
            schemaProvider: () -> SettingsPageSchema,
            valueProvider: SettingsValueProvider,
            callbackRegistry: SettingsCallbackRegistry,
            navigationCallback: ((String) -> Boolean)? = null,
            backNavigationInterceptor: (() -> Boolean)? = null,
            toggleCallback: ((settingKey: String, newValue: Boolean) -> Unit)? = null,
            appearance: SettingsAppearance = SettingsAppearance.DEFAULT
        ): SchemaSettingsFragment {
            return SchemaSettingsFragment().apply {
                this.schemaProvider = schemaProvider
                this.valueProvider = valueProvider
                this.callbackRegistry = callbackRegistry
                this.navigationCallback = navigationCallback
                this.backNavigationInterceptor = backNavigationInterceptor
                this.toggleCallback = toggleCallback
                this.pageAppearance = appearance
            }
        }

        /**
         * Create a fragment for a sub-screen within a schema page.
         *
         * @param navigationCallback the same optional handler [create] takes. 🔴 EVERY caller must pass the
         *   page's own handler — the default is null, and a sub-screen holding null makes each `ext:` row on it
         *   draw, take a tap, and do nothing. THREE routes reach a sub-screen and each lost it in turn: the deep
         *   link (fixed 2026-09-17, Y) and the in-page tap (fixed 2026-09-30, after John found the theme
         *   preview dead). `SubScreenNavigationCallbackTest` holds the in-page route; a new route is not covered
         *   by it, so pass the handler when you add one.
         */
        fun createSubScreen(
            schemaProvider: () -> SettingsPageSchema,
            subScreenId: String,
            valueProvider: SettingsValueProvider,
            callbackRegistry: SettingsCallbackRegistry,
            navigationCallback: ((String) -> Boolean)? = null
        ): SchemaSettingsFragment {
            return SchemaSettingsFragment().apply {
                this.schemaProvider = schemaProvider
                this.valueProvider = valueProvider
                this.callbackRegistry = callbackRegistry
                this.navigationCallback = navigationCallback
                arguments = Bundle().apply {
                    putString(ARG_SUB_SCREEN_ID, subScreenId)
                }
            }
        }
    }

    // Injected dependencies (set via create() factory methods)
    private lateinit var schemaProvider: () -> SettingsPageSchema
    private lateinit var valueProvider: SettingsValueProvider
    private lateinit var callbackRegistry: SettingsCallbackRegistry
    private var navigationCallback: ((String) -> Boolean)? = null

    /**
     * The external `ext:` handler this fragment holds, for tests only.
     *
     * Exposed because the defect it guards is an ABSENT constructor argument: a child built without the
     * parent's handler is indistinguishable from a correct one until a user taps a row on a real device.
     * Identity (`assertSame`) is the assertion that matters — "non-null" would pass on a handler that
     * happened to be built locally and answered nothing.
     */
    @androidx.annotation.VisibleForTesting
    internal fun navigationCallbackOrNull(): ((String) -> Boolean)? = navigationCallback
    private var backNavigationInterceptor: (() -> Boolean)? = null
    /** Set by [create] only: a sub-screen or picker opened from this page keeps today's look (structure, pickers [R]). */
    private var pageAppearance: SettingsAppearance = SettingsAppearance.DEFAULT
    override val appearance: SettingsAppearance get() = pageAppearance
    private var toggleCallback: ((settingKey: String, newValue: Boolean) -> Unit)? = null

    private val conditionEvaluator by lazy { ConditionEvaluator(valueProvider) }

    // Listener for runtime-updated pref keys written outside the settings UI
    // (e.g. MQTT connection status updated by DashieMqttService). Only attached
    // while the fragment is visible; refreshes the current screen on change.
    private var runtimePrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val isInitialized: Boolean
        get() = ::schemaProvider.isInitialized

    private val schema: SettingsPageSchema
        get() = schemaProvider()

    private val subScreenId: String?
        get() = arguments?.getString(ARG_SUB_SCREEN_ID)

    override val title: String
        get() {
            if (!isInitialized) return "Settings"
            val screenId = subScreenId
            return if (screenId != null) {
                schema.subScreens[screenId]?.title ?: schema.title
            } else {
                schema.title
            }
        }

    /** Hide the nav-bar "Done" when the schema opts out (data-entry forms — D.30). */
    override val showDoneButton: Boolean
        get() = if (isInitialized) !schema.hideDoneButton else true

    /**
     * Give "Done" the meaning the schema declares: a registered callback (a form's save), or
     * [SettingsPageSchema.DONE_BACK] for *finished with this page*. Null ⇒ close Settings, as before.
     *
     * 🔴 DONE_BACK IS HANDLED HERE AND NEVER LOOKED UP IN THE REGISTRY — popping is the fragment's own job, so a
     * sub-screen needs no page-specific code to make Done mean back. An id that is neither the sentinel nor a
     * registered name is a `DROP:` and falls back to closing Settings, because a Done that does nothing at all
     * is the worst of the three outcomes: the household presses it, nothing happens, and nothing says why.
     */
    override val doneButtonAction: (() -> Unit)?
        get() {
            if (!isInitialized) return null
            val action = schema.doneButtonAction ?: return null
            if (action == SettingsPageSchema.DONE_BACK) return { navigateBack() }
            if (!callbackRegistry.has(action)) {
                Log.w(TAG, "DROP: doneButtonAction '$action' is not registered on '${schema.id}'; Done closes Settings")
                return null
            }
            return { callbackRegistry.invoke(action) }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        if (!isInitialized) {
            // Fragment was recreated by the system after process death —
            // schemaProvider was never re-injected. Pop back to avoid crash.
            Log.w(TAG, "schemaProvider not initialized (process death recreation), popping fragment")
            parentFragmentManager.popBackStack()
            return
        }
        SettingsTrace.shown("SchemaFragment/schema.id=${schema.id} subScreen=${subScreenId ?: "(root)"}")
        super.onViewCreated(view, savedInstanceState)
        // Once per opening, not per onResume: a permission dialog pauses and resumes the fragment.
        if (savedInstanceState == null) currentSubScreen()?.onShown?.let { callbackRegistry.invoke(it) }
    }

    private fun currentSubScreen(): SubScreenSchema? = subScreenId?.let { schema.subScreens[it] }

    /** SubScreenSchema.refreshEveryMs: re-read live values while visible; stopped in onPause. */
    private val liveRefresh = object : Runnable {
        override fun run() {
            val every = if (isInitialized) currentSubScreen()?.refreshEveryMs ?: 0 else 0
            if (every <= 0) return
            refreshItems()
            view?.postDelayed(this, every)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isInitialized) return
        // Listen for MQTT status updates written by DashieMqttService so the
        // Connection Status row refreshes live instead of only on re-entry.
        val prefs = requireContext().getSharedPreferences("dashie_lite_prefs", android.content.Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "mqtt_last_status" || key == "mqtt_last_error") {
                view?.post { if (isInitialized) refreshItems() }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        runtimePrefsListener = listener
        currentSubScreen()?.refreshEveryMs?.takeIf { it > 0 }?.let { view?.postDelayed(liveRefresh, it) }
    }

    override fun onPause() {
        view?.removeCallbacks(liveRefresh)
        runtimePrefsListener?.let {
            requireContext().getSharedPreferences("dashie_lite_prefs", android.content.Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(it)
        }
        runtimePrefsListener = null
        super.onPause()
    }

    override fun getItems(): List<SettingsItem> {
        if (!isInitialized) return emptyList()
        val screenName = subScreenId ?: schema.title
        val sections = SettingsProfiler.measure("Schema.getSections($screenName)") {
            getSectionsForCurrentScreen()
        }
        return SettingsProfiler.measure("Schema.buildItemList($screenName, ${sections.size} sections)") {
            buildItemList(sections)
        }
    }

    private fun getSectionsForCurrentScreen(): List<SettingsSection> {
        val screenId = subScreenId
        return if (screenId != null) {
            schema.subScreens[screenId]?.sections ?: emptyList()
        } else {
            schema.sections
        }
    }

    /** Sections → rows. Moved to [SchemaItemMapper] (KS 11-21, the size budget); this fragment only supplies its fields. */
    private val itemMapper by lazy { SchemaItemMapper(valueProvider, conditionEvaluator) { context } }

    private fun buildItemList(sections: List<SettingsSection>): List<SettingsItem> = itemMapper.buildItemList(sections)

    // ── Event handlers ──────────────────────────────────────────────────

    override fun handleItemClick(item: SettingsItem) {
        // A dialogMode TextInput is emitted as a Navigation SettingsItem
        // so the adapter renders it like a chevron row; route the click to
        // the input-dialog handler instead of standard navigation.
        if (item is SettingsItem.Navigation) {
            val schemaItem = findSchemaItem(item.id)
            if (schemaItem is SchemaItem.TextInput && schemaItem.dialogMode) {
                showTextInputDialog(schemaItem)
                return
            }
        }
        when (item) {
            is SettingsItem.Navigation -> handleNavigationClick(item.id)
            is SettingsItem.Action -> handleActionClick(item.id)
            is SettingsItem.Picker -> handlePickerClick(item)
            is SettingsItem.Checkmark -> handleCheckmarkClick(item)
            else -> Log.d(TAG, "Unhandled click: ${item.id}")
        }
    }

    /**
     * Show a pop-up text entry dialog for a TextInput with dialogMode=true.
     * Mirrors PickerSubScreenFragment.showCustomInputDialog.
     */
    private fun showTextInputDialog(schemaItem: SchemaItem.TextInput) {
        val ctx = context ?: return
        val current = valueProvider.getString(schemaItem.settingKey) ?: ""

        val dialogView = layoutInflater.inflate(R.layout.dialog_input, null)
        dialogView.findViewById<TextView>(R.id.dialogTitle).text =
            schemaItem.dialogTitle ?: schemaItem.label

        val inputField = dialogView.findViewById<EditText>(R.id.dialogInput)
        inputField.inputType = when (schemaItem.inputType) {
            "number" -> InputType.TYPE_CLASS_NUMBER
            "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else -> InputType.TYPE_CLASS_TEXT
        }
        schemaItem.placeholder?.let { inputField.hint = it }
        if (current.isNotEmpty()) {
            inputField.setText(current)
            inputField.setSelection(current.length)
        }

        val dialog = android.app.AlertDialog.Builder(ctx)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes?.apply { dimAmount = 0.5f }
        }

        dialogView.findViewById<android.widget.Button>(R.id.buttonNegative).setOnClickListener {
            dialog.dismiss()
        }
        dialogView.findViewById<android.widget.Button>(R.id.buttonPositive).setOnClickListener {
            val entered = inputField.text.toString().trim()
            valueProvider.setString(schemaItem.settingKey, entered)
            schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
            refreshItems()
            dialog.dismiss()
        }

        dialog.show()
        com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper.applyImmersiveModeToDialog(dialog)
        inputField.requestFocus()
    }

    private fun handleNavigationClick(itemId: String) {
        // Find the corresponding schema item
        // Ignore clicks on fragments that are no longer active (replaced by another fragment)
        if (!isResumed) {
            Log.d(TAG, "handleNavigationClick: ignoring click on non-resumed fragment, itemId=$itemId, schema.id=${schema.id}")
            return
        }
        val schemaItem = findSchemaItem(itemId) as? SchemaItem.Navigation
        if (schemaItem == null) {
            Log.w(TAG, "handleNavigationClick: schemaItem not found for itemId=$itemId, schema.id=${schema.id}")
            return
        }
        val targetId = schemaItem.navigateTo
        Log.d(TAG, "handleNavigationClick: itemId=$itemId, target=$targetId, schema=${schema.id}")

        // directPicker: straight to the picker when it is the WHOLE sub-screen ([SchemaNavigation.directPicker] holds
        // the rule and its history). NotTaken falls through to the ordinary sub-screen navigation below.
        when (val direct = SchemaNavigation.directPicker(schemaItem, schema, valueProvider, callbackRegistry) { refreshItems() }) {
            is SchemaNavigation.DirectPicker.Taken -> { navigateTo(direct.fragment, direct.tag); return }
            SchemaNavigation.DirectPicker.TakenEmpty -> return
            SchemaNavigation.DirectPicker.NotTaken -> Unit
        }

        // Check if it's a sub-screen in our schema
        if (targetId in schema.subScreens) {
            val subFragment = buildSubScreenFragment(targetId)
            navigateTo(subFragment, targetId)
        } else if (navigationCallback?.invoke(targetId) == true) {
            // Handled by external callback (e.g. custom fragment navigation)
        } else {
            Log.w(TAG, "Navigation target not found in schema: $targetId")
        }
    }

    /**
     * The child fragment for an IN-PAGE sub-screen navigation (tapping a row).
     *
     * 🔴 EXTRACTED SO THE HANDOFF IS TESTABLE AT ALL. The bug below is a constructor argument, and
     * the only other way to observe it is to drive a real tap — which needs a live [SettingsActivity]
     * (`BaseSettingsFragment.navigateTo` casts the host), i.e. the whole settings stack, WebView and
     * bridges included. A routing defect that already survived one fix deserves a cheap standing test
     * rather than an expensive absent one. See `SubScreenNavigationCallbackTest`.
     */
    @androidx.annotation.VisibleForTesting
    internal fun buildSubScreenFragment(targetId: String): SchemaSettingsFragment =
        createSubScreen(
            schemaProvider = schemaProvider,
            subScreenId = targetId,
            valueProvider = valueProvider,
            callbackRegistry = callbackRegistry,
            // 🔴 THE PARENT'S HANDLER GOES WITH IT, AND IT DID NOT UNTIL 2026-09-30.
            //
            // A sub-screen reached by TAPPING A ROW was built with `navigationCallback = null`
            // (the parameter's default), so every `ext:` row ON that sub-screen fell through to
            // `handleNavigationClick`'s final else and logged "Navigation target not found in
            // schema". The row drew, highlighted, took the tap, and did nothing — the "authored
            // but unreached" defect, one frame deep.
            //
            // ⚠️ WHY IT SURVIVED A FIX AIMED AT EXACTLY THIS. Y fixed the DEEP-LINK route on
            // 2026-09-17 (`createDisplaySubScreenFragment` passes `displayNavigationCallback()`)
            // and wrote that the two paths "now share one handler so a row added to the schema
            // works from both, or from neither loudly". There were THREE paths, not two: page,
            // deep link, and this one. So Settings → Display → Theme → "Preview a sports team
            // theme" was dead while the header chooser's route to the SAME screen worked —
            // the worst shape for a bug, because whoever checks it once sees it work.
            // John hit the dead route on 2026-09-30.
            //
            // 📌 Passing it here is the STRUCTURAL fix rather than wiring Display's callback in a
            // third place: a sub-screen is part of its page, so it inherits its page's handler by
            // construction, and the next `ext:` row added to any sub-screen works without anyone
            // remembering this. Strictly additive — a target in `schema.subScreens` is still
            // matched FIRST, so no currently-working row changes route; the only reachable
            // difference is that a previously-dead row now fires.
            navigationCallback = navigationCallback
        )

    private fun handleActionClick(itemId: String) {
        val schemaItem = findSchemaItem(itemId) as? SchemaItem.Action ?: return
        callbackRegistry.invoke(schemaItem.action)
    }

    private fun handlePickerClick(item: SettingsItem.Picker) {
        // Navigate to a checkmark sub-screen for this picker
        val schemaItem = findSchemaItem(item.id) as? SchemaItem.Picker ?: return
        val pickerFragment = SchemaNavigation.pickerFragment(schemaItem, valueProvider, callbackRegistry) { refreshItems() }
        navigateTo(pickerFragment, "picker_${item.id}")
    }

    private fun handleCheckmarkClick(item: SettingsItem.Checkmark) {
        // Checkmark items are handled by PickerSubScreenFragment
    }

    override fun handleToggleChange(item: SettingsItem.Toggle, newValue: Boolean) {
        val schemaItem = findSchemaItem(item.id) as? SchemaItem.Toggle ?: return

        // Check for interceptor (e.g. license check before enabling voice)
        val interceptor = callbackRegistry.getToggleInterceptor(schemaItem.settingKey)
        if (interceptor != null) {
            // Don't set the value yet — let the interceptor decide.
            // The toggle switch is already visually flipped by the adapter.
            interceptor(newValue, {
                // proceed callback — apply the change and refresh
                SettingsProfiler.measure("Toggle.persist(${schemaItem.settingKey})") {
                    valueProvider.setBoolean(schemaItem.settingKey, newValue)
                }
                schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
                toggleCallback?.invoke(schemaItem.settingKey, newValue)
                refreshItems()
            }, {
                // cancel callback — pref is untouched; force a rebind of all items so
                // the Switch visual snaps back to the stored value (undoes the adapter's
                // optimistic flip). refreshItems() alone wouldn't work: DiffUtil sees no
                // model change and therefore skips rebinding, leaving the Switch stuck.
                forceRebindAllItems()
            })
        } else {
            SettingsProfiler.measure("Toggle.persist(${schemaItem.settingKey})") {
                valueProvider.setBoolean(schemaItem.settingKey, newValue)
            }
            schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
            toggleCallback?.invoke(schemaItem.settingKey, newValue)
            refreshItems()
        }
    }

    override fun handleChoiceChange(item: SettingsItem.Choice, value: String) {
        val schemaItem = findSchemaItem(item.id) as? SchemaItem.Choice ?: return
        if (schemaItem.options.none { it.value == value }) {
            android.util.Log.w("SchemaSettings", "DROP: Choice '${item.id}' got '$value', not one of its options - not saved")
            return
        }
        valueProvider.setString(schemaItem.settingKey, value)
        schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
        refreshItems()
    }

    override fun handleSliderChange(item: SettingsItem.Slider, newValue: Int) {
        val schemaItem = findSchemaItem(item.id) as? SchemaItem.Slider ?: return
        valueProvider.setInt(schemaItem.settingKey, newValue)
        schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
    }

    override fun handleTextChange(item: SettingsItem.TextInput, newValue: String) {
        val schemaItem = findSchemaItem(item.id) as? SchemaItem.TextInput ?: return
        valueProvider.setString(schemaItem.settingKey, newValue)
        schemaItem.onChanged?.let { callbackRegistry.invoke(it) }
    }

    override fun navigateBack() {
        if (interceptExit()) return
        super.navigateBack()
    }

    /**
     * Check the exit interceptor. Returns true if the interceptor handled it
     * (e.g. showed a reload dialog) and navigation should be cancelled.
     */
    fun interceptExit(): Boolean {
        return backNavigationInterceptor?.invoke() == true
    }

    /**
     * Public refresh for external callers (e.g. after a dialog updates preferences).
     * Safe to call even if the fragment was recreated after process death —
     * silently no-ops when schemaProvider hasn't been re-injected.
     */
    fun refresh() {
        if (!isInitialized) {
            Log.w(TAG, "refresh() called but schemaProvider not initialized, ignoring")
            return
        }
        refreshItems()
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    /**
     * Find a schema item by ID across all sections (including sub-screens).
     */
    private fun findSchemaItem(id: String): SchemaItem? {
        val sections = getSectionsForCurrentScreen()
        for (section in sections) {
            for (item in section.items) {
                if (item.id == id) return item
            }
        }
        // Also check sub-screens
        for ((_, subScreen) in schema.subScreens) {
            for (section in subScreen.sections) {
                for (item in section.items) {
                    if (item.id == id) return item
                }
            }
        }
        return null
    }
}
