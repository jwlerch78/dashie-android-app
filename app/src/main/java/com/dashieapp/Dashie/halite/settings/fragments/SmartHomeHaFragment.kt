package com.dashieapp.Dashie.halite.settings.fragments

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.HaLoginActivity
import com.dashieapp.Dashie.halite.preferences.AccountPreferences
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.SmartHomeScanSession
import com.dashieapp.Dashie.halite.smarthome.ha.HaLink
import com.dashieapp.Dashie.halite.smarthome.ha.HaSource

/**
 * Settings → Smart Home → Connections → **Home Assistant** (HC 11-12, HC-STRUCTURE-20261112_HOME_ROWS_AND_HA_PAGE.md part C,
 * O-approved; mock-up board 5). John 11-12: "let's have a submenu that allows connect/ disconnect, and move the 'Enable Home
 * Assistant' toggle from the advanced menu to that submenu"; "Make 'Connect' green for Home Assistant not connected".
 *
 *  - CONNECTION: Connected · host + Disconnect (red), or Not connected + Connect (green). A full-HA tablet says it uses its
 *    dashboard's sign-in and offers neither ([HaSource] precedence).
 *  - DASHBOARD: "Enable Home Assistant", the SAME key (`home_assistant.enabled` → [ConnectionPreferences.haEnabled]) and the
 *    same visibility (linked account, not an HA-only plan) as the Advanced row it replaces. Turning it on while connected asks
 *    first: once the dashboard is set up, [HaSource.credentials] clears the link (no token without a reader).
 */
class SmartHomeHaFragment : BaseSettingsFragment() {
    override val title: String get() = "Home Assistant"

    private var pendingBase: String? = null

