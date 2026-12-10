package com.dashieapp.Dashie.halite

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Row 203 ⓑ (b) — pins the contract that a DESTROYED [MotionWakeManager] never builds or binds
 * another camera.
 *
 * ## The defect
 *
 * `disableRtspMotionMode()` defers its re-determination by 2 s. The motion-wake calibration
 * dialog's dismiss path calls `refreshMotionWake()` ~6 ms later, which reaches
 * `HaliteScreenController.setupMotionWake:627` and **destroys this manager** to build a fresh
 * one. The deferred callback then fired anyway — on the orphan — ran `determineDetectionMode()`
 * and `start()`, and BOUND a `CameraMotionDetector` that no live object referenced. Nothing
 * could ever destroy it, and its own frame watchdog then restarted the camera and bound again,
 * so the leak fed itself.
 *
 * Device-observed on a Samsung tablet (vc207, 2026-09-07): after ONE dialog visit, live bindings
 * accumulated 3 → 5 → 8 → 23 over ten IDLE minutes, accelerating. Two live instances were proven
 * directly by two watchdogs reporting different frame counters 2 s apart (569 vs 1442).
 *
 * ## ⚠️ Two false leads this test deliberately does NOT encode
 *
 * Both were mine, and both looked right until they were injected against:
 *  1. "`start()` should be idempotent" — it already is (`MotionWakeManager:233`).
 *  2. "`determineDetectionMode()` should destroy before replacing" — `enableRtspMotionMode()`
 *     already destroys and nulls the detector, so that site never holds a live one. A test
 *     asserting the destroy count passed **with the fix removed**, because the destroy it
 *     observed came from `enableRtspMotionMode()`. That green-under-injection is what found the
 *     real cause.
 *
 * ## ⚠️ What this proves and what it does not
 *
 * It proves the **contract**: no detector is constructed after `destroy()`. It says nothing
 * about whether the native CameraX binding is released — the fake counts construction instead
 * of binding. **The native behaviour is a DEVICE fact** (standing rule 3) and its proof is the
 * binding count: repeated dialog open/close must leave `Camera closing...` at 1, not climbing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionWakeManagerDetectorReplacementTest {

    private lateinit var context: Context
    private lateinit var owner: TestLifecycleOwner
    private val built = mutableListOf<CountingDetector>()

    /**
     * Counts construction and `destroy()` instead of touching CameraX.
     * `CameraMotionDetector` is `open` solely so this subclass can exist.
     */
    class CountingDetector(
        context: Context,
        owner: LifecycleOwner
    ) : CameraMotionDetector(context, owner, onMotionDetected = {}, onCameraError = {}) {
        var destroyCount = 0
        override fun destroy() {
            destroyCount++
        }
    }

    class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // determineDetectionMode() only commits to the camera branch when hasCamera() is true,
        // and hasCamera() reads a PackageManager system feature — so declare one rather than
        // opening another production method just for the test.
        shadowOf(context.packageManager)
            .setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        owner = TestLifecycleOwner()
        built.clear()
    }

    private fun newManager(): MotionWakeManager =
        MotionWakeManager(
            context = context,
            lifecycleOwner = owner,
            useCameraDetection = true,
            useFaceDetection = false,
            onMotionDetected = {},
            detectorFactory = { ctx, lifecycleOwner, _, _ ->
                CountingDetector(ctx, lifecycleOwner).also { built.add(it) }
            }
        )

    private fun idlePastTheHandoffDelay() =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))

    /**
     * THE LEG. Reproduces the dialog close exactly: RTSP handoff, then the manager is destroyed
     * inside the 2 s window (what refreshMotionWake does), then the timer expires.
     */
    @Test
    fun `a manager destroyed during the RTSP handoff window never builds another detector`() {
        val manager = newManager()
        assertEquals("construction should build exactly one detector", 1, built.size)

        manager.enableRtspMotionMode()
        manager.disableRtspMotionMode()

        // refreshMotionWake() -> setupMotionWake:627 destroys this manager ~6 ms later,
        // while the re-determination is still pending.
        manager.destroy()

        idlePastTheHandoffDelay()

        assertEquals(
            "a DESTROYED manager must not build another detector — the orphaned handoff " +
                "callback used to construct and BIND a camera that no live object referenced, " +
                "so nothing could destroy it and its watchdog bound again (device-observed: " +
                "3 → 23 bindings over ten idle minutes)",
            1,
            built.size
        )
    }

    /**
     * The positive control for the leg above: with NO destroy, the handoff must still do its
     * job. Without this, "never builds another detector" would also pass if the re-determination
     * were broken outright, which would silently disable motion wake after every dialog close.
     */
    @Test
    fun `a live manager still re-determines after the handoff delay`() {
        val manager = newManager()
        assertEquals(1, built.size)

        manager.enableRtspMotionMode()
        manager.disableRtspMotionMode()
        idlePastTheHandoffDelay()

        assertEquals(
            "a LIVE manager must still rebuild its detector after the handoff — this is the " +
                "control that stops the fix from being 'disable the handoff entirely'",
            2,
            built.size
        )
    }

    /**
     * Repeated destroy-during-window cycles, which is what a user opening and closing the
     * calibration dialog several times produces. Under the old code each cycle orphaned one
     * live detector.
     */
    @Test
    fun `repeated destroy-during-handoff cycles leak no detectors`() {
        repeat(3) {
            val manager = newManager()
            manager.enableRtspMotionMode()
            manager.disableRtspMotionMode()
            manager.destroy()
            idlePastTheHandoffDelay()
        }

        assertEquals(
            "three cycles should build exactly three detectors (one per construction) and no " +
                "orphans from the cancelled handoffs",
            3,
            built.size
        )
    }
}
