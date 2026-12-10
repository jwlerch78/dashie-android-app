package com.dashieapp.Dashie.util

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.security.MessageDigest
import java.util.UUID

/**
 * **The** hardware-tied device identity. One definition, for both editions.
 *
 * This ID keys the 7-day device voice trial and the `user_devices` rows. If it ever changes
 * for an existing install, that install silently looks like a **new device** — no error, no
 * log, just orphaned identity and a re-granted trial. That is the failure this file exists to
 * make impossible.
 *
 * ## Why this file exists (Phase 2d-i, 2026-08-01)
 *
 * Before this, the same prefs file and key were derived **three** times independently:
 *
 * | Site | Role | Widevine path | Terminal fallback |
 * |---|---|---|---|
 * | `VoiceLicenseManager.getStableDeviceId()` | writer | SHA-256 → hex → take(32) | ANDROID_ID, then `dl_<uuid>` |
 * | `DeviceInfoHandler.getStableDeviceId()` | writer | **byte-identical** | ANDROID_ID only |
 * | `util.StableDeviceId.read()` | reader | — | ANDROID_ID |
 *
 * On a Widevine device the two writers agreed exactly. On a device **without** Widevine their
 * terminal fallbacks differed, and whichever subsystem ran first won the cache — a race
 * deciding device identity. Pre-existing; not introduced by the edition split, and found only
 * because the split forced someone to read all three.
 *
 * Standing rule 1 says SHARE before writing a second copy. This is that rule applied
 * retroactively: eliminate the mirror rather than gate it.
 *
 * ## The invariant — do not break it
 *
 * 🔴 **[PREFS_NAME] and [KEY] must never change.** Both historic writers read the cached value
 * before deriving anything, so every existing install already has its ID stored under these
 * exact strings. Keeping them identical is what makes this refactor a no-op on upgrade. The
 * derivation below only ever runs for a *fresh* install or a device that somehow never cached.
 *
 * Which is also why a before/after comparison on an upgraded device proves nothing on its own:
 * it passes vacuously off the cache. The derivation needs a fresh-derive test
 * (`pm clear` on a scratch install) to be exercised at all.
 */
object DeviceIdentity {

    private const val TAG = "DeviceIdentity"

    /** 🔴 Load-bearing. See the invariant note above. */
    private const val PREFS_NAME = "dashie_device_identity"

    /** 🔴 Load-bearing. See the invariant note above. */
    private const val KEY = "stable_device_id"

