package com.dashieapp.Dashie.halite.settings.fragments

import com.dashieapp.Dashie.halite.smarthome.household.DeviceLabels
import android.os.Bundle
import android.text.InputType
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.settings.pages.createVideoFeedsFragment
import com.dashieapp.Dashie.halite.settings.pages.showVideoFeedEditor
import com.dashieapp.Dashie.halite.smarthome.CameraFeedLink
import com.dashieapp.Dashie.halite.smarthome.RtspLoginCheck
import com.dashieapp.Dashie.halite.videofeed.VideoFeedSwitch
import com.dashieapp.Dashie.halite.videofeed.CameraLoginStatus
import com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets
import com.dashieapp.Dashie.halite.smarthome.SmartHomeScanSession
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord

/**
 * One discovered device (Smart Home level 3). For a camera not yet added: its camera login, then "Add camera", which
 * opens the existing Video Feed editor already filled in ([CameraFeedLink]) — saving happens there, by its own path.
 */
class SmartHomeDeviceDetailFragment : BaseSettingsFragment() {

    /** Looked up by household KEY, not IP: a Home Assistant device has no IP (T2), and many share "". */
    private val device: DiscoveredDevice?
        get() {
            val key = arguments?.getString(ARG_KEY) ?: return null
            val ctx = context ?: return null
            return (SmartHomeScanSession.current(ctx) + SmartHomePreferences(ctx).lastScan).firstOrNull { HomeDeviceRecord.key(it) == key }
        }

    /** The Control section, for a Home Assistant device only (T3). */
    private val haControls = SmartHomeHaControls { if (isAdded) refreshItems() }

    override fun onResume() {
        super.onResume()
        val d = device ?: return
        if (d.ha != null) haControls.load(requireContext(), d)
    }

    override val title: String get() = device?.let { DeviceLabels.name(it, DeviceLabels.userNames(requireContext())) } ?: "Device"

    private var username = ""
    private var password = ""
    /** The last login check's answer, shown under the button; null while nothing has been checked. */
    private var checkNote: String? = null
    private var checking = false

    override fun getItems(): List<SettingsItem> {
        val d = device ?: return listOf(SettingsItem.Info("gone", "This device isn't in the latest scan. Go back and scan again."))
        return buildList {
            if (d.ha != null) addAll(haControls.items(requireContext(), d))
            else if (d.kind == DeviceKind.CAMERA) camera(d)
            add(SettingsItem.SectionHeader("about", "About"))
            add(SettingsItem.ValueDisplay("brand", "Brand", d.brand))
            d.model?.let { add(SettingsItem.ValueDisplay("model", "Model", it)) }
            add(SettingsItem.ValueDisplay("kind", "Type", d.kind.label))
            if ("ble" !in d.protocols && d.ip.isNotBlank()) add(SettingsItem.ValueDisplay("ip", "Network address", d.ip))
            d.ha?.let { add(SettingsItem.ValueDisplay("ha_entity", "Home Assistant entity", it.entityId)) }
            val keys = DeviceLabels.tplinkSignedIn(requireContext())   // HC 11-13: the scan's verdict, corrected by what this tablet holds
            add(SettingsItem.ValueDisplay("access", "Status", DeviceLabels.status(d, keys)))
            add(SettingsItem.Info("access_note", DeviceLabels.note(d, keys) ?: accessNote(d.access)))
            d.details.forEach { (k, v) -> add(SettingsItem.ValueDisplay("detail:$k", k, v)) }
            add(SettingsItem.SectionHeader("found", "How Dashie found it"))
            add(SettingsItem.Info("protocols", d.protocols.sorted().joinToString(", ")))
        }
    }

