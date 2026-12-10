package com.dashieapp.Dashie.halite

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import androidx.lifecycle.LifecycleOwner

/**
 * Manages motion/proximity detection to wake the screen when someone approaches.
 *
 * Detection methods (in order of preference):
 * 1. RTSP stream motion detection (if RTSP streaming is active with motion enabled)
 *    - Motion is detected from the RTSP stream frames in RtspCameraServer
 *    - This mode is set externally when RTSP motion detection is active
 * 2. Camera-based visual motion detection (most reliable, like Fully Kiosk)
 * 3. Proximity sensor (if available)
 * 4. Light sensor (fallback)
 *
 * When motion is detected and the screen is dimmed, it triggers a wake callback.
 *
 * Note: When RTSP motion detection is active, this manager delegates to the RTSP
 * stream's motion detection instead of running its own camera capture. This prevents
 * camera resource conflicts.
 */
class MotionWakeManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner? = null,
    private val useCameraDetection: Boolean = true,
    private val useFaceDetection: Boolean = false,
    private val faceDistancePercent: Float = 0.15f,
    private val onMotionDetected: () -> Unit,
    // Presence keep-alive (face mode only): invoked while a face stays in view so the
    // caller can reset the inactivity timer and keep the screen awake. Distinct from
    // onMotionDetected (the wake trigger). Null in camera/motion mode.
    //
    // 🔴 ROW 200 — the Boolean is `faceCloseEnough`, the SAME verdict that decides a wake-from-off,
    // computed once in FaceWakeDetector. This comment used to say the callback "fires for any
    // detected face, including a still one below the wake distance", which was true and was the
    // bug: consumers reset the dimmer timer for a face at any distance, so the screensaver woke
    // from ~10 ft (Lenovo Tab M11). Consumers must now honour the verdict.
    private val onFaceKeepAlive: ((faceCloseEnough: Boolean) -> Unit)? = null,
    /**
     * Seam for constructing the camera detector, so a JVM test can COUNT how many detectors are
     * built and pin the contract that a DESTROYED manager builds none (see [destroy] and
     * `MotionWakeManagerDetectorReplacementTest`).
     *
     * ⚠️ It is a CONSTRUCTOR parameter rather than a property because `init` calls
     * [determineDetectionMode] — a property could not be injected before the first detector was
     * already built.
     *
     * The real `CameraMotionDetector` needs a `LifecycleOwner` and a live CameraX stack, so
     * nothing in a JVM test can build one; without this seam the contract would be untestable by
     * construction and the leak it guards would rest on a device walk alone.
     *
     * The default IS the production constructor, so behaviour is unchanged for every caller.
     */
    internal val detectorFactory: (
        Context,
        LifecycleOwner,
        () -> Unit,
        (String) -> Unit
    ) -> CameraMotionDetector = { ctx, owner, onMotion, onError ->
        CameraMotionDetector(ctx, owner, onMotionDetected = onMotion, onCameraError = onError)
    }
) : SensorEventListener {

    companion object {
        private const val TAG = "MotionWakeManager"
        // Debounce time to prevent rapid wake/dim cycles
        private const val WAKE_DEBOUNCE_MS = 1000L
    }

    private val sensorManager: SensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var proximitySensor: Sensor? = null
    private var lightSensor: Sensor? = null
    private var cameraMotionDetector: CameraMotionDetector? = null
    private var faceWakeDetector: FaceWakeDetector? = null

    /**
     * The camera motion threshold the caller asked for, remembered so it can be re-applied
     * to EVERY detector instance — not just whichever one happened to exist when the caller
     * pushed it.
     *
     * 🔴 Why this field exists (Reddit report, Lenovo Tab M11, 2026-09-07 upload
     * `24aa9406b8407940`): `setCameraThreshold()` did `cameraMotionDetector?.setThreshold(v)`
     * and nothing else. The `?.` makes it a SILENT NO-OP when the detector does not exist
     * yet — and the detector is nulled and rebuilt at four separate sites in this file, so a
     * user's setting was discarded on every camera restart. His report is the proof: he had
     * set 20, and the running detector logged `threshold=5.00%`, which is
     * `CameraMotionDetector.DEFAULT_MOTION_THRESHOLD_PERCENT`. A person at 10 ft scores
     * 6-10%, so it woke on him constantly and no amount of adjusting the slider changed it.
     *
     * `faceDistancePercent` was always applied at construction (see the FaceWakeDetector
     * block below) — the motion threshold simply never got the same treatment.
     */
    private var cameraThresholdPercent: Double? = null

    // The RTSP-handoff re-determination is deferred 2 s (see disableRtspMotionMode). Both of
    // these exist so destroy() can cancel that pending work: a manager replaced inside the
    // window used to leave a callback running that built and bound a camera nobody owned.
    private val redetermineHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingRedetermine: Runnable? = null
    private var isDestroyed = false

    private var isEnabled = false
    private var isScreenDimmed = false
    private var lastWakeTime = 0L

    // Proximity sensor state
    private var lastProximityValue = -1f
    private var proximityMaxRange = 5f

    // Light sensor state (fallback if no proximity sensor)
    private val lightTracker = LightWakeRule.Tracker()

    /**
     * Lux change that triggers a wake (board D-027). Was a `var = 50f` assigned from nowhere — a
     * constant in a variable's clothes, and the whole of Atif's report: a hand moves ambient light
     * a few lux and never reaches 50, a flashlight moves it hundreds and does. Full history and
     * this default's rationale lives on [ScreensaverPreferences.brightnessWakeLux].
     *
     * ⚠️ A delta from the tracker's resting level, not an absolute. Device-local, not synced.
     *
     * ⚠️ **ONLY REACHED IN `DetectionMode.LIGHT`, WHICH MOST DEVICES NEVER ENTER.**
     * [fallbackToSensorDetection] picks PROXIMITY first and returns, and the user's "Brightness
     * Sensor" choice never enters that function — so on a proximity-equipped device this is never
     * read, under a setting that says it uses the light sensor. Do not read a working calibration
     * here as proof it applies everywhere.
     */
    private val screensaverPrefs by lazy { ScreensaverPreferences(context) }

    /** 🔴 A GETTER, NOT A CAPTURED VALUE (2026-09-22). It was read once at construction, so saving a
     *  new threshold in the calibration dialog changed nothing until the manager was rebuilt — the
     *  user's second symptom of "it isn't saving", and the one that survives a correct write.
     *  SharedPreferences is an in-memory map after first load, so reading per sample is cheap. */
    private val lightChangeThreshold: Float
        get() = screensaverPrefs.brightnessWakeLux.toFloat()

    // Detection mode
    private var detectionMode: DetectionMode = DetectionMode.NONE

    enum class DetectionMode {
        RTSP,       // Motion detection via RTSP stream (handled externally)
        CAMERA,     // Visual motion detection (preferred)
        FACE,       // Camera motion + ML Kit face detection (two-stage)
        PROXIMITY,  // Proximity sensor
        LIGHT,      // Light sensor (fallback)
        NONE        // No detection available
    }

    // Flag to indicate RTSP is handling motion detection externally
    private var rtspMotionEnabled = false

    init {
        // Log all available sensors for debugging
        logAvailableSensors()

        // Determine detection mode
        determineDetectionMode()
    }

    private fun determineDetectionMode() {
        // Try camera first if enabled and lifecycle owner available
        if (useCameraDetection && lifecycleOwner != null) {
            try {
                // In face mode, motion triggers face search instead of direct wake
                val motionCallback: () -> Unit = if (useFaceDetection) {
                    { onMotionTriggeredForFace() }
                } else {
                    { triggerWake("camera motion") }
                }

                cameraMotionDetector = detectorFactory(
                    context,
                    lifecycleOwner,
                    motionCallback,
                    { error -> handleCameraError(error) }
                )
                // Re-apply the user's threshold to this NEW instance. Without this the
                // detector runs at its hardcoded default and the setting is silently lost
                // on every rebuild — see [cameraThresholdPercent].
                applyCameraThreshold("detector created")
                // Check if camera is actually available before committing
                if (cameraMotionDetector?.hasCamera() == true) {
                    if (useFaceDetection) {
                        faceWakeDetector = FaceWakeDetector(
                            onFaceDetected = { triggerWake("face confirmed") }
                        ).apply {
                            minFaceSizePercent = faceDistancePercent
                            onFacePresent = onFaceKeepAlive
                        }
                        cameraMotionDetector?.setFaceWakeDetector(faceWakeDetector)
                        detectionMode = DetectionMode.FACE
                        Log.i(TAG, "✓ Using FACE detection (camera motion → ML Kit face → wake)")
                    } else {
                        detectionMode = DetectionMode.CAMERA
                        Log.i(TAG, "✓ Using CAMERA for motion detection (like Fully Kiosk)")
                    }
                    return
                } else {
                    Log.w(TAG, "Camera motion detection not available - no camera on device")
                    cameraMotionDetector = null
                    faceWakeDetector?.destroy()
                    faceWakeDetector = null
                }
            } catch (e: Exception) {
                Log.w(TAG, "Camera motion detection not available: ${e.message}")
            }
        }

        // Fallback to sensor-based detection
        fallbackToSensorDetection()
    }

    /**
     * Called when motion is detected in face mode.
     * Notifies the face detector which starts/extends face search with cooldown.
     */
    private fun onMotionTriggeredForFace() {
        val detector = faceWakeDetector ?: return
        detector.onMotionDetected()
    }

    /**
     * Handle camera errors by attempting recovery, then falling back to sensor detection.
     */
    private fun handleCameraError(error: String) {
        Log.e(TAG, "Camera error: $error")

        // CameraMotionDetector has its own internal recovery (watchdog + auto-retry).
        // Only fall back to sensors if it has truly given up (max recovery attempts exhausted).
        if (cameraMotionDetector?.hasFailed() == true) {
            Log.e(TAG, "Camera has permanently failed - falling back to sensor detection")
            PersistentLog.warn(
                "MOTION",
                "Camera detection permanently failed — falling back to sensors. Wake-on-face/camera will no longer work."
            )
            cameraMotionDetector?.destroy()
            cameraMotionDetector = null
            faceWakeDetector?.destroy()
            faceWakeDetector = null
            fallbackToSensorDetection()

            // If we were running, restart with sensor detection
            if (isEnabled) {
                isEnabled = false
                start()
            }
        } else {
            Log.i(TAG, "Camera error is transient - CameraMotionDetector will attempt recovery")
        }
    }

    /**
     * Set up sensor-based detection as fallback
     */
    private fun fallbackToSensorDetection() {
        // Try proximity sensor
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        if (proximitySensor != null) {
            proximityMaxRange = proximitySensor!!.maximumRange
            detectionMode = DetectionMode.PROXIMITY
            Log.i(TAG, "✓ Using PROXIMITY sensor: ${proximitySensor!!.name} (max range: $proximityMaxRange)")
            return
        }
        Log.w(TAG, "✗ No proximity sensor available")

        // Fallback to light sensor
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (lightSensor != null) {
            detectionMode = DetectionMode.LIGHT
            Log.i(TAG, "✓ Using LIGHT sensor as fallback: ${lightSensor!!.name}")
            return
        }

        Log.w(TAG, "✗ No light sensor available either - motion wake disabled")
        detectionMode = DetectionMode.NONE
    }

    private fun logAvailableSensors() {
        val allSensors = sensorManager.getSensorList(Sensor.TYPE_ALL)
        Log.i(TAG, "=== Available Sensors (${allSensors.size} total) ===")

        // Log proximity and light sensors specifically
        val proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        val light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)

        Log.i(TAG, "Proximity: ${proximity?.name ?: "NOT AVAILABLE"}")
        Log.i(TAG, "Light: ${light?.name ?: "NOT AVAILABLE"}")

        // Log all sensor types for debugging
        allSensors.forEach { sensor ->
            Log.d(TAG, "  - ${sensor.name} (type=${sensor.type}, vendor=${sensor.vendor})")
        }
        Log.i(TAG, "==========================================")
    }

    /**
     * Start listening for motion/proximity events
     */
    fun start() {
        if (isEnabled) return

        when (detectionMode) {
            DetectionMode.RTSP -> {
                // RTSP mode - motion detection is handled externally by RtspCameraServer
                // Nothing to start here, just mark as enabled
                isEnabled = true
                Log.i(TAG, "Motion wake started (using RTSP stream - handled externally)")
                PersistentLog.info("MOTION", "Motion wake started — mode=RTSP (external)")
            }
            DetectionMode.CAMERA, DetectionMode.FACE -> {
                cameraMotionDetector?.start()
                // Arm immediately so detection runs whenever motion wake is active — not
                // only during the screensaver (which is the only thing that used to arm it,
                // via onScreenDimmed). This is the always-on camera: presence keeps the
                // screen awake while it's on, and wakes it while it's off — including a
                // power-button-off, which never triggers our onScreenDimmed arm path. Without
                // this, a refresh/mode-change leaves the detector disarmed until the next
                // screensaver cycle, so a power-button-off wouldn't wake (intermittently).
                cameraMotionDetector?.enable()
                if (detectionMode == DetectionMode.FACE) {
                    faceWakeDetector?.onMotionDetected()
                }
                isEnabled = true
                val modeLabel = if (detectionMode == DetectionMode.FACE) "face" else "camera"
                Log.i(TAG, "Motion wake started (using $modeLabel, armed)")
                PersistentLog.info("MOTION", "Motion wake started — mode=$modeLabel (armed)")
            }
            DetectionMode.PROXIMITY, DetectionMode.LIGHT -> {
                val sensor = proximitySensor ?: lightSensor
                if (sensor != null) {
                    sensorManager.registerListener(
                        this,
                        sensor,
                        SensorManager.SENSOR_DELAY_NORMAL
                    )
                    isEnabled = true
                    Log.i(TAG, "Motion wake started (using ${sensor.name})")
                    PersistentLog.info("MOTION", "Motion wake started — mode=${detectionMode.name.lowercase()} sensor=${sensor.name}")
                }
            }
            DetectionMode.NONE -> {
                Log.w(TAG, "Cannot start - no detection methods available")
                PersistentLog.warn("MOTION", "Motion wake cannot start — no detection methods available")
            }
        }
    }

    /**
     * Stop listening for motion/proximity events
     */
    fun stop() {
        if (!isEnabled) return

        isEnabled = false

        when (detectionMode) {
            DetectionMode.RTSP -> {
                // RTSP mode - nothing to stop here, handled externally
                Log.d(TAG, "Motion wake stopped (RTSP mode)")
            }
            DetectionMode.CAMERA, DetectionMode.FACE -> {
                cameraMotionDetector?.stop()
                faceWakeDetector?.stopSearching()
            }
            DetectionMode.PROXIMITY, DetectionMode.LIGHT -> {
                sensorManager.unregisterListener(this)
            }
            DetectionMode.NONE -> {}
        }

        Log.i(TAG, "Motion wake stopped")
    }

    /**
     * Notify the manager that the screen has been dimmed
     * This enables motion detection to wake the screen
     */
    fun onScreenDimmed() {
        isScreenDimmed = true

        when (detectionMode) {
            DetectionMode.CAMERA, DetectionMode.FACE -> {
                cameraMotionDetector?.enable()
                // In face mode, immediately start a face search so someone standing
                // still looking at the screen when it dims gets detected right away
                // (without needing to move first to trigger motion detection)
                if (detectionMode == DetectionMode.FACE) {
                    faceWakeDetector?.onMotionDetected()
                    Log.i(TAG, "Face mode: auto-triggering face search on screen dim")
                }
            }
            DetectionMode.LIGHT -> {
                // Reset light baseline when screen dims
                lightTracker.reset()
            }
            else -> {}
        }

        Log.d(TAG, "Screen dimmed - motion wake armed (mode: $detectionMode)")
    }

    /**
     * Notify the manager that the screen has been woken
     * This disables motion detection until screen dims again
     */
    fun onScreenWoken() {
        isScreenDimmed = false

        if (detectionMode == DetectionMode.CAMERA || detectionMode == DetectionMode.FACE) {
            // Keep the camera detector ARMED while the screen is on (always-on camera) so
            // the active mode's own signal holds the screen awake by resetting the inactivity
            // timer: motion in CAMERA mode, a present face in FACE mode (via onFacePresent).
            // The wake callback resetTimer()s instead of waking when the screen is already on,
            // so this never causes spurious wakes — it just prevents the screensaver from
            // starting while the user is present, without requiring a screen touch.
            cameraMotionDetector?.enable()
            if (detectionMode == DetectionMode.FACE) {
                // (Re)start a face search so a still face is continuously confirmed and keeps
                // resetting the timer; presence reposts the cooldown so it stays alive.
                faceWakeDetector?.onMotionDetected()
            }
        }

        Log.d(TAG, "Screen woken - detection kept armed for presence keep-alive (mode: $detectionMode)")
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabled || !isScreenDimmed) return

        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> handleProximityEvent(event)
            Sensor.TYPE_LIGHT -> handleLightEvent(event)
        }
    }

    private fun handleProximityEvent(event: SensorEvent) {
        val distance = event.values[0]

        // Proximity sensor typically returns:
        // - 0 (or small value) when something is near
        // - maxRange when nothing is near
        val isNear = distance < proximityMaxRange

        // Detect transition from far to near (something approaching)
        if (isNear && (lastProximityValue < 0 || lastProximityValue >= proximityMaxRange)) {
            triggerWake("proximity")
        }

        lastProximityValue = distance
    }

    private fun handleLightEvent(event: SensorEvent) {
        // The tracker owns the resting level AND the re-anchor-on-wake, so the calibration
        // dialog plots exactly what this line decides. Sharing delta()/wakes() alone was not
        // enough — the two baselines drifted apart. See LightWakeRule.Tracker.
        val r = lightTracker.observe(event.values[0], lightChangeThreshold) ?: return
        if (r.crossed) {
            triggerWake("light change ${r.delta.toInt()} lux > threshold ${lightChangeThreshold.toInt()} lux")
        }
    }

    private fun triggerWake(reason: String) {
        val now = System.currentTimeMillis()

        // Debounce to prevent rapid triggers
        if (now - lastWakeTime < WAKE_DEBOUNCE_MS) {
            return
        }

        lastWakeTime = now
        Log.i(TAG, "Motion detected ($reason) - waking screen")
        // 🔴 DURABLE, ON EVERY PATH (board D-027, 2026-09-21). `triggerWake` logged with `Log.i`
        // only, so no wake event had ever reached prod diagnostics. John's 1.1.6 ruling — LIGHT
        // whenever a light sensor exists, reversing proximity-first — is deferred so it can be
        // flipped on this evidence rather than on reasoning about binary proximity parts.
        // ⚠️ A START LINE IS NOT EVIDENCE THE FEATURE IS ON — measured on the Samsung
        // `R9JT10FWLQE`, 2026-09-22, before it decided that ruling. It emitted `Motion wake started
        // — mode=light sensor=dual_light` at 01:00:04 and UNREGISTERED the sensor 3.6 s later
        // (dumpsys); zero wake lines in ~18 h across 3 log files, and no motion
        // key in ANY shared_prefs file, so `motion_wake_for_sleep` is its `false` default. `stop()`
        // writes nothing durable, so the start line is the only trace and it names a mode the
        // device never ran. ⇒ "start line, no wake line" is ambiguous ONLY FROM THE LOGS: the PREF
        // discriminates it — no `motion_wake_for_sleep` key = off (d9, 09-23). The figure ("5 of 18 run
        // proximity") counts START lines, so those 5 must be separated from devices with motion
        // wake off before it decides anything. Clean fix: a durable counterpart in [stop] —
        // deferred, behavior-adjacent, 1.1.5 cuts tomorrow.
        //
        // ⚠️ ONE PRODUCER. Every path funnels through here, so only the reason string varies. Do
        // not add a second durable wake line at a call site: two producers drift.
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.info(
            "MOTION_WAKE", "wake fired: mode=$detectionMode reason=$reason"
        )
        onMotionDetected()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed for our use case
    }

    /**
     * Check if motion wake is available on this device
     */
    fun isAvailable(): Boolean = detectionMode != DetectionMode.NONE || rtspMotionEnabled

    /**
     * Get the current detection mode
     */
    fun getDetectionMode(): DetectionMode = detectionMode

    /**
     * Set the camera motion detection threshold (1-20)
     * Only has effect when using camera detection mode
     * Higher value = less sensitive (more motion required to trigger)
     */
    fun setCameraThreshold(value: Int) {
        setCameraThreshold(value.toDouble())
    }

    /**
     * Set the camera motion detection threshold with decimal support (0.5 - 20.0)
     * Only has effect when using camera detection mode
     */
    fun setCameraThreshold(value: Double) {
        cameraThresholdPercent = value
        applyCameraThreshold("caller set")
    }

    /**
     * Push [cameraThresholdPercent] into the live detector, and say so out loud either way.
     *
     * The drop is logged (standing rule 2): a threshold that cannot be applied because no
     * detector exists is exactly the condition that hid this bug, and it must never again be
     * invisible. `PersistentLog` rather than `Log.i` because the users who hit this report it
     * hours later — a logcat line would be long gone, and the whole diagnosis of the M11 case
     * rested on the effective threshold being recoverable from a submitted report.
     */
    private fun applyCameraThreshold(reason: String) {
        val value = cameraThresholdPercent ?: return
        val detector = cameraMotionDetector
        if (detector == null) {
            PersistentLog.warn(
                "MOTION",
                "DROP: camera threshold $value% not applied ($reason) — no detector yet; " +
                    "will re-apply when one is created"
            )
            return
        }
        detector.setThreshold(value)
        PersistentLog.info("MOTION", "Camera threshold applied: $value% ($reason)")
    }

    /**
     * Enable RTSP motion detection mode.
     *
     * When enabled, this manager stops camera detection to release the camera for RTSP
     * and falls back to sensor-based detection (proximity or light sensor).
     *
     * Note: RootEncoder's Camera1 API doesn't expose frames for analysis, so we can't
     * do motion detection from the RTSP stream. Instead, we use sensor-based fallback.
     *
     * This prevents camera resource conflicts between the local CameraMotionDetector
     * and the RtspCameraServer.
     */
    fun enableRtspMotionMode() {
        if (rtspMotionEnabled) return

        // 🔴 RTSP ONLY OWNS THE CAMERA, SO IT MAY ONLY EVICT A CAMERA DETECTOR (2026-09-22).
        // This disabled the manager unconditionally, so starting RTSP also killed BRIGHTNESS
        // wake — a mode that never touches the camera. Samsung: rtsp on → light listener gone
        // 3.55 s after registering, never back; rtsp off → live at +45 s. That is the "motion
        // wake is dead" symptom, and NOT what it looked like (a dim that never came).
        // ⚠️ `HaliteScreenController.setupMotionWake` pre-checks the same rule from prefs, and
        // says brightness "is intentionally left alone" — true of that function, false of the
        // system, since MainServiceManager:195 and two wiring sites call this directly. THIS
        // guard is authoritative; that pre-check is redundant defence. Kotlin-internal.
        if (detectionMode != DetectionMode.CAMERA && detectionMode != DetectionMode.FACE) {
            // DURABLE, not Log.i — logcat-only markers are unreadable on tag-filtering panels.
            PersistentLog.warn("MOTION", "DROP: RTSP handoff declined — mode=$detectionMode not camera")
            return
        }
        rtspMotionEnabled = true

        // Release the camera for RTSP. (Two locals here were assigned and never read; dropped.)
        cameraMotionDetector?.stop()
        cameraMotionDetector?.destroy()
        cameraMotionDetector = null
        faceWakeDetector?.destroy()
        faceWakeDetector = null

        // RTSP now handles motion via Camera2MotionVideoSrc; no sensor fallback, which also
        // prevents a bogus LIGHT fallback firing when the screen turns off.
        stop()
        detectionMode = DetectionMode.NONE
        Log.i(TAG, "RTSP motion mode enabled - MotionWakeManager disabled (RTSP handles motion)")
    }

    /**
     * Disable RTSP motion detection mode.
     *
     * When disabled, this manager will re-evaluate available detection methods
     * and may restart camera-based detection if available.
     */
    fun disableRtspMotionMode() {
        if (!rtspMotionEnabled) return

        rtspMotionEnabled = false
        Log.i(TAG, "RTSP motion mode disabled - waiting for RTSP server restart before re-enabling")

        // IMPORTANT: Delay before re-determining detection mode
        // The RTSP server needs time to fully restart and reclaim the camera.
        // On slower devices (Samsung tablet, ONN stick), jumping in too quickly
        // causes camera resource conflicts between RTSP and MotionWakeManager.
        // This delay is longer than the RTSP restart delay (1.5s) to ensure it completes first.
        // 🔴 The runnable is HELD so destroy() can cancel it. Before this, the handler was
        // created inline and nothing kept a reference, so a manager that was destroyed inside
        // this 2 s window left a live callback nobody could stop — see destroy() and the
        // isDestroyed guard below for the leak this caused.
        val redetermine = Runnable {
            if (isDestroyed) {
                // Reached when refreshMotionWake() replaced this manager inside the 2 s window
                // (HaliteScreenController.setupMotionWake:627 destroys the old one). Without
                // this guard the orphan went on to build and BIND a CameraMotionDetector that
                // no live object referenced, so nothing could ever destroy it.
                Log.w(TAG, "DROP: RTSP handoff re-determination fired on a DESTROYED " +
                    "MotionWakeManager — skipping. Running it would bind a camera nobody owns.")
                return@Runnable
            }
            Log.i(TAG, "Re-determining detection mode after RTSP handoff delay")

            // Re-determine the best detection mode (recreates CameraMotionDetector)
            determineDetectionMode()

            // Always restart - enableRtspMotionMode() called stop() which set isEnabled=false,
            // so we must call start() to bind CameraX and resume frame delivery.
            start()

            // If screen is already dimmed, arm detection immediately
            if (isScreenDimmed) {
                cameraMotionDetector?.enable()
                Log.d(TAG, "Screen is dimmed - arming motion detection immediately after RTSP handoff")
            }
        }
        pendingRedetermine = redetermine
        redetermineHandler.postDelayed(redetermine, 2000)  // 2s delay - longer than RTSP restart
    }

    /**
     * Check if RTSP motion mode is active
     */
    fun isRtspMotionMode(): Boolean = rtspMotionEnabled

    /**
     * Get the current motion score from camera detection for graph visualization.
     * Returns 0.0 if camera detection is not active or no score available yet.
     */
    fun getCurrentMotionScore(): Double {
        val score = if (detectionMode == DetectionMode.CAMERA || detectionMode == DetectionMode.FACE) {
            val cameraScore = cameraMotionDetector?.getCurrentMotionScore() ?: 0.0
            Log.d(TAG, "getCurrentMotionScore: mode=$detectionMode, cameraScore=$cameraScore, detector=${if (cameraMotionDetector != null) "exists" else "null"}")
            cameraScore
        } else {
            Log.d(TAG, "getCurrentMotionScore: mode=$detectionMode (not CAMERA/FACE)")
            0.0
        }
        Log.d(TAG, "📊 getCurrentMotionScore: mode=$detectionMode, score=$score, detector=${cameraMotionDetector != null}")
        return score
    }

    /**
     * Enable graph mode - camera scores motion for visualization without triggering wake events.
     * This allows the motion graph to work even when the screen isn't dimmed.
     */
    fun enableGraphMode() {
        if (detectionMode == DetectionMode.CAMERA || detectionMode == DetectionMode.FACE) {
            cameraMotionDetector?.enableGraphMode()
        }
    }

    /**
     * Disable graph mode
     */
    fun disableGraphMode() {
        if (detectionMode == DetectionMode.CAMERA || detectionMode == DetectionMode.FACE) {
            cameraMotionDetector?.disableGraphMode()
        }
    }

    // Track if we created a temporary face detector for settings dialog testing
    private var tempFaceDetector = false

    /**
     * Set face detection test callback for settings dialog indicator.
     * When non-null, enables face test mode (frames analyzed regardless of search state).
     * When null, disables test mode and clears callback.
     *
     * If no FaceWakeDetector exists (user is in camera mode previewing face mode),
     * creates one temporarily and attaches it to the CameraMotionDetector.
     */
    fun setFaceTestCallback(callback: ((Int) -> Unit)?) {
        if (callback != null) {
            var detector = faceWakeDetector
            // Create temporary face detector if none exists but camera is available
            if (detector == null && cameraMotionDetector != null) {
                detector = FaceWakeDetector(onFaceDetected = { /* no-op in test mode */ }).apply {
                    minFaceSizePercent = faceDistancePercent
                }
                faceWakeDetector = detector
                cameraMotionDetector?.setFaceWakeDetector(detector)
                tempFaceDetector = true
                Log.d(TAG, "Created temporary FaceWakeDetector for settings dialog test (minFace=${faceDistancePercent})")
            }
            detector?.onFaceResult = callback
            detector?.enableTestMode()
        } else {
            faceWakeDetector?.disableTestMode()
            faceWakeDetector?.onFaceResult = null
            // Destroy temporary face detector
            if (tempFaceDetector) {
                faceWakeDetector?.destroy()
                faceWakeDetector = null
                cameraMotionDetector?.setFaceWakeDetector(null)
                tempFaceDetector = false
                Log.d(TAG, "Destroyed temporary FaceWakeDetector")
            }
        }
    }

    /**
     * Update face distance filter on the live face detector.
     * Used by settings dialog for real-time preview when user changes distance.
     */
    fun updateFaceDistance(percent: Float) {
        faceWakeDetector?.minFaceSizePercent = percent
        Log.d(TAG, "Updated face distance to ${(percent * 100).toInt()}%")
    }

    /**
     * Get diagnostic info for troubleshooting motion wake issues.
     */
    fun getDiagnostics(): String {
        val sb = StringBuilder()
        sb.appendLine("Detection Mode: $detectionMode")
        sb.appendLine("Enabled: ${if (isEnabled) "Yes" else "No"}")
        sb.appendLine("Screen Dimmed: ${if (isScreenDimmed) "Yes" else "No"}")
        sb.appendLine("RTSP Motion Mode: ${if (rtspMotionEnabled) "Yes" else "No"}")
        val cameraDiag = cameraMotionDetector?.getDiagnostics()
        if (cameraDiag != null) {
            sb.appendLine("Camera Detector:")
            sb.append(cameraDiag)
        }
        val faceDiag = faceWakeDetector != null
        if (faceDiag) {
            sb.appendLine("  Face Detector: Active")
        }
        return sb.toString().trimEnd()
    }

    /**
     * Clean up resources
     */
    fun destroy() {
        // 🔴 Cancel the deferred RTSP-handoff re-determination FIRST.
        //
        // disableRtspMotionMode() posts it 2 s out. The motion-wake dialog's dismiss path calls
        // refreshMotionWake() ~6 ms later, which lands in
        // HaliteScreenController.setupMotionWake:627 and destroys THIS manager to build a fresh
        // one. Before this cancel, the orphan's callback still fired 2 s afterwards, ran
        // determineDetectionMode() + start(), and BOUND a CameraMotionDetector that no live
        // object referenced — so nothing could ever destroy it, and its own frame watchdog then
        // restarted the camera and bound again.
        //
        // Device-observed on a Samsung tablet (vc207, 2026-09-07): after ONE dialog visit, live
        // camera bindings accumulated 3 → 5 → 8 → 23 over ten IDLE minutes, accelerating,
        // because every orphan added another watchdog. Two live instances were proven directly
        // by two watchdogs reporting different frame counters 2 s apart (569 vs 1442).
        //
        // See A-status s188 cont.2/3. The isDestroyed guard in that runnable is the belt to this
        // braces: removeCallbacks loses a race if the runnable has already been dispatched.
        isDestroyed = true
        pendingRedetermine?.let { redetermineHandler.removeCallbacks(it) }
        pendingRedetermine = null

        stop()
        cameraMotionDetector?.destroy()
        cameraMotionDetector = null
        faceWakeDetector?.destroy()
        faceWakeDetector = null
        rtspMotionEnabled = false
        Log.i(TAG, "MotionWakeManager destroyed")
    }
}
