package com.dashieapp.Dashie.halite.kidboot

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The splash and launcher art each BUILD actually merges (John 10-16: Dashie Kids is orange-on-white, Dashie is
 * white-on-orange). Robolectric resolves this variant's merged resources, so the same legs read Dashie's art in every
 * family variant and the kids art in dashieKids*. Mutation: drop the dashieKidsBrand srcDir from build.gradle.kts ⇒
 * red in the kids variant (the splash would be orange); point a family flavor at it ⇒ red there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsBrandTest {

    private val ctx = RuntimeEnvironment.getApplication()
    private val kids = com.dashieapp.Dashie.BuildConfig.KIDS_APP
    private val orange = Color.parseColor("#F49B24")

    // John 10-20 picked mockup D: Dashie Kids' splash ground is cream #FFF4E2 (it was white, 10-16).
    @Test fun theSplashGroundIsCreamForDashieKidsAndOrangeOtherwise() {
        assertEquals(if (kids) Color.parseColor("#FFF4E2") else orange, ContextCompat.getColor(ctx, R.color.splash_background_color))
    }

    @Test fun theBrandOrangeItselfIsNeverOverridden() {
        assertEquals("the kids app shares Dashie's palette everywhere but the splash", orange, ContextCompat.getColor(ctx, R.color.orange))
    }

    // O, 10-16: on Android 12+ the circle mask is invisible only BECAUSE the icon ground equals the splash ground. Assert
    // the RELATION, not two values: it is the only form that survives someone changing one of them again. Mutation:
    // set splash_icon_background_color to @color/orange ⇒ red in the kids variant (an orange disc on a white splash).
    @Test fun theAndroid12IconGroundAlwaysEqualsTheSplashGround() {
        assertEquals(ContextCompat.getColor(ctx, R.color.splash_background_color), ContextCompat.getColor(ctx, R.color.splash_icon_background_color))
    }

    // ...and the icon's own square matches that ground too (the generated kids splash_icon_android12).
    @Test fun theAndroid12IconSquareMatchesTheSplashGround() {
        val bmp = BitmapFactory.decodeResource(ctx.resources, R.drawable.splash_icon_android12)
        val ground = ContextCompat.getColor(ctx, R.color.splash_background_color)
        val corner = bmp.getPixel(2, 2) or 0xFF000000.toInt()
        assertTrue("icon square #${Integer.toHexString(corner)} vs splash #${Integer.toHexString(ground)}",
            Math.abs(Color.red(corner) - Color.red(ground)) <= 3 && Math.abs(Color.green(corner) - Color.green(ground)) <= 3 &&
                Math.abs(Color.blue(corner) - Color.blue(ground)) <= 3)
    }

    // The overlay's logo: Dashie's is an orange square with a white wordmark. The kids one (D, John 10-20) is the white
    // sticker card on a TRANSPARENT canvas, so the overlay's cream ground shows round it, and the card's middle is white.
    @Test fun theSplashLogoGroundMatchesTheBuild() {
        val bmp = BitmapFactory.decodeResource(ctx.resources, R.drawable.splash_logo)
        val corner = bmp.getPixel(2, 2)
        if (kids) {
            assertEquals("kids splash logo corner is transparent (the cream ground shows)", 0, Color.alpha(corner))
            assertEquals("kids splash logo card", Color.WHITE, bmp.getPixel(bmp.width / 2, bmp.height * 3 / 10) or 0xFF000000.toInt())
        }
        else assertTrue("Dashie splash logo ground is orange, got #${Integer.toHexString(corner)}", Color.red(corner) > 200 && Color.blue(corner) < 90)
    }
}