    private val WIDEVINE_UUID = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)

    // ══ Dashie Kids STORE build: ONE random per-install id, no hardware id ever (John 10-23, D-B: "Yes, random ID") ══
    //
    // IR (IR-W7): a children's app must not send a persistent device id, and the Widevine id survives a factory reset.
    // So in KIDS_STORE_BUILD every answer this object gives - stableId, peek, registrationId, anchorId - is the same
    // random 32-hex value, minted once and cached under [KEY]: device_id, stable_device_id and the mint-time id agree,
    // so iOS's D-297 (binding and subscriber on two ids) cannot arise. Raw ANDROID_ID readers OUTSIDE this object go
    // through [androidIdForSend], which answers "" there. Cost, accepted by John: a reinstall is a new device.
    // Safe only because dashieKidsProd has never shipped (no cached Widevine value exists under that package).
    /** True only in dashieKidsProd. A var so one JVM can test both. */
    @Volatile
    internal var kidsStore: Boolean = com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD

    /**
     * Raw ANDROID_ID for a caller that SENDS it somewhere (the JS bridge, install registration, HA, Music Assistant,
     * :2323 /deviceInfo). Dashie Kids store: always "" - no hardware id leaves the tablet. Elsewhere: today's value.
     */
    fun androidIdForSend(context: Context): String = if (kidsStore) "" else androidId(context).orEmpty()

    /**
     * The cached ID, deriving and storing it on first call.
     *
     * Never rewritten once cached — even if Widevine becomes available later — because HA
     * integrations and the licence server key on the first-seen value.
     */
    fun stableId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.takeIf { it.isNotEmpty() }?.let { return it }

        val (id, source) = deriveWithSource(context)
        prefs.edit().putString(KEY, id).putString(KEY_SOURCE, source.name).apply()
        Log.i(TAG, "Cached stable device ID (first derive, source=$source)")
        return id
    }

    /**
     * **The value this install is known by** — read, never minted.
     *
     * Resolution order: the frozen registration id, then the cached anchor, then raw ANDROID_ID.
     * Still writes nothing, which is the property display/diagnostic callers depend on: a
     * diagnostic read must not decide a device's permanent identity as a side effect.
     *
     * ⚠️ THIS KDOC USED TO SAY "Returns ANDROID_ID when nothing is cached yet" AND STOP THERE.
     * That was accurate before [KEY_REGISTRATION] existed and became wrong the moment the freeze
     * landed — a stale doc sitting directly above correct code, which is how the next reader
     * mis-reasons. It is the same failure as `JsBridgeSubscriptionDelegate.getStableDeviceId`'s
     * KDoc, which still promised it "survives reinstall" for eight weeks after the writer that
     * made that true was deleted. Corrected in the same pass that found it (O, 2026-09-30).
     */
    fun peek(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // 🔴 THE FROZEN ID WINS, AND THIS LINE IS WHY PHASE 0 IS NOT ITSELF A MASS RE-KEYING.
        //
        // ~20 callers still read through here, and several of them key CLOUD RECORDS by the value:
        // KioskSessionProvisioner, KioskJwtRefresher, ScheduleCloudMirror, FamilyAlertNotifier,
        // SendspinSettings, VideoFeedPreferences, SampleUploader, HaLocalSttStage and the HA voice
        // endpoint ids. Before [registrationId] existed, a cold-cache device returned raw
        // ANDROID_ID at every one of them.
        //
        // ⚠️ MINTING WOULD HAVE FLIPPED THEM ALL. [registrationId] deliberately calls [stableId],
        // which warms [KEY] — so without this line every one of those callers would silently start
        // returning the 32-char anchor instead, and every record keyed by the old value would
        // orphan. That is D-202 again, in the kiosk-session, schedule, video-feed and voice-endpoint
        // tables instead of `user_devices`. The fix for one must not seed the same defect in ten.
        //
        // Returning the frozen id keeps every caller on exactly the value it returns today, for
        // good — which is stronger than repointing each call site, because it cannot be missed by
        // a site nobody enumerated.
        prefs.getString(KEY_REGISTRATION, null)?.takeIf { it.isNotEmpty() }?.let { return it }

        val cached = prefs.getString(KEY, null)
        if (!cached.isNullOrEmpty()) return cached
        // Kids store: never fall back to ANDROID_ID - mint the install id instead, the same one every accessor answers.
        if (kidsStore) return stableId(context)
        return androidId(context) ?: ""
    }

    // ══ D-202 — the registration identity and the adoption anchor ══════════════════════════════
    //
    // 🔴 WHY TWO NEW ACCESSORS AND NOT A ONE-LINE SWAP AT THE CALL SITE.
    //
    // Registration reads `peek()`, which returns raw ANDROID_ID on a cold cache, so a reinstall
    // registers the device as a BRAND-NEW one: its old `user_devices` row is orphaned (still
    // `is_active`, still holding the settings, shown to the household as a phantom) and the new
    // row arrives empty. That is how the Hild household lost its photo source.
    //
    // ⚠️ THE OBVIOUS FIX — "just call stableId() at registration" — IS A MASS RE-ORPHANING EVENT.
    // `stableId()` WRITES [KEY] and `peek()` READS [KEY]. So minting does not merely add an
    // identity, it CHANGES the one ~8 existing call sites already return, registration included.
    // Every upgrading device would re-register under a new id and orphan its own row — the exact
    // defect, applied to the whole fleet at once.
    //
    // ⚠️ AND IT WOULD HAVE TESTED CLEAN. `DeviceInfoHelper.cachedStaticInfo` is a process-lifetime
    // `var` with no TTL, so a mint does not change what the CURRENT session registers. The flip
    // lands on the next app start. Ship it, watch it behave, re-register the fleet overnight.
    // (The IP cache a few lines below it has a 60 s TTL — that contrast is the tell.)
    //
    // ⇒ So: FREEZE what this install already registers under, THEN mint the anchor beside it.
    // Nothing a device is called ever changes; the server learns a durable hardware id it can
    // recognise the device by later. Adoption keys on the anchor, so the registration id never
    // has to move at all.

    /**
     * 🔴 Load-bearing, same rule as [KEY]: once written, never rewritten.
     *
     * ⚠️ It also depends on `SignOutScopeManifest.kt:47` declaring this prefs file
     * `wholeFile("dashie_device_identity", KEEP)` — verified, not assumed. If that ever flips to
     * CLEAR, signing out and back in would drop the freeze, the device would re-freeze on whatever
     * `peek()` then returns, and sign-out would become a second route into D-202.
     */
    private const val KEY_REGISTRATION = "registration_device_id"

    /** Which derivation produced the cached anchor. Recorded at mint; see [anchorSource]. */
    private const val KEY_SOURCE = "stable_device_id_source"

    /** [synthetic] marks its output with this. Exact, because we are the only thing that writes it. */
    internal const val SYNTHETIC_PREFIX = "dl_"

    /**
     * How the anchor on this install was derived. The fix's coverage is bounded by this, so it is
     * recorded rather than assumed.
     *
     * ⚠️ [UNKNOWN] is honest, not a bug: installs whose anchor was cached before this key existed
     * cannot be classified after the fact, because [stableId] never re-derives. It must be
     * reported as unknown and never counted as WIDEVINE.
     */
    enum class Source { WIDEVINE, ANDROID_ID, SYNTHETIC, UNKNOWN, INSTALL }

    /**
     * **The id this install registers under — frozen on first call and never changed.**
     *
     * 🔴 THE ORDER OF THE TWO LINES BELOW IS THE WHOLE POINT. [peek] is read BEFORE [stableId] is
     * called, because calling [stableId] first would populate [KEY] and make [peek] return the
     * newly minted anchor — freezing the NEW id instead of the current one, which is precisely the
     * fleet-wide flip this function exists to prevent. A test asserts the frozen value is unchanged
     * across a mint, on both a warm and a cold cache; that leg IS this ordering.
     *
     * Warm cache ⇒ freezes the 32-char value the device already registers under.
     * Cold cache ⇒ freezes its ANDROID_ID, which is also what it already registers under.
     * Either way the answer is "whatever this device is called today", made permanent.
     */
    fun registrationId(context: Context): String = registrationId(context, ::stableId)

    /**
     * [registrationId]'s body, with the mint injectable.
     *
     * 🔴 THE SEAM EXISTS BECAUSE THE OBVIOUS TEST IS VACUOUS, which this file already warns about
     * at the top: under Robolectric there is no Widevine, so `derive()` falls through to
     * ANDROID_ID and the minted anchor EQUALS what `peek()` already returned. Correct ordering and
     * reversed ordering then produce the identical value, and a `assertEquals(peekBefore, frozen)`
     * test passes either way — proving nothing about the one property that matters.
     *
     * Injecting a mint that writes a DISTINCT value reproduces the Widevine case exactly: the
     * frozen id must still be the pre-mint one. Reverse the two lines below and that assertion
     * goes red, which is the only way to know the leg is load-bearing.
     */
    @androidx.annotation.VisibleForTesting
    internal fun registrationId(context: Context, mint: (Context) -> String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_REGISTRATION, null)?.takeIf { it.isNotEmpty() }?.let { return it }

        val frozen = peek(context)          // 🔴 BEFORE the mint. Do not reorder.
        val minted = mint(context)          // 🔴 AFTER the capture. Do not reorder.

        // `peek` returns "" only when nothing is cached AND ANDROID_ID is unreadable. Freezing ""
        // would register the device under an empty id, so fall back to the minted value — worse
        // than the frozen one in principle, and the only non-empty answer available.
        val value = frozen.ifEmpty { minted }
        prefs.edit().putString(KEY_REGISTRATION, value).apply()
        Log.i(TAG, "Froze registration device id (len=${value.length}); anchor minted separately")
        return value
    }

    /**
     * **The hardware anchor the server adopts on — or `null` when this device has none worth using.**
     *
     * 🔴 NULL ON A SYNTHETIC ID, AND THIS IS A CORRECTNESS REQUIREMENT, NOT TIDINESS.
     * [synthetic] derives from `MANUFACTURER_MODEL_DEVICE` only, so it is stable per **model**, not
     * per device — two identical tablets produce the SAME value. Adoption on `user_devices` is
     * scoped by `auth_user_id`, so cross-household adoption cannot happen; but **two same-model
     * tablets in ONE household would adopt each other's row**, which is the settings-loss failure
     * this whole change exists to stop, reintroduced by the change itself. Two matching Fire
     * tablets in one house is an ordinary household, not a corner case.
     *
     * ANDROID_ID-derived anchors ARE returned: they are unique per device, so adoption on them is
     * safe. They simply do not survive the reinstall they exist to survive — see [anchorSource];
     * that is a coverage limit, not a correctness one.
     */
    fun anchorId(context: Context): String? {
        val id = stableId(context)
        if (id.startsWith(SYNTHETIC_PREFIX)) {
            Log.w(TAG, "DROP: anchor withheld — this id is synthetic (per-MODEL, not per-device), " +
                "so adopting on it could merge two same-model devices in one household. " +
                "This device gets no reinstall recovery; that is the correct trade.")
            return null
        }
        return id.takeIf { it.isNotEmpty() }
    }

    /**
     * The recorded [Source] of this install's anchor, for measuring how far the fix actually reaches.
     *
     * 🔴 THE CENSUS CANNOT ANSWER THIS. A 16-vs-32-char split across `user_devices` measures CACHE
     * WARMTH, not Widevine capability: a cold-cache device with perfectly good Widevine still
     * registers a 16-char ANDROID_ID, because `peek()` never derives. So coverage is unknown until
     * this is reported from the field, and must be stated as unknown rather than assumed total.
     */
    fun anchorSource(context: Context): Source {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SOURCE, null) ?: return Source.UNKNOWN
        return runCatching { Source.valueOf(raw) }.getOrDefault(Source.UNKNOWN)
    }

    /**
     * Widevine `MediaDrm` device-unique ID, SHA-256'd to hex and truncated to 32 chars.
     *
     * ⚠️ **The fallback chain is a reconciliation, not a refactor.** The two historic writers
     * disagreed here, so one had to win: this is `VoiceLicenseManager`'s chain
     * (ANDROID_ID → synthetic), chosen because the licence server has been keyed against it.
     * `DeviceInfoHandler`'s chain stopped at ANDROID_ID and could return empty; that behaviour
     * is deliberately dropped.
     */
    private fun derive(context: Context): String = deriveWithSource(context).first

    /**
     * [derive]'s value plus WHICH path produced it — byte-identical output to the original, which
     * is load-bearing: the cached value must not change for any existing install.
     *
     * ⚠️ The [Source] is the coverage instrument. The Widevine branch is the only one whose result
     * survives a reinstall or a signing-key change; ANDROID_ID does not, and synthetic is not even
     * per-device. The DROP below was already here as a log line — it is now also a recorded fact,
     * so "how many devices does this fix actually help" stops being a guess.
     */
    private fun deriveWithSource(context: Context): Pair<String, Source> =
        if (kidsStore) installId() to Source.INSTALL else deriveFromHardware(context)

    /** Kids store: a random 32-hex id, unrelated to any hardware value. */
    internal fun installId(): String = UUID.randomUUID().toString().replace("-", "")

    private fun deriveFromHardware(context: Context): Pair<String, Source> = try {
        val drm = android.media.MediaDrm(WIDEVINE_UUID)
        val raw = drm.getPropertyByteArray(android.media.MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
        drm.close()
        MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
            .take(32) to Source.WIDEVINE
    } catch (e: Throwable) {
        Log.w(TAG, "DROP: Widevine unavailable for stable device ID — falling back to " +
            "ANDROID_ID. This device's identity is weaker than normal; if BOTH fallbacks " +
            "fire the ID is synthetic and will not survive a factory reset. D-202: an " +
            "ANDROID_ID anchor does NOT survive the reinstall it exists to survive, so this " +
            "device gets reduced recovery.")
        androidId(context)?.let { it to Source.ANDROID_ID } ?: (synthetic() to Source.SYNTHETIC)
    }

    private fun androidId(context: Context): String? = try {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    /**
     * Last-resort synthetic ID from `Build.*`. Stable for a given model but NOT unique per
     * device — only reached when Widevine and ANDROID_ID both fail.
     */
    private fun synthetic(): String {
        val deviceInfo = "${Build.MANUFACTURER}_${Build.MODEL}_${Build.DEVICE}"
        return "$SYNTHETIC_PREFIX${UUID.nameUUIDFromBytes(deviceInfo.toByteArray()).toString().replace("-", "")}"
    }
}
