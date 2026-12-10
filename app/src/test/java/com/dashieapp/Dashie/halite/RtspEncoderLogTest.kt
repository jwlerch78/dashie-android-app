package com.dashieapp.Dashie.halite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D-104 — the RTSP encoder line must not name an encoder it did not look up.
 *
 * 🔴 **THE DEFECT.** `RtspCameraServer2` logged `encoder=<name>(hw=<bool>), software=<bool>` where
 * the name came from `MediaCodecCapabilities.getH264EncoderCapabilities()` — a fresh
 * `MediaCodecList` scan for *the first H.264 encoder on the device*, with no reference to `server`,
 * to the codec type that was forced, or to which prepare branch succeeded. On a MediaTek box with
 * software encoding forced it read `encoder=OMX.MTK…(hw=true), software=true`: self-contradictory,
 * and a reader reasonably concluded the software preference was being ignored. It nearly aimed a
 * native-crash investigation at the wrong layer.
 *
 * ⚠️ **Why a structural leg and not a behavioural one.** Exercising this needs the RootEncoder
 * library, a camera and a real MediaCodec — none of which exist in a JVM test, and all of which
 * would have to be faked to the point where the fake, not the device, decides the answer. What can
 * be checked cheaply is the property that was violated: **the line reports the branch that ran,
 * and any device-capability probe is labelled as one.**
 *
 * 📌 The general rule this is an instance of: a diagnostic may only state what it measured. This
 * one shipped to `PersistentLog`, so it is what a REMOTE reporter's evidence looks like — the
 * reader has no device to cross-check it against, which is what makes a confident wrong line worse
 * than a missing one.
 */
class RtspEncoderLogTest {

    private val src: String by lazy {
        File("src/main/java/com/dashieapp/Dashie/halite/RtspCameraServer2.kt").readText()
    }

    @Test
    fun `the encoder line reports the selection path that actually ran`() {
        assertTrue(
            "the prepare branches must record which one succeeded — without it the line has no " +
                "true encoder fact to report at all",
            src.contains("selectionPath = \"forced-software\"") &&
                src.contains("selectionPath = \"first-compatible\"") &&
                src.contains("selectionPath = \"hardware\"") &&
                src.contains("selectionPath = \"auto-fallback-software\"")
        )
        assertTrue(
            "the logged facts must include the branch that ran",
            src.contains("mode=\$selectionPath")
        )
    }

    @Test
    fun `🔒 no bare encoder= claim built from the device capability probe`() {
        // The exact regression shape: reintroducing `encoder=` next to a MediaCodecList scan.
        assertFalse(
            "a device-wide 'first H.264 encoder' scan is not the encoder in use. If this must be " +
                "logged, label it as the device probe (device_first_h264=), or drop it.",
            Regex("""encoder=\$\{?encoderDesc""").containsMatchIn(src)
        )
        assertTrue(
            "the capability probe must be labelled as a device probe, not as the active encoder",
            src.contains("device_first_h264=")
        )
    }

    @Test
    fun `🔒 CONTROL — the line is still emitted to PersistentLog`() {
        // Without this, deleting the whole diagnostic would pass both legs above. The fix is to
        // make the line TRUE, not to make it absent: a remote reporter still needs the evidence.
        assertTrue(
            "RTSP_CONFIG must still reach PersistentLog — it is a remote reporter's only record",
            src.contains("PersistentLog.info(\"RTSP_CONFIG\"")
        )
    }
}
