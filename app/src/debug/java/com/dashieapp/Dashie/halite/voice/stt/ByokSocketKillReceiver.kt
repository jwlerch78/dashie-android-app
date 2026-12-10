package com.dashieapp.Dashie.halite.voice.stt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * DEBUG-ONLY fault hook for the "Retry the key first" device proof (VH 2026-10-12, O condition 2): kills the BYOK
 * voice-input socket N ms after `ready`, so the one retry can be DRIVEN instead of waited for. S2 §10's natural death
 * (0.6 s after ready) is not reproducible on demand.
 *
 *   adb shell am broadcast -a com.dashieapp.BYOK_SOCKET_KILL --el after_ms 600 --ei kills 1 \
 *     -n <package>/com.dashieapp.Dashie.halite.voice.stt.ByokSocketKillReceiver
 *   kills=1: the first socket dies, the retry should save the turn.  kills=2: the retry's socket dies too, the turn ends
 *   with `DROP: STT-BYOK: household key failed twice`, no credits.
 *
 * Lives in src/debug only, so neither this class nor its action string exists in a release artifact (proven on the
 * DEX, not the source). In memory, never persisted. Consumed: it disarms itself after [kills] kills, and expires
 * unused after [ARM_WINDOW_MS] so it cannot ambush someone else's run later. Every kill is logged LOUDLY under its own
 * name: many sessions share these tablets, and an unattributed socket death is a phantom regression.
 */
class ByokSocketKillReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "com.dashieapp.BYOK_SOCKET_KILL"
        private const val TAG = "ByokSocketKill"
        const val ARM_WINDOW_MS = 300_000L
        const val EXTRA_AFTER_MS = "after_ms"
        const val EXTRA_KILLS = "kills"

        fun arm(afterMs: Long, kills: Int, handler: Handler = Handler(Looper.getMainLooper())) {
            val total = kills.coerceIn(1, 2)
            val left = AtomicInteger(total)
            val until = SystemClock.elapsedRealtime() + ARM_WINDOW_MS
            PersistentLog.warn(TAG, "BYOK-FAULT-HOOK ARMED (VH debug, $ACTION): the next $total BYOK socket(s) will be " +
                "KILLED ${afterMs}ms after ready; expires unused in ${ARM_WINDOW_MS / 1000}s")
            ByokMidTurnRetry.debugOnByokReady = hook@{ kill ->
                if (SystemClock.elapsedRealtime() > until) {
                    ByokMidTurnRetry.debugOnByokReady = null
                    PersistentLog.warn(TAG, "BYOK-FAULT-HOOK expired unused, disarmed (VH debug)")
                    return@hook
                }
                val n = left.getAndDecrement()
                if (n <= 0) return@hook
                if (n == 1) ByokMidTurnRetry.debugOnByokReady = null
                val which = total - n + 1
                handler.postDelayed({
                    val killed = kill()
                    PersistentLog.warn(TAG, "DROP: BYOK-FAULT-HOOK (VH debug, $ACTION) kill $which/$total: " +
                        (if (killed) "KILLED this BYOK socket ${afterMs}ms after ready. This death is INJECTED, not a regression"
                         else "socket already gone ${afterMs}ms after ready, nothing killed"))
                }, afterMs)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        dropUnreadExtras(intent)
        arm(intent.getLongExtra(EXTRA_AFTER_MS, 600L), intent.getIntExtra(EXTRA_KILLS, 1))
    }

    /**
     * Rule 2 (no silent drops). getLongExtra/getIntExtra cannot tell a MISSING extra from a MISSPELLED one
     * (`--el after-ms 0`) or a MISTYPED one (`--ei after_ms 0` — Bundle.getLong returns the default for an Int),
     * so both arm the 600 ms default while ARMED still prints. Arming is unchanged; this makes the substitution loud.
     */
    private fun dropUnreadExtras(intent: Intent) {
        val extras = intent.extras ?: return
        for (key in extras.keySet()) {
            @Suppress("DEPRECATION") val value = extras.get(key)
            val expected = when (key) {
                EXTRA_AFTER_MS -> java.lang.Long::class.java to "--el"
                EXTRA_KILLS -> java.lang.Integer::class.java to "--ei"
                else -> null
            }
            if (expected == null) {
                PersistentLog.warn(TAG, "DROP: BYOK-FAULT-HOOK (VH debug, $ACTION) unrecognised extra '$key' IGNORED " +
                    "— only $EXTRA_AFTER_MS and $EXTRA_KILLS are read; any value it was meant to set is the DEFAULT")
            } else if (value != null && !expected.first.isInstance(value)) {
                PersistentLog.warn(TAG, "DROP: BYOK-FAULT-HOOK (VH debug, $ACTION) extra '$key' is a " +
                    "${value.javaClass.simpleName}, not ${expected.first.simpleName} — IGNORED, the DEFAULT is used; " +
                    "send it with ${expected.second}")
            }
        }
    }
}
