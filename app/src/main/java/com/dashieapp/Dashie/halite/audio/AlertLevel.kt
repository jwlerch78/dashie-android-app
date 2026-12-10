package com.dashieapp.Dashie.halite.audio

/**
 * How loud Dashie's alert sounds are, as one user-facing choice.
 *
 * 🔴 WHY THIS TYPE EXISTS (John, 2026-09-23). The amplitude for chimes and for the timer alarm was
 * a single `alertVolume` float that no control on any screen pointed at, and a *separate* boolean
 * `alertsMuted` that the sidebar bell toggled. Two pieces of state for one idea, one of them
 * invisible — so "make the timer louder" had no answer a user could act on, and the fact that
 * camera chimes and the timer alarm shared a volume was accidental rather than designed.
 *
 * John's fix was to make the sharing *visible*: one labelled control, cycled from the bell already
 * in the volume popout. That turns the shared scalar from a defect into a stated behavior — a user
 * who sets Loud can see it is one alert level, not a per-sound setting.
 *
 * ⚠️ [forTimerAlarm] IS THE LOAD-BEARING PART OF THIS FILE, and it is here rather than inside
 * `startAlarm()` on purpose. John: *"off for a timer is just quiet."* A camera chime is ambient and
 * may be silenced outright; a timer alarm was **explicitly asked for by a person and is
 * time-critical**, so it never goes fully silent — OFF collapses to [QUIET] instead. Written as a
 * named function because an `if (level == OFF && isAlarm)` buried in a playback routine is exactly
 * the shape someone deletes while "simplifying", and the failure mode is a timer that silently
 * never rings.
 */
enum class AlertLevel {
    /** Chimes silenced. A timer alarm still sounds — see [forTimerAlarm]. */
    OFF,
    QUIET,
    NORMAL,
    LOUD;

    /**
     * Playback amplitude, 0.0..1.0, applied to the generated PCM / SoundPool volume.
     *
     * NORMAL is 0.40f, which is what `alertVolume` defaulted to before this type existed — so a
     * device that never touches the control sounds exactly as it did.
     */
    val amplitude: Float
        get() = when (this) {
            OFF -> 0f
            QUIET -> 0.15f
            NORMAL -> 0.40f
            LOUD -> 0.85f
        }

    /**
     * The level a TIMER ALARM plays at. Identity for everything except [OFF], which becomes
     * [QUIET]: a timer is a thing the user asked for and expects to hear.
     */
    fun forTimerAlarm(): AlertLevel = if (this == OFF) QUIET else this

    companion object {
        /** Unchanged behavior for a device that has never touched the control. */
        val DEFAULT = NORMAL

        /**
         * The next level when the bell is tapped: Off → Quiet → Normal → Loud → Off.
         *
         * Ascending, so the first tap from the resting state makes things LOUDER. A cycle that
         * went quieter first would read as a mute button, which is what this control used to be.
         */
        fun next(current: AlertLevel): AlertLevel = when (current) {
            OFF -> QUIET
            QUIET -> NORMAL
            NORMAL -> LOUD
            LOUD -> OFF
        }

        /**
         * The level whose [amplitude] is closest to [raw].
         *
         * ⚠️ EXISTS FOR THE LEGACY FLOAT WRITERS, not for new code. `alertVolume` is set from
         * the HA config blob (JsBridgeHaDelegate), a camera bridge delegate and the old 1-10
         * Settings slider. Those are contracts and remote callers; dropping them would make a
         * remote setting silently stop working. Mapping onto the nearest level keeps ONE stored
         * truth instead of restoring the two-values-for-one-idea problem this type removed.
         * 0f is OFF exactly, so an explicit remote mute stays a mute rather than rounding to QUIET.
         */
        fun nearest(raw: Float): AlertLevel {
            if (raw <= 0f) return OFF
            return entries.filter { it != OFF }.minBy { kotlin.math.abs(it.amplitude - raw) }
        }

        /** Tolerant parse for the stored string; anything unrecognised is [DEFAULT]. */
        fun fromStorage(raw: String?): AlertLevel =
            entries.firstOrNull { it.name == raw } ?: DEFAULT
    }
}