    private fun MutableList<SettingsItem>.camera(d: DiscoveredDevice) {
        val rules = VideoFeedPreferences(requireContext()).getVisibleRules()
        val added = CameraFeedLink.isAdded(d, rules)
        val noLogin = added && !StreamUrlSecrets.hasUserInfo(CameraFeedLink.ruleFor(d, rules)?.optString("streamSourceUrl").orEmpty())
        if (added) {
            add(SettingsItem.SectionHeader("feed", "Video feed"))
            add(SettingsItem.Info("added", when {
                noLogin -> "This camera was added on another tablet. Enter its Camera Account below so it plays here too."
                CameraLoginStatus.isRejected(d.ip) -> "The camera is turning down its saved login, so it can't play. Enter its Camera Account below."
                VideoFeedSwitch.isOn(requireContext()) -> "This camera is set up as a video feed on this tablet."
                else -> "This camera is set up, but cameras are off on this tablet."
            }))
            add(SettingsItem.Navigation(VIDEO_FEEDS, "Video feed settings", value = "Display, size, alerts"))
        }
        add(SettingsItem.SectionHeader("login", if (added && !noLogin) "Change camera login" else "Camera login"))
        add(SettingsItem.TextInput(USER, "Username", username, placeholder = "Camera Account username"))
        add(SettingsItem.TextInput(PASS, "Password", password, placeholder = "Required",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        add(SettingsItem.Info("login_help", if (d.brand == "TP-Link Tapo")
            "Set this in the Tapo app: Camera → Settings → Advanced → Camera Account. It stays on this tablet."
            else "The camera's own login (not your cloud account). It stays on this tablet."))
        checkNote?.let { add(SettingsItem.Info("check_note", it)) }
        add(SettingsItem.Action(ADD, if (checking) "Checking the login…" else if (noLogin) "Save login" else if (added) "Update login" else "Add camera",
            isPrimary = true, isEnabled = !checking))
    }

    override fun handleTextChange(item: SettingsItem.TextInput, newValue: String) {
        when (item.id) {
            USER -> username = newValue
            PASS -> password = newValue
            else -> super.handleTextChange(item, newValue)
        }
    }

    /** Inputs report on focus LOSS; tapping "Add" must first take focus off the field still being typed in. */
    private fun captureActiveTextInputs() {
        for (i in 0 until recyclerView.childCount) {
            recyclerView.getChildAt(i)?.findViewById<android.widget.EditText>(com.dashieapp.Dashie.R.id.editText)
                ?.takeIf { it.hasFocus() }?.clearFocus()
        }
        // Clearing focus leaves the keyboard up on the NEXT page (John, 09-30): close it explicitly.
        (requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(recyclerView.windowToken, 0)
    }

    override fun handleToggleChange(item: SettingsItem.Toggle, newValue: Boolean) {
        val d = device
        if (d != null && haControls.handles(item.id)) haControls.onToggle(requireContext(), d, newValue)
        else super.handleToggleChange(item, newValue)
    }

    override fun handleSliderChange(item: SettingsItem.Slider, newValue: Int) {
        val d = device
        if (d != null && haControls.handles(item.id)) haControls.onSlider(requireContext(), d, newValue)
        else super.handleSliderChange(item, newValue)
    }

    override fun handleItemClick(item: SettingsItem) {
        device?.takeIf { haControls.handles(item.id) }?.let { haControls.onAction(requireContext(), it, item.id); return }
        val activity = activity as? SettingsActivity
        when (item.id) {
            ADD -> {
                captureActiveTextInputs()
                val d = device ?: return
                if (username.isBlank() || password.isBlank()) {
                    android.widget.Toast.makeText(requireContext(), "Enter the camera's username and password", android.widget.Toast.LENGTH_SHORT).show()
                    return
                }
                val url = if (d.brand == "TP-Link Tapo") CameraFeedLink.tapoRtspUrl(d.ip, username, password)
                    else CameraFeedLink.tapoRtspUrl(d.ip, username, password, stream = "")
                checking = true; checkNote = null; refreshItems()
                Thread({
                    val result = RtspLoginCheck.check(url)
                    Log.i("SmartHomeScan", "SMARTHOME_CAMERA_LOGIN_CHECK ip=${d.ip} result=$result")
                    if (result == RtspLoginCheck.Result.OK || result == RtspLoginCheck.Result.WRONG_LOGIN)
                        CameraLoginStatus.set(d.ip, result == RtspLoginCheck.Result.WRONG_LOGIN)
                    recyclerView.post {
                        if (!isAdded) return@post
                        checking = false
                        checkNote = when (result) {
                            RtspLoginCheck.Result.OK -> null
                            RtspLoginCheck.Result.WRONG_LOGIN -> "The camera turned down that username and password. Check the Camera Account in the Tapo app."
                            RtspLoginCheck.Result.UNREACHABLE -> "Couldn't reach the camera at ${d.ip}. Make sure it's on and on this Wi-Fi."
                            RtspLoginCheck.Result.UNEXPECTED -> null // can't tell: don't block a camera that speaks RTSP differently
                        }
                        refreshItems()
                        if (result != RtspLoginCheck.Result.OK && result != RtspLoginCheck.Result.UNEXPECTED) return@post
                        val feeds = VideoFeedPreferences(requireContext())
                        val rule = CameraFeedLink.ruleFor(d, feeds.getVisibleRules())
                        if (rule != null) {
                            // Added already: keep its stream and settings, replace only the login.
                            feeds.saveRule(rule.put("streamSourceUrl", CameraFeedLink.withLogin(rule.getString("streamSourceUrl"), username, password)))
                            VideoFeedSwitch.notifyChanged(requireContext())
                            Log.i("SmartHomeScan", "SMARTHOME_CAMERA_LOGIN_UPDATED ip=${d.ip}")
                            checkNote = "Login updated."; password = ""; refreshItems()
                        } else {
                            Log.i("SmartHomeScan", "SMARTHOME_ADD_CAMERA ip=${d.ip} brand=\"${d.brand}\" -> video feed editor")
                            (activity as? SettingsActivity)?.showVideoFeedEditor(null, VideoFeedEditorFragment.Prefill(d.name, "rtsp", url))
                        }
                    }
                }, "CameraLoginCheck").start()
            }
            VIDEO_FEEDS -> activity?.let { it.showFragment(it.createVideoFeedsFragment(), "video_feeds") }
            else -> super.handleItemClick(item)
        }
    }

    private fun accessNote(a: LocalAccess): String = when (a) {
        LocalAccess.LOCAL -> "Dashie can talk to this directly on your network."
        LocalAccess.NEEDS_ACCOUNT -> "To control this, Dashie will need the login for this brand's app."
        LocalAccess.VIA_HUB -> "This is controlled through its hub."
        LocalAccess.ALREADY_SET_UP -> "This is already set up in another app (Google, Apple, Alexa…). It can be shared with Dashie later."
        LocalAccess.UNKNOWN -> "Dashie hasn't identified this one yet."
        LocalAccess.HOME_ASSISTANT -> "Chosen from Home Assistant on your phone. Tablets using Home Assistant as their Smart Home connection control it through their own Home Assistant."
    }

    companion object {
        private const val ARG_KEY = "device_key"
        private const val USER = "cam_user"
        private const val PASS = "cam_pass"
        private const val ADD = "add_camera"
        private const val VIDEO_FEEDS = "video_feeds"
        /** [key] = [HomeDeviceRecord.key]. */
        fun newInstance(key: String) = SmartHomeDeviceDetailFragment().apply { arguments = Bundle().apply { putString(ARG_KEY, key) } }
    }
}