    private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val base = pendingBase.also { pendingBase = null }
        val ctx = context ?: return@registerForActivityResult
        val access = result.data?.getStringExtra(HaLoginActivity.RESULT_ACCESS_TOKEN)
        val refresh = result.data?.getStringExtra(HaLoginActivity.RESULT_REFRESH_TOKEN)
        if (result.resultCode != Activity.RESULT_OK || base == null || access.isNullOrEmpty() || refresh.isNullOrEmpty()) {
            Log.w(TAG, "DROP: SMARTHOME_HA_LINK connect not completed (code=${result.resultCode} tokens=${!access.isNullOrEmpty()})")
            return@registerForActivityResult
        }
        HaLink(ctx).store(base, access, refresh, result.data?.getLongExtra(HaLoginActivity.RESULT_TOKEN_EXPIRY, 1800L) ?: 1800L)
        com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync.pullIfStale(ctx)
        Toast.makeText(ctx, "Home Assistant connected", Toast.LENGTH_SHORT).show()
        if (isAdded) refreshItems()
    }

    override fun onResume() { super.onResume(); refreshItems() }

    override fun getItems(): List<SettingsItem> {
        val ctx = context ?: return emptyList()
        val conn = ConnectionPreferences(ctx)
        return items(HaSource.kind(conn, HaLink(ctx)), HaLink(ctx).host, conn.haEnabled, toggleVisible(ctx))
    }

    override fun handleItemClick(item: SettingsItem) {
        val ctx = context ?: return
        when (item.id) {
            CONNECT -> askAddress(ctx, SmartHomeConnections.suggestedAddress(SmartHomeScanSession.current(ctx)))
            DISCONNECT -> confirm(ctx, "Disconnect Home Assistant?",
                "This tablet stops controlling your Home Assistant devices and forgets its sign-in to ${HaLink(ctx).host}.", "Disconnect") {
                HaLink(ctx).clear("disconnect"); refreshItems()
            }
            else -> super.handleItemClick(item)
        }
    }

    override fun handleToggleChange(item: SettingsItem.Toggle, newValue: Boolean) {
        if (item.id != TOGGLE_HA) return super.handleToggleChange(item, newValue)
        val ctx = requireContext()
        val conn = ConnectionPreferences(ctx)
        if (newValue && HaSource.kind(conn, HaLink(ctx)) == HaSource.Kind.LINK) {
            confirm(ctx, "Use the Home Assistant dashboard?",
                "Once the dashboard is set up, this tablet uses the dashboard's own sign-in and this connection to ${HaLink(ctx).host} is removed.",
                "Turn on", onCancel = { refreshItems() }) { setHa(true) }
            return
        }
        setHa(newValue)
    }

    /** The flip and its side effects (OFF confirms, disarms the screensaver, tells JS) are [HaEnableSwitch]'s, not copied. */
    private fun setHa(on: Boolean) {
        val activity = activity ?: return
        HaEnableSwitch.set(activity, on) { if (isAdded) refreshItems() }
    }

    private fun toggleVisible(ctx: Context): Boolean =
        AccountPreferences(ctx).isLinked && SubscriptionPreferences(ctx).subscriptionStatus != "ha_only"

    private fun askAddress(ctx: Context, suggested: String) {
        val view = layoutInflater.inflate(R.layout.dialog_input, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = "Home Assistant address"
        val input = view.findViewById<EditText>(R.id.dialogInput).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = "http://homeassistant.local:8123"
            setText(suggested); setSelection(suggested.length)
        }
        val dialog = dialog(ctx, view)
        view.findViewById<Button>(R.id.buttonNegative).setOnClickListener { dialog.dismiss() }
        view.findViewById<Button>(R.id.buttonPositive).setOnClickListener {
            val base = HaLink.normalise(input.text.toString())
            if (base.isEmpty()) { Toast.makeText(ctx, "Enter an address starting with http:// or https://", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            dialog.dismiss()
            pendingBase = base
            login.launch(Intent(ctx, HaLoginActivity::class.java)
                .putExtra(HaLoginActivity.EXTRA_HA_URL, base).putExtra(HaLoginActivity.EXTRA_LINK_ONLY, true))
        }
        dialog.show()
    }

    private fun confirm(ctx: Context, title: String, message: String, yes: String, onCancel: () -> Unit = {}, onYes: () -> Unit) {
        val view = layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = title
        view.findViewById<TextView>(R.id.dialogMessage).text = message
        val dialog = dialog(ctx, view)
        dialog.setOnCancelListener { onCancel() }
        view.findViewById<Button>(R.id.buttonNegative).apply { text = "Cancel"; setOnClickListener { dialog.dismiss(); onCancel() } }
        view.findViewById<Button>(R.id.buttonPositive).apply { text = yes; setOnClickListener { dialog.dismiss(); onYes() } }
        dialog.show()
    }

    private fun dialog(ctx: Context, view: android.view.View) = android.app.AlertDialog.Builder(ctx).setView(view).setCancelable(true).create().apply {
        window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes?.apply { dimAmount = 0.5f }
        }
    }

    companion object {
        private const val TAG = "SmartHomeHa"
        const val CONNECT = "ha_connect"
        const val DISCONNECT = "ha_disconnect"
        const val TOGGLE_HA = "ha_enabled"

        /** Pure: the page's rows. [toggleVisible] = the Advanced row's old gate (linked account, not an HA-only plan). */
        fun items(kind: HaSource.Kind, host: String, haEnabled: Boolean, toggleVisible: Boolean): List<SettingsItem> = buildList {
            add(SettingsItem.SectionHeader("connection", "Connection"))
            when (kind) {
                HaSource.Kind.LINK -> {
                    add(SettingsItem.ValueDisplay("status", "Connected", host))
                    add(SettingsItem.Action(DISCONNECT, "Disconnect", isDanger = true))
                }
                HaSource.Kind.NONE -> {
                    add(SettingsItem.ValueDisplay("status", "Not connected", ""))
                    add(SettingsItem.Action(CONNECT, "Connect", isPositive = true))
                }
                HaSource.Kind.FULL -> {
                    add(SettingsItem.ValueDisplay("status", "Using the Home Assistant dashboard", ""))
                    add(SettingsItem.Info("full_note", "This tablet uses its Home Assistant dashboard's sign-in. Turn the dashboard off below to connect here instead."))
                }
            }
            if (toggleVisible) {
                add(SettingsItem.SectionHeader("dashboard", "Dashboard"))
                add(SettingsItem.Toggle(TOGGLE_HA, "Enable Home Assistant", haEnabled,
                    sublabel = "Show Home Assistant pages and advanced tablet controls"))
            }
        }
    }
}
