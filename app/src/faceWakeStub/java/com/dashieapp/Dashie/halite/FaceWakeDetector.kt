package com.dashieapp.Dashie.halite

import android.graphics.Bitmap
import android.util.Log

/**
 * Dashie Kids STORE build (dashieKidsProd) only: a same-API FaceWakeDetector with NO Google ML Kit behind it
 * (KS-STRUCTURE-kids-store-privacy-pass §5, D-D; IR-W7). The real class lives in src/faceWakeImpl and is compiled into
 * every other flavor; the split is DERIVED in app/build.gradle.kts beside the speaker-ID one, and so is the
 * com.google.mlkit:face-detection dependency, so the store APK carries no libface_detector / blazeface model at all.
 *
 * Face wake needs CAMERA, which the store build removes, so nothing here is reachable there. Every call is a loud no-op:
 * a caller that somehow reaches it logs `DROP: face wake ...` instead of silently doing nothing.
 */
class FaceWakeDetector(
    @Suppress("unused") private val onFaceDetected: () -> Unit
) {
    companion object {
        private const val TAG = "FaceWakeDetector"
        const val FACE_RESULT_NONE = 0
        const val FACE_RESULT_DETECTED = 1
        const val FACE_RESULT_TOO_FAR = 2
    }

    @Volatile var minFaceSizePercent: Float = 0.15f
    @Volatile var onFaceResult: ((Int) -> Unit)? = null
    @Volatile var onFacePresent: ((faceCloseEnough: Boolean) -> Unit)? = null

    private fun drop(what: String) = Log.w(TAG, "DROP: face wake $what - not in the Dashie Kids store build (no ML Kit)")

    fun onMotionDetected() = drop("onMotionDetected")
    fun stopSearching() {}
    fun isSearching(): Boolean = false
    fun enableTestMode() = drop("enableTestMode")
    fun disableTestMode() {}
    fun analyzeFrame(bitmap: Bitmap, rotationDegrees: Int) { bitmap.recycle() }
    fun destroy() {}
}
