package com.dashieapp.Dashie.halite.apps

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.dashieapp.Dashie.halite.screensaver.FloatingReturnButton

/**
 * Launches an external app in response to a voice "open <app>" command.
 *
 * Resolves the spoken name via [AppLaunchRegistry], stops kiosk lock-task
 * (screen pinning) if active so the launch isn't blocked, starts the app, and
 * shows a [FloatingReturnButton] so the user can get back to Dashie. The return
 * button uses moveTaskToFront (no dashboard reload), so we don't need to touch
 * the screensaver's external-app state machine.
 *
 * The happy-path spoken response ("Opening Netflix.") is produced by the intent
 * classifier; this controller only surfaces failures (not installed / unknown)
 * as a Toast.
 */
class AppLaunchController(private val context: Context) {
    companion object {
        private const val TAG = "AppLaunchController"

        /** Process-lifetime handle set from VoiceComponentWiring, so the realtime
         *  tool dispatcher (which has only a bare Context) can reach the
         *  Activity-scoped controller. Mirrors MusicVoiceTool.instance. */
        @Volatile
        var instance: AppLaunchController? = null

        /**
         * The ONE third-party app launch. Everything that opens another app goes through
         * here — voice, and the `startApplication` HTTP command via both service managers.
         *
         * Context-based rather than instance-based on purpose: [instance] is only set once
         * `VoiceComponentWiring.wireVoiceCallbacks` has run, so an HTTP request arriving early
         * in boot would otherwise have to either fail or grow its own copy of this. Callers with
         * no instance get everything here; only the [FloatingReturnButton] needs the Activity
         * and so lives on the instance method.
         *
         * The lock-task stop is what the bare copies were missing: without it a launch is
         * silently blocked on a pinned kiosk, which is most of the fleet.
         */
        fun launchPackage(context: Context, packageName: String, label: String): LaunchResult {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent == null) {
                Log.w(TAG, "DROP: no launch intent for $packageName — not installed")
                return LaunchResult.NotInstalled(label.ifEmpty { packageName })
            }

            // Stop lock task (screen pinning) so the launch isn't blocked in kiosk mode.
            // Only if actually pinned — Fire tablets / non-pinned devices skip this.
            try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                if (am?.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                    (context as? Activity)?.stopLockTask()
                    Log.i(TAG, "Stopped lock task for app launch")
                }
            } catch (_: Exception) { /* not pinned — safe to ignore */ }

