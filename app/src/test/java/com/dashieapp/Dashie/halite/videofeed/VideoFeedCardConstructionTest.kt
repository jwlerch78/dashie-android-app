package com.dashieapp.Dashie.halite.videofeed

import android.app.Activity
import android.widget.FrameLayout
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Building a camera card must not throw.
 *
 * ## Why this exists (2026-09-20)
 *
 * "Camera Audio on Open" shipped its policy behind pure unit tests and source pins, and every one
 * of them passed while **opening any camera crashed the app on the device**:
 *
 * ```
 * java.lang.NullPointerException: Attempt to invoke interface method
 *   'java.lang.Object kotlin.Lazy.getValue()' on a null object reference
 *     at VideoFeedCard.getAudioOnOpen(VideoFeedCard.kt:1798)
 *     at VideoFeedCard.hasLiveAudio  ← addOverlayButtons ← buildNormalView ← <init>
 * ```
 *
 * `init` builds the view, the view asks whether this card has audio, and the setting was read
 * through a `by lazy` declared further DOWN the class body — not yet initialised at that point.
 *
 * 🔑 **The lesson is about the kind of test, not the bug.** Pure policy legs and source pins
 * cannot see initialisation order, because they never build the object. One construction is
 * enough to catch the whole class of fault, including the quieter version: a plain `Boolean`
 * declared late would not crash at all — it would read `false` and silently withhold the mute
 * button from a camera that is playing audio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class VideoFeedCardConstructionTest {

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
    }

    private fun build(size: String, openCamera: Boolean): VideoFeedCard = VideoFeedCard(
        context = activity,
        overlayContainer = FrameLayout(activity),
        data = VideoFeedData(
            ruleId = "test_rule",
            cameraEntityId = "camera.test",
            cameraName = "Test Camera"
        ),
        size = size,
        streamUrl = "http://127.0.0.1/stream.mjpeg",
        openCamera = openCamera,
        authTokenProvider = { "token" },
        onMaximize = {},
        onNormalize = {},
        onDismiss = {}
    )

    @Test
    fun `an open camera card builds without throwing`() {
        // The exact path that crashed: openCamera=true reaches hasLiveAudio() during init.
        val card = build(size = "large", openCamera = true)
        assertTrue("the card must build", card.data.ruleId == "test_rule")
    }

    @Test
    fun `a strip preview card builds without throwing`() {
        val card = build(size = "small", openCamera = false)
        assertTrue("the card must build", card.data.ruleId == "test_rule")
    }

    @Test
    fun `the audio state is declared above init, where construction reads it`() {
        // Belt and braces for the same fault: the legs above would catch a reintroduction, but
        // this one says WHY in the failure message rather than leaving a bare NPE.
        val src = File("src/main/java/com/dashieapp/Dashie/halite/videofeed/VideoFeedCard.kt").readText()
        val initAt = src.indexOf("\n    init {")
        assertTrue("expected an init block", initAt > 0)
        for (decl in listOf(
            "private val isFocalForAudio",
            "private val audioOnOpen",
            "private var playerMuted",
            "private var liveMuteButton"
        )) {
            val at = src.indexOf(decl)
            assertTrue("$decl must be declared", at > 0)
            assertTrue(
                "$decl is declared AFTER init, so construction would read it uninitialised " +
                    "(this crashed every camera open on 2026-09-20)",
                at < initAt
            )
        }
    }
}
