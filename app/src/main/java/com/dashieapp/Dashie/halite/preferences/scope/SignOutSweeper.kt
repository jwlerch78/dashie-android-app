package com.dashieapp.Dashie.halite.preferences.scope

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier
import java.io.File

/**
 * Removes everything that belongs to the Dashie account, per [SignOutScopeManifest], and nothing else.
 *
 * ONE sweep, called by all three de-auth paths: user sign-out (`ACTION_DASHIE_SIGN_OUT`), account
 * delete (`clearAccountDataLocal`) and server revocation (`KioskJwtRefresher.endSession`). They used to
 * clear three different hand-kept lists; the delete path's keep-list also wiped the kiosk lock.
 *
 * Order: resets first (they read the account's real values), then clears, then directories. A failing
 * step logs `DROP:` and the sweep carries on. Sign-out never stops halfway.
 *
 * Proof on a device: one `SIGNOUT_SWEEP:` line (logcat + PersistentLog) with per-store counts.
 */
object SignOutSweeper {

    private const val TAG = "SignOutSweeper"

    data class Report(
        val reason: String,
        val clearedKeys: Map<String, Int>,
        val resets: List<SignOutReset>,
        val undeclaredKeys: List<String>,
        val deletedDirs: Map<String, Int>,
        val undeclaredFiles: List<String>,
        val drops: List<String>,
    ) {
        fun summary(): String =
            "SIGNOUT_SWEEP: reason=$reason cleared=${clearedKeys.entries.joinToString(",") { "${it.key}:${it.value}" }} " +
                "reset=${resets.joinToString(",")} undeclared=${undeclaredKeys.size} " +
                "dirs=${deletedDirs.entries.joinToString(",") { "${it.key}=deleted(${it.value} files)" }} " +
                "undeclaredFiles=${undeclaredFiles.size} drops=${drops.size}"
    }

    /**
     * @param notifier suppresses SettingsSyncNotifier while the sweep writes, so clearing a synced key
     *   is not uploaded as a settings change to the account being signed out. Null where unreachable.
     */
    fun sweep(
        context: Context,
        reason: String,
        notifier: SettingsSyncNotifier? = null,
        stores: List<StoreDecl> = SignOutScopeManifest.STORES,
    ): Report {
        val cleared = linkedMapOf<String, Int>()
        val undeclared = mutableListOf<String>()
        val dirs = linkedMapOf<String, Int>()
        val drops = mutableListOf<String>()
        val resetsRun = mutableListOf<SignOutReset>()

        // Smart Home P2: revoke this device's key on the server while the JWT still exists (this sweep clears it).
        // Best effort and off-thread; it never blocks or fails the sweep.
        try { com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyRegistrar.revokeOnSignOut(context) }
        catch (e: Exception) { drops += "smarthome-key-revoke"; Log.w(TAG, "DROP: Smart Home key revoke not started: ${e.message}") }
        // Smart Home P3: stop answering login requests before the store and the JWT go.
        try { com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.stop(context, "sign-out") }
        catch (e: Exception) { drops += "smarthome-share-stop"; Log.w(TAG, "DROP: Smart Home login listener not stopped: ${e.message}") }

        notifier?.beginApply()
        try {
            val keyedFiles = stores.filterIsInstance<StoreDecl.KeyedFile>()

            // 1. Resets — before anything is removed.
            for (file in keyedFiles) {
                val sp = context.getSharedPreferences(file.name, Context.MODE_PRIVATE)
                for (fn in file.resets.values.distinct()) {
                    try {
                        SignOutResets.apply(fn, HalitePreferences(context), sp)
                        resetsRun += fn
                    } catch (e: Exception) {
                        drops += "reset:$fn"
                        Log.w(TAG, "DROP: sign-out reset $fn failed (keys ${file.resets.filterValues { it == fn }.keys}): ${e.message}")
                    }
                }
            }

            // 2. Pref files.
            for (store in stores) {
                try {
                    when (store) {
                        is StoreDecl.WholeFile -> if (store.rule == SignOutRule.CLEAR) {
                            val sp = context.getSharedPreferences(store.name, Context.MODE_PRIVATE)
                            val n = sp.all.size
                            sp.edit().clear().commit()
                            cleared[store.name] = n
                        }
                        is StoreDecl.KeyedFile -> {
                            val sp = context.getSharedPreferences(store.name, Context.MODE_PRIVATE)
                            val editor = sp.edit()
                            var n = 0
                            for (key in sp.all.keys) {
                                if (key in store.resets) continue
                                when (store.ruleFor(key)) {
                                    SignOutRule.KEEP -> Unit
                                    SignOutRule.CLEAR -> { editor.remove(key); n++ }
                                    null -> {
                                        // Unreachable in a gated build: the build fails on an undeclared key.
                                        editor.remove(key); n++
                                        undeclared += "${store.name}:$key"
                                        Log.w(TAG, "SIGNOUT_UNDECLARED: ${store.name}/$key has no sign-out declaration — cleared")
                                    }
                                }
                            }
                            editor.commit()
                            cleared[store.name] = n
                        }
                        is StoreDecl.Directory -> if (store.rule == SignOutRule.CLEAR) {
                            val target = File(rootDir(context, store.root) ?: continue, store.path)
                            val count = if (target.exists()) target.walkBottomUp().count { it.isFile } else 0
                            if (target.exists() && !target.deleteRecursively()) {
                                drops += store.name
                                Log.w(TAG, "DROP: could not fully delete ${target.absolutePath}")
                            }
                            dirs[store.name] = count
                        }
                    }
                } catch (e: Exception) {
                    drops += store.name
                    Log.w(TAG, "DROP: sign-out sweep of ${store.name} failed: ${e.message}")
                }
            }
        } finally {
            notifier?.endApply()
        }

        val report = Report(reason, cleared, resetsRun, undeclared, dirs, undeclaredPrefFiles(context, stores), drops)
        for (f in report.undeclaredFiles) {
            Log.w(TAG, "SIGNOUT_UNDECLARED_FILE: shared_prefs/$f.xml has no sign-out declaration — left in place")
        }
        Log.i(TAG, report.summary())
        try { PersistentLog.info("SIGNOUT", report.summary()) } catch (_: Throwable) { }
        return report
    }

    private fun rootDir(context: Context, root: StoreRoot): File? = when (root) {
        StoreRoot.FILES -> context.filesDir
        StoreRoot.CACHE -> context.cacheDir
        StoreRoot.EXTERNAL_FILES -> context.getExternalFilesDir(null)
    }

    /** Pref files on disk the manifest does not name (a library's, or one the gate missed). Logged, never cleared. */
    private fun undeclaredPrefFiles(context: Context, stores: List<StoreDecl>): List<String> {
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        val declared = stores.map { it.name }.toSet()
        return dir.listFiles()?.map { it.name.removeSuffix(".xml") }
            ?.filter { it !in declared && !it.startsWith("WebView") && !it.startsWith("androidx.") }
            ?.sorted() ?: emptyList()
    }
}
