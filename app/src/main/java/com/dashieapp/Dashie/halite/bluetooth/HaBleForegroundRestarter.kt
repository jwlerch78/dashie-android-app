package com.dashieapp.Dashie.halite.bluetooth

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 14 gives a foreground service location access (and so Bluetooth scan RESULTS) only if it was STARTED while the
 * app was in front. Started from the background (BootReceiver after a reboot), the scanner runs blind for its whole life;
 * bringing the app to the front later does not fix that (measured 10-04, plan P9 "Android-14 start rule").
 *
 * So whenever Dashie comes to the front and the running scanner was started in the background, restart it from here, the
 * foreground. A wall tablet with startOnBoot ON gets there seconds after a reboot; with it OFF, the first time someone
 * opens Dashie (the status says "Open Dashie once" until then). John, 10-04: this for Friday; "Allow all
 * the time" (background location) later.
 */
object HaBleForegroundRestarter {

    private const val TAG = "HaBleScanner"
    private val installed = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    /** Is the app in front right now? Call on the main thread. */
    fun appInFront(): Boolean = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** Idempotent; safe from any thread (the observer is added on the main thread). */
    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val app = context.applicationContext
        main.post {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = restartIfBackgroundStarted(app)
            })
        }
    }

    /**
     * Called by a scanner instance that started out of view. Covers the ORDER race the app-wide observer misses (measured
     * 10-04, startOnBoot ON): BootReceiver starts the service and launches the activity together; the process reached
     * STARTED before the service was running, and the service started before the process was STARTED, so neither check
     * fired and the scanner stayed blind. addObserver REPLAYS the current state, so this one-shot fires whichever came
     * first, as soon as the app is in front.
     */
    fun restartWhenInFront(context: Context) {
        val app = context.applicationContext
        main.post {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    lifecycle.removeObserver(this)
                    restartIfBackgroundStarted(app)
                }
            })
        }
    }

    private fun restartIfBackgroundStarted(context: Context) {
        val stats = HaBleScannerService.Stats
        if (!stats.running || stats.startedInFront) return
        Log.i(TAG, "SMARTHOME_BLE_RESTART from the foreground (the running scanner was started in the background)")
        val intent = Intent(context, HaBleScannerService::class.java)
        context.stopService(intent)
        // Let onDestroy run before the new start, so the new instance is created (and typed) from the foreground.
        main.postDelayed({
            if (appInFront()) runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "DROP: foreground restart of the Bluetooth scanner failed: $it") }
            else HaBleScannerService.sync(context)
        }, 500)
    }
}
