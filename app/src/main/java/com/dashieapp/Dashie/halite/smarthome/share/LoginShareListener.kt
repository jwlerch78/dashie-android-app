package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.util.DeviceIdentity
import fi.iki.elonen.NanoHTTPD
import java.net.InetAddress
import java.security.MessageDigest

/**
 * The holder half of plan P3: `POST /logins`, `/feeds` and `/camera-login` (camera plan B1) on a random port, advertised as `_dashie-home._tcp` with
 * TXT `v=1` and `h=<household tag>`. Runs ONLY while Smart Home is on, the tablet is signed in, and its store holds at
 * least one login; [sync] starts or stops it to match. Every decision is [LoginShareHandler]'s; this is transport.
 *
 * Plain HTTP on purpose: every login in a response is already sealed to the requester's key (structure §1.4).
 */
object LoginShareListener {
    private const val TAG = "SmartHomeShare"
    const val SERVICE_TYPE = "_dashie-home._tcp"

    private var server: NanoHTTPD? = null
    private var nsd: NsdManager.RegistrationListener? = null

    /** This tablet's own advertised name while it is a holder, so [HolderBrowser] never asks itself. */
    @Volatile private var ownName: String? = null
    fun ownServiceName(): String? = ownName

    /** The household tag in TXT `h`: the first 8 bytes of SHA-256(household owner id), hex. Lets a device skip other
     *  households without the id being broadcast. Contract row 210 (the iPhone computes the same). */
    fun householdTag(ownerId: String): String =
        MessageDigest.getInstance("SHA-256").digest(ownerId.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /**
     * The advertised TXT record (row 210): `v=1`, `h` = [householdTag], and `d` = this tablet's device id, the SAME
     * [DeviceIdentity.registrationId] DeviceKeyRegistrar puts in `household_device_keys`. `d` lets a phone pick which
     * tablet key to seal a `/camera-login` envelope to for the service it found (U 10-24); a device id is not a secret and
     * confers nothing (DEVICE_ID_EXPOSURE.md), and the tablet's refusal stays the gate.
     */
    internal fun txtRecord(ownerId: String, deviceId: String): Map<String, String> =
        mapOf("v" to "1", "h" to householdTag(ownerId), "d" to deviceId)

    /** The sibling pull [sync] starts for a missing camera login; swappable in tests (no NSD there). */
    internal var pullFromSibling: (Context, String, Long) -> Unit = { ctx, t, floor -> HolderBrowser.pullAsync(ctx, t, floorMs = floor) }

    /** The key registration [sync] runs for a Smart Home tablet with an account; swappable in tests (no Keystore there). */
    internal var registerKey: (Context) -> Boolean = { com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar.ensureRegistered(it) }

    /** Off-thread: start if this tablet should be a holder, stop if it should not. Safe to call often. */
    /** [trigger] (boot, rule_write, after_pull, settings…) is carried into the sibling-pull log line. */
    fun syncAsync(context: Context, trigger: String) {
        val app = context.applicationContext
        Thread { sync(app, trigger) }.apply { name = "smarthome-share-sync" }.start()
    }

    /**
     * RTSP rules whose login this tablet does not have: none in the URL and no `cam:<id>` in the store. Those are what a
     * sibling may hold (a phone's delivery missed this tablet). True only once the RULE is local, so a login pulled for it
     * survives the seed's sweep, which an absorbed login for an unknown rule would not (LoginShareClient.absorb has no rule check).
     */
    internal fun missingCameraLogins(rules: List<org.json.JSONObject>, storedRefs: Set<String>): Int = rules.count { r ->
        r.optString("streamSourceType") == "rtsp" && loginMissing(r.optString("streamSourceUrl"), r.optString("id"), storedRefs)
    }

    /**
     * THE missing-login test, shared by every sibling-pull trigger so they cannot disagree: no login in the URL AND no
     * `cam:<id>` in the store, asked directly. Never inferred from [FeedCredentialSeeder.withStoredLogin] returning the URL
     * unchanged: it does that for a URL that already HAS a login too, which would pull on every open of a working camera
     * (O 10-24). A stored-but-unreadable login is not "missing" here, on purpose: both triggers agree.
     */
    internal fun loginMissing(url: String, ruleId: String, storedRefs: Set<String>): Boolean =
        ruleId.isNotBlank() && !com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets.hasUserInfo(url) &&
            (com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder.PREFIX + ruleId) !in storedRefs

    private fun storedRefs(context: Context) = CredentialStore(context).list().map { it.ref }.toSet()

    /** A camera opened on this tablet (DirectFeed's fill, every no-HA show path): ask a sibling if its login is missing. */
    fun cameraOpened(context: Context, url: String, ruleId: String) {
        if (loginMissing(url, ruleId, storedRefs(context))) pullFromSibling(context, "camera_open", HolderBrowser.USER_OPEN_FLOOR_MS)
    }

    /**
     * A TP-Link tile was TAPPED on this tablet and answered `not_signed_in` (TabletTplink): ask a sibling for the keys, on
     * the user floor, the same way [cameraOpened] does. A status READ does not call this, so a page load never browses.
     */
    fun tplinkTapped(context: Context) {
        if (MissingLogins.tplinkMissing(context, storedRefs(context))) {
            Log.i(TAG, "TPLINK_KEYS_PULL missing trigger=tile_tap")
            pullFromSibling(context, "tplink_tile_tap", HolderBrowser.USER_OPEN_FLOOR_MS)
        }
    }

    /** The tablet's Video Feeds settings page opened: ask a sibling if any camera's login is missing. */
    fun feedsSettingsOpened(context: Context) {
        val missing = missingCameraLogins(com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(context).getRules(), storedRefs(context))
        if (missing > 0) { Log.i(TAG, "CAMLOGIN_PULL missing=$missing trigger=feeds_settings"); pullFromSibling(context, "feeds_settings", HolderBrowser.USER_OPEN_FLOOR_MS) }
    }

    @Synchronized
    fun sync(context: Context, trigger: String = "direct") {
        // Camera logins live in their rule URLs; copy them into the store first, or "holding a login" below is never
        // true for a camera-only tablet (HC-STRUCTURE-20261014_CAMERA_ACCESS_IPHONE §1: the store had no writer).
        com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder.seedIfEnabled(context)
        val conn = ConnectionPreferences(context)
        val smartHomeAccount = SmartHomePreferences(context).enabled && conn.hasSupabaseJwt && conn.supabaseUserId.isNotBlank()
        // A Smart Home tablet must be ADDRESSABLE without anyone opening Settings → Smart Home: the phone seals a relay
        // offer (and a /logins request) to this device's REGISTERED key, and before this the only callers were that
        // screen (which also scans) and a scan. Found on the relay's first device leg, 10-16. Cached per device.
        if (smartHomeAccount) registerKey(context)
        // John 10-24: "will it get it automatically when it comes online when another is online with it?" A tablet that
        // missed a phone's /camera-login asks a sibling here: at boot (once per process) and on every rule write. NOT on a
        // Wi-Fi reconnect alone, nor when the sibling comes up later. Bounded by HolderBrowser.admit's floor (see there).
        // John 11-11: the TP-Link keys move the same way (MissingLogins). ONE pull brings back every login LoginPolicy admits.
        if (smartHomeAccount) {
            val refs = storedRefs(context)
            val missing = missingCameraLogins(com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(context).getRules(), refs)
            val tplink = MissingLogins.tplinkMissing(context, refs)
            if (missing > 0) {
                Log.i(TAG, "CAMLOGIN_PULL missing=$missing tplink=$tplink trigger=$trigger")
                pullFromSibling(context, "camlogin_$trigger", HolderBrowser.MIN_INTERVAL_MS)
            } else if (tplink) {
                Log.i(TAG, "TPLINK_KEYS_PULL missing trigger=$trigger")
                pullFromSibling(context, "tplink_$trigger", HolderBrowser.MIN_INTERVAL_MS)
            }
        }
        // A tablet with an RTSP camera but no stored login yet must be up too: it is where a phone delivers that camera's
        // FIRST login (/camera-login, camera plan B1). Before B1 only a holder needed the listener.
        // And a tablet whose household has a KLAP TP-Link device: it is where a phone pushes the FIRST TP-Link keys
        // (/tplink-keys, HC 10-26). Read from the cached household list, so no network on this path.
        val should = smartHomeAccount && (CredentialStore(context).list().isNotEmpty() ||
            com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(context).getRules().any { it.optString("streamSourceType") == "rtsp" } ||
            com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync.cached(context).any { "tplink-klap" in it.protocols })
        if (should && server == null) start(context, conn.supabaseUserId)
        else if (!should && server != null) stop(context, "conditions no longer hold")
    }

    /** One feed pull (HA or the server, as the tablet is set up), waited for; false on failure or after [PULL_WAIT_S]. */
    private fun pullBlocking(app: Context): Boolean {
        val done = java.util.concurrent.CountDownLatch(1); var ok = false
        com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(app).pullFeeds { ok = it; done.countDown() }
        return done.await(PULL_WAIT_S, java.util.concurrent.TimeUnit.SECONDS) && ok
    }
    private const val PULL_WAIT_S = 8L

    @Synchronized
    fun stop(context: Context, why: String) {
        nsd?.let { l -> runCatching { (context.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(l) } }
        nsd = null
        server?.stop()
        if (server != null) Log.i(TAG, "SMARTHOME_SHARE_LISTENER stopped: $why")
        server = null
        ownName = null
    }

    private fun start(context: Context, ownerId: String) {
        val app = context.applicationContext
        // ONE nonce ledger for every route: a nonce spent on /logins cannot be replayed at /feeds, /camera-login or /tplink-keys.
        val ledger = NonceLedger(app)
        val verifier = ShareRequestVerifier(keys = { HouseholdKeyList.fetch(app) }, firstUse = ledger::firstUse)
        val logins = LoginShareHandler(verifier, CredentialStore(app))
        val feeds = FeedListHandler(verifier, { com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(app).getRules() },
            CredentialStore(app), { com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(app).getStreamTransport() })
        val ruleIds = { com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences(app).getRules().map { it.optString("id") }.toSet() }
        val cameraLogin = CameraLoginHandler(keys = { HouseholdKeyList.fetch(app) }, firstUse = ledger::firstUse,
            myKey = { com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyPair.getOrCreate()?.private },
            rules = ruleIds, pull = { pullBlocking(app) }, store = CredentialStore(app), lock = this)
        val tplinkKeys = TplinkKeysHandler(keys = { HouseholdKeyList.fetch(app) }, firstUse = ledger::firstUse,
            myKey = { com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyPair.getOrCreate()?.private },
            store = com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore(CredentialStore(app)))
        val s = object : NanoHTTPD(0) {
            override fun serve(session: IHTTPSession): Response {
                val route: ((InetAddress, String) -> LoginShareHandler.Response)? = when (session.uri) {
                    RequestSignature.LOGINS -> logins::handle
                    RequestSignature.FEEDS -> feeds::handle
                    RequestSignature.CAMERA_LOGIN -> cameraLogin::handle
                    RequestSignature.TPLINK_KEYS -> tplinkKeys::handle
                    else -> null
                }
                if (session.method != Method.POST || route == null) {
                    Log.w(TAG, "DROP: SMARTHOME_SHARE ${session.method} ${session.uri.take(40)} not served")
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json", "{\"v\":1}")
                }
                val len = session.headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0 || len > LoginShareHandler.MAX_BODY) {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", "{\"v\":1,\"refused\":\"malformed\"}")
                }
                val body = ByteArray(len).also { b -> var n = 0; while (n < len) { val r = session.inputStream.read(b, n, len - n); if (r < 0) break; n += r } }
                val r = route(InetAddress.getByName(session.remoteIpAddress), String(body, Charsets.UTF_8))
                val status = when (r.status) { 200 -> Response.Status.OK; 403 -> Response.Status.FORBIDDEN; else -> Response.Status.BAD_REQUEST }
                return newFixedLengthResponse(status, "application/json", r.body.toString())
            }
        }
        try {
            s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        } catch (e: Exception) {
            Log.w(TAG, "DROP: SMARTHOME_SHARE_LISTENER failed to start: ${e.message}"); return
        }
        server = s
        val info = NsdServiceInfo().apply {
            serviceName = "dashie-home-" + householdTag(DeviceIdentity.registrationId(app)).take(8)   // per device, not per port
            ownName = serviceName
            serviceType = SERVICE_TYPE
            port = s.listeningPort
            txtRecord(ownerId, DeviceIdentity.registrationId(app)).forEach { (k, v) -> setAttribute(k, v) }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, "SMARTHOME_SHARE_LISTENER advertised ${i.serviceName} port=${s.listeningPort}") }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "DROP: SMARTHOME_SHARE_LISTENER advertise failed code=$code") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        runCatching { (app.getSystemService(Context.NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
            .onSuccess { nsd = l }
            .onFailure { Log.w(TAG, "DROP: SMARTHOME_SHARE_LISTENER advertise threw: ${it.message}") }
        Log.i(TAG, "SMARTHOME_SHARE_LISTENER started port=${s.listeningPort}")
    }
}