            return try {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                Log.i(TAG, "Launched $label ($packageName)")
                LaunchResult.Launched(label.ifEmpty { packageName }, packageName)
            } catch (e: Exception) {
                Log.e(TAG, "DROP: failed to launch $packageName", e)
                LaunchResult.Failed(label.ifEmpty { packageName }, e.message ?: "unknown")
            }
        }
    }

    /**
     * Outcome of a launch attempt. Exists because the HTTP API must never answer 200 for a
     * launch that did not happen — voice only ever needed a Toast, so [openApp] returned Unit
     * and a caller could not tell success from "I couldn't find an app called ''".
     *
     * Voice callers ignore the return value; Kotlin permits that.
     */
    sealed class LaunchResult {
        data class Launched(val label: String, val packageName: String) : LaunchResult()
        /** We identified the app but it is not on this device. */
        data class NotInstalled(val requested: String) : LaunchResult()
        /** Nothing on the device matched the query at all. */
        data class NotFound(val query: String) : LaunchResult()
        /** Installed and resolvable, but startActivity threw. */
        data class Failed(val label: String, val reason: String) : LaunchResult()

        val ok: Boolean get() = this is Launched

        /** One line suitable for a Toast or an HTTP body. */
        val message: String
            get() = when (this) {
                is Launched -> "Opening $label"
                is NotInstalled -> "$requested isn't installed"
                is NotFound -> "I couldn't find an app called $query"
                is Failed -> "Couldn't open $label ($reason)"
            }
    }

    private var returnButton: FloatingReturnButton? = null

    /** D-083: Dashie has been fully backgrounded since the button went up — see [ReturnButtonLifecycle]. */
    private var hideArmed = false

    init {
        // Cheap, once per wiring — helps us understand device DRM in the field.
        DrmCapabilities.logCapabilities()
        observeHostLifecycle()
    }

    /**
     * D-083: take the return button down when DASHIE comes back, whatever route brought it back
     * — not per return route, of which there are at least five. The rule is [ReturnButtonLifecycle].
     */
    private fun observeHostLifecycle() {
        val owner = context as? LifecycleOwner
        if (owner == null) {
            Log.w(TAG, "DROP: context is not a LifecycleOwner — the return button will only hide when tapped")
            return
        }
        val register = {
            owner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
                val step = ReturnButtonLifecycle.onEvent(event, hideArmed, returnButton?.isShowing() == true)
                hideArmed = step.armed
                when (step.action) {
                    ReturnButtonLifecycle.Action.HIDE -> {
                        Log.i(TAG, "Back in Dashie — hiding the return button")
                        returnButton?.hide()
                    }
                    ReturnButtonLifecycle.Action.DESTROY -> {
                        returnButton?.destroy()
                        returnButton = null
                    }
                    ReturnButtonLifecycle.Action.NONE -> Unit
                }
            })
        }
        // addObserver must run on the main thread; do not assume the wiring's caller is on it.
        if (Looper.myLooper() == Looper.getMainLooper()) register() else Handler(Looper.getMainLooper()).post(register)
    }

    /**
     * Resolve and launch. [knownPackage]/[knownLabel] are set when the classifier
     * already matched a curated app; otherwise [query] is resolved dynamically
     * against installed apps. Must be called on the main thread.
     *
     * @param showReturnButton false = launch without the floating "return to Dashie" button
     *   (`?cmd=startApplication&returnButton=false`). Voice and every other caller keep the default.
     */
    fun openApp(
        query: String,
        knownPackage: String = "",
        knownLabel: String = "",
        showReturnButton: Boolean = true,
    ): LaunchResult {
        // 🔴 SECOND short-circuit of the same defect (row 168). The classifier hands us a curated
        // package; this branch used to build a ResolvedApp from it with `installed=false` and
        // never call resolve(), so the dynamic label match could not run even after resolve()
        // itself was fixed. Both had to change — fixing either alone leaves the bug.
        //
        // A curated package that IS installed still wins immediately. A curated package that is
        // ABSENT now falls through to the dynamic match on the spoken query, which is what finds
        // the platform variant (measured: Fire TV has com.netflix.ninja, labelled "Netflix",
        // while the curated com.netflix.mediaclient is not installed).
        val resolved = if (knownPackage.isNotEmpty() && AppLaunchRegistry.isInstalled(context, knownPackage)) {
            AppLaunchRegistry.ResolvedApp(knownLabel.ifEmpty { knownPackage }, knownPackage, true)
        } else {
            // 🔴 A caller that named a PACKAGE and no query gets told about the package (row 2 of
            // the openApp API conditions). The fall-through below is right for VOICE, where the
            // query carries the spoken name and finds the platform variant — but the HTTP API
            // sends `package` with an empty query, so falling through resolved "" to null and
            // answered "I couldn't find an app called ''", naming nothing the caller had asked
            // for. Only fall through when there is actually a query to match on.
            if (knownPackage.isNotEmpty() && query.isBlank()) {
                Log.w(TAG, "DROP: package $knownPackage is not installed and no query to fall back on")
                val result = LaunchResult.NotInstalled(knownLabel.ifEmpty { knownPackage })
                toast(result.message)
                return result
            }
            if (knownPackage.isNotEmpty()) {
                Log.i(TAG, "Curated package $knownPackage absent — falling back to a label match for '$query'")
            }
            AppLaunchRegistry.resolve(context, query)
        }

        if (resolved == null) {
            Log.w(TAG, "DROP: no app matched for '$query'")
            val result = LaunchResult.NotFound(query)
            toast(result.message)
            return result
        }
        if (!resolved.installed) {
            Log.w(TAG, "DROP: app not installed: ${resolved.label} (${resolved.packageName})")
            val result = LaunchResult.NotInstalled(resolved.label)
            toast(result.message)
            return result
        }

        val result = launchPackage(context, resolved.packageName, resolved.label)
        if (result.ok) {
            if (showReturnButton) presentReturnButton()
            else Log.i(TAG, "Return button not shown — the caller asked for none (returnButton=false)")
        } else {
            toast(result.message)
        }
        return result
    }

    private fun presentReturnButton() {
        hideArmed = false  // a fresh launch; only a STOP after this may arm the hide
        if (returnButton == null) {
            returnButton = FloatingReturnButton(context).apply {
                onReturnClicked = { Log.i(TAG, "Returned to Dashie from launched app") }
            }
        }
        returnButton?.show()
    }

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
