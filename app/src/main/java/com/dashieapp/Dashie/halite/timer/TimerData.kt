package com.dashieapp.Dashie.halite.timer

/**
 * Data model for a timer.
 */
data class TimerData(
    val id: String,
    val slot: Int,
    val label: String,
    val description: String?,
    val durationSeconds: Int,
    val remainingSeconds: Int,
    val state: TimerState,
    val isMinimized: Boolean,
    val createdAt: Long,
    val deviceId: String
) {
    companion object {
        /**
         * Parse timer JSON from JavaScript into TimerData object.
         */
        fun fromJson(timerJson: String): TimerData {
            val json = org.json.JSONObject(timerJson)
            return TimerData(
                id = json.getString("id"),
                slot = json.getInt("slot"),
                label = json.getString("label"),
                description = json.optString("description").takeIf { it.isNotEmpty() },
                durationSeconds = json.getInt("durationSeconds"),
                remainingSeconds = json.getInt("remainingSeconds"),
                state = when (json.getString("state").lowercase()) {
                    "paused" -> TimerState.PAUSED
                    "completed" -> TimerState.COMPLETED
                    else -> TimerState.RUNNING
                },
                isMinimized = json.optBoolean("isMinimized", false),
                createdAt = json.getLong("createdAt"),
                deviceId = json.optString("deviceId", "")
            )
        }
    }

    /**
     * Format remaining time as M:SS or H:MM:SS
     */
    fun formatTime(): String {
        val hours = remainingSeconds / 3600
        val minutes = (remainingSeconds % 3600) / 60
        val seconds = remainingSeconds % 60

        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }

    /**
     * How much of the timer is LEFT, 0-100 — the number the progress bar draws.
     *
     * 🔴 REMAINING, NOT ELAPSED (John, 2026-09-23: *"the timer bar should be a countdown, not a
     * count up. The orange bar starts full and goes down"*). It was elapsed until then, which is
     * what the design specimen animated — a bar that fills as time runs out. John looked at it on
     * the device and said no: a timer drains.
     *
     * ⚠️ RENAMED from `getProgress()` deliberately rather than quietly inverted. "Progress" is
     * exactly the ambiguity that let this ship backwards — it reads equally well as "how far
     * along" and "how much is left", so neither the call site nor its test could be wrong on its
     * face. A name that can only mean one thing cannot be inverted by accident.
     */
    fun remainingPercent(): Int {
        if (durationSeconds == 0) return 0
        return ((remainingSeconds.toFloat() / durationSeconds.toFloat()) * 100).toInt().coerceIn(0, 100)
    }
}

enum class TimerState {
    RUNNING,
    PAUSED,
    COMPLETED
}
