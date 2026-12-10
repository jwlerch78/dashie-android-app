package com.dashieapp.Dashie.halite.settings

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dashieapp.Dashie.R

/**
 * The Settings window's look and motion: modal sizing, the slide in/out, and immersive mode. No settings logic.
 * Extracted from [SettingsActivity] (KS 11-21, O approved: the fv merge took it to 806 lines against an 800 budget).
 * The bodies are MOVED, not rewritten; `activity.` replaces the implicit `this`.
 *
 * 🔴 VISUAL BEHAVIOUR NO UNIT TEST SEES. A dropped immersive flag or a broken animation leaves every JUnit leg green,
 * so this file's proof is a DEVICE leg (O's condition): Settings open -> navigate -> back on a staging device, with
 * the system bars hidden and the container sliding in and out.
 */
internal class SettingsActivityChrome(private val activity: AppCompatActivity) {

    private var isAnimatingOut = false

    /**
     * Size the settings modal to match the Control Center overlay:
     * 80% of screen width (max 690dp), 92% of screen height (max 680dp).
     * On narrow screens (<600dp), go full-screen.
     */
    fun applyResponsiveLayout() {
        val container = activity.findViewById<CardView>(R.id.settingsContainer) ?: return
        val root = activity.findViewById<FrameLayout>(R.id.settingsRoot) ?: return
        val screenWidthDp = activity.resources.configuration.screenWidthDp

        if (screenWidthDp < 600) {
            // Phone-style: full-screen
            val params = container.layoutParams as FrameLayout.LayoutParams
            params.width = FrameLayout.LayoutParams.MATCH_PARENT
            params.height = FrameLayout.LayoutParams.MATCH_PARENT
            params.marginStart = 0
            params.marginEnd = 0
            params.topMargin = 0
            params.bottomMargin = 0
            container.layoutParams = params
            container.radius = 0f

            root.setOnClickListener(null)
            root.isClickable = false
        } else {
            // Match Control Center sizing: 80% width max 690dp, 92% height max 680dp
            val dm = activity.resources.displayMetrics
            val density = dm.density

            val screenWidth = dm.widthPixels
            val screenHeight = dm.heightPixels

            val maxWidthPx = (690 * density).toInt()
            val maxHeightPx = (680 * density).toInt()

            val targetWidth = minOf((screenWidth * 0.80).toInt(), maxWidthPx)
            val targetHeight = minOf((screenHeight * 0.92).toInt(), maxHeightPx)

            container.layoutParams = FrameLayout.LayoutParams(targetWidth, targetHeight).apply {
                gravity = android.view.Gravity.CENTER
            }
        }
    }

    // ── Container slide animations ────────────────────────────────────

    fun animateContainerIn() {
        val container = activity.findViewById<CardView>(R.id.settingsContainer) ?: return
        val root = activity.findViewById<View>(R.id.settingsRoot) ?: return

        // Start container off-screen to the right
        container.translationX = activity.resources.displayMetrics.widthPixels.toFloat()
        root.alpha = 0f

        container.post {
            val slideIn = ObjectAnimator.ofFloat(container, View.TRANSLATION_X, 0f)
            val fadeIn = ObjectAnimator.ofFloat(root, View.ALPHA, 1f)

            AnimatorSet().apply {
                playTogether(slideIn, fadeIn)
                duration = 300
                interpolator = DecelerateInterpolator()
                start()
            }
        }
    }

    fun animateContainerOut(onEnd: () -> Unit) {
        if (isAnimatingOut) return
        isAnimatingOut = true

        val container = activity.findViewById<CardView>(R.id.settingsContainer)
        val root = activity.findViewById<View>(R.id.settingsRoot)

        if (container == null || root == null) {
            onEnd()
            return
        }

        val slideOut = ObjectAnimator.ofFloat(
            container, View.TRANSLATION_X,
            activity.resources.displayMetrics.widthPixels.toFloat()
        )
        val fadeOut = ObjectAnimator.ofFloat(root, View.ALPHA, 0f)

        AnimatorSet().apply {
            playTogether(slideOut, fadeOut)
            duration = 250
            interpolator = DecelerateInterpolator()
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    onEnd()
                }
            })
            start()
        }
    }

    fun enableImmersiveMode() {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)

        WindowInsetsControllerCompat(window, window.decorView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        // Keep screen on while settings are open
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
