package com.dashieapp.Dashie.halite.preferences.scope

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.HaliteComponentRegistry
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier
import com.dashieapp.Dashie.halite.widgets.SignOutUiReset
import java.lang.ref.WeakReference

/**
 * D-281 (HC 10-16): an account change that never went through a native sign-out still gets the sign-out sweep.
 *
 * The native writers of the account id (SupabaseTokenExtractor.extractAndCache, KioskSessionProvisioner,
 * KioskJwtRefresher) used to adopt whatever account they were handed. When the web layer signed A out and B in,
 * native just took B's sub: SignOutSweeper never ran, so B inherited A's account-scoped prefs, and A's
 * household_device_keys row stayed active, which made the server refuse B's key for this device (measured on the
 * Fire 10-16: 0 SIGNOUT_SWEEP lines across a jwlerch → veeva switch). Each writer now calls [beforeAdopting] BEFORE its
 * first write, while A's JWT is still in prefs, so the sweep's key revoke authenticates as A.
 *
 * 🔴 A sweep is REFUSED when the registry's SettingsSyncNotifier can't be reached. An unbracketed sweep makes the
 * notifier upload A's cleared synced keys, and the page is already B, so A's blanks would land in B's cloud settings
 * and spread to every device on B. Refusing leaves today's bug; sweeping unbracketed creates a worse one that travels.
 * The DROP line is a bug to close, not an accepted branch (O, 10-16).
 *
 * 🔴 The registry is looked up at CALL time through a WeakReference that [detach] clears (identity-guarded: on a
 * CLEAR_TASK relaunch the old registry's release runs after the new one attached). A captured registry or notifier
 * would go STALE across an Activity recreate rather than null, and a stale notifier brackets nothing, which is the
 * unbracketed sweep again. Resolving at call time turns stale into null, and null refuses.
 */
object AccountSwitchGuard {
    private const val TAG = "AccountSwitchGuard"
    private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    enum class Decision {
        /** Same account, or nothing cached: write the incoming id. */
        ADOPT,
        /** A different account: the sweep ran; write the incoming id. */
        SWEPT,
        /** A different account, but no notifier: NOT swept (DROP logged); write the incoming id. */
        REFUSED,
        /** Blank or unparseable incoming id: do NOT overwrite the cached one, or the next real switch is invisible. */
        KEEP_CACHED,
    }

    /** What a sweep needs from the live registry, resolved per call. */
    internal class Parts(val context: Context, val notifier: SettingsSyncNotifier, val resetKidState: () -> Unit)

    @Volatile private var attached: WeakReference<HaliteComponentRegistry>? = null
    private val adoptLogged: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun attach(registry: HaliteComponentRegistry) { attached = WeakReference(registry) }

    fun detach(registry: HaliteComponentRegistry) { if (attached?.get() === registry) attached = null }

    /** Swappable in tests (reset it in @After). The default resolves the registry NOW, never a captured one. */
    internal var parts: () -> Parts? = {
        attached?.get()?.let { r ->
            Parts(r.accountSwitchContext, r.settingsSyncNotifier) {
                SignOutUiReset.resetKidState(r.kidTabletDeviceGate, r.shellRoleGate)
            }
        }
    }

    /** Swappable in tests (reset it in @After). SignOutSweeper.sweep brackets the notifier itself. */
    internal var sweep: (Context, SettingsSyncNotifier) -> Unit = { c, n -> SignOutSweeper.sweep(c, "account_changed", n) }

    /**
     * Call before writing [incomingUserId] (and before writing the new JWT) into [conn].
     * Blocking: the sweep commits prefs. The key revoke inside it runs on its own thread.
     * @param reassertIdentity runs right after a sweep. The sweep clears the native identity (isLinked, email, auth
     *   user id: LitePrefsScopeTable AccountPreferences rows), and the page re-asserts it only once per load
     *   (auth-initializer.js onDashieAuthComplete), possibly BEFORE this sweep. A writer that knows the new account
     *   puts it back here so the tablet is never left signed in on the web and signed out natively.
     */
    fun beforeAdopting(
        conn: ConnectionPreferences,
        incomingUserId: String?,
        via: String,
        reassertIdentity: (Context) -> Unit = {},
    ): Decision {
        val incoming = incomingUserId?.trim().orEmpty()
        if (!UUID.matches(incoming)) {
            Log.w(TAG, "DROP: ACCOUNT_ID_UNUSABLE via=$via incoming='${incoming.take(12)}' — cached id kept, no sweep")
            PersistentLog.warn(TAG, "DROP: ACCOUNT_ID_UNUSABLE via=$via — cached id kept, no sweep")
            return Decision.KEEP_CACHED
        }
        val cached = conn.supabaseUserId.trim()
        if (cached.isEmpty() || cached.equals(incoming, ignoreCase = true)) {
            // The common path must be OBSERVABLE, or "no sweep" on a device reads the same as "the guard never ran"
            // (X, 10-16, on the Fire with vc405). Logcat every time; PersistentLog once per writer per process, since
            // extractAndCache runs on every page load and the refresher hourly.
            val what = if (cached.isEmpty()) "first=${incoming.take(8)}" else "same=${incoming.take(8)}"
            Log.i(TAG, "ACCOUNT_ADOPT via=$via $what")
            if (adoptLogged.add(via)) PersistentLog.info(TAG, "ACCOUNT_ADOPT via=$via $what (first this process)")
            return Decision.ADOPT
        }

        val p = parts() ?: run {
            Log.w(TAG, "DROP: ACCOUNT_SWITCH_SWEEP_SKIPPED no notifier via=$via old=${cached.take(8)} new=${incoming.take(8)}")
            PersistentLog.warn(TAG, "DROP: ACCOUNT_SWITCH_SWEEP_SKIPPED no notifier via=$via old=${cached.take(8)} new=${incoming.take(8)}")
            return Decision.REFUSED
        }
        PersistentLog.info(TAG, "ACCOUNT_SWITCH_SWEEP via=$via old=${cached.take(8)} new=${incoming.take(8)}")
        sweep(p.context, p.notifier)
        p.resetKidState()
        reassertIdentity(p.context)
        return Decision.SWEPT
    }
}
