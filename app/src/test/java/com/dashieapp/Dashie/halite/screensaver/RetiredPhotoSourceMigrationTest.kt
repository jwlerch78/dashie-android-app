package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The local-folder photo source is deleted (John 2026-10-20: "yes - delete it"). A device still STORING "local" is moved
 * to unsplash, with a durable marker, before anything can read the old value (O's ruling).
 *
 * 🔴 The ORDER is the point: the migration lives in the `photoSourceType` getter, so the FIRST read anyone makes
 * (PhotoSourceFactory is one) already sees unsplash. Every leg here reads through a FRESH ScreensaverPreferences with
 * nothing called first; a migration that only ran from startup would leave these legs red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RetiredPhotoSourceMigrationTest {

    private lateinit var context: Context
    private val raw get() = context.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        raw.edit().clear().commit()
    }

    private fun plantLocal() = raw.edit()
        .putString("photo_source_type", "local")
        .putString("local_photo_folder", "/storage/emulated/0/Pictures/Dashie")
        .commit()

    @Test fun `🔴 the FIRST read of a stored local already returns unsplash`() {
        plantLocal()
        assertEquals(ScreensaverPreferences.PHOTO_SOURCE_UNSPLASH, ScreensaverPreferences(context).photoSourceType)
        assertEquals("the migration WROTE the new value, not just answered it", "unsplash", raw.getString("photo_source_type", null))
    }

    @Test fun `🔴 it leaves a durable marker, and clears the retired folder keys`() {
        plantLocal()
        val before = System.currentTimeMillis()
        ScreensaverPreferences(context).photoSourceType
        val at = ScreensaverPreferences(context).retiredLocalSourceMigratedAt
        assertTrue("marker holds when it moved this device off local ($at)", at >= before)
        assertFalse(raw.contains("local_photo_folder"))
    }

    @Test fun `idempotent - a second read changes nothing and keeps the first marker`() {
        plantLocal()
        ScreensaverPreferences(context).photoSourceType
        val first = ScreensaverPreferences(context).retiredLocalSourceMigratedAt
        ScreensaverPreferences(context).photoSourceType
        assertEquals(first, ScreensaverPreferences(context).retiredLocalSourceMigratedAt)
    }

    @Test fun `a cloud apply that writes local back is migrated again on the next read`() {
        // The value syncs (photos.sourceType); an old APK in the household can still push "local" down to this device.
        val prefs = ScreensaverPreferences(context)
        prefs.photoSourceType = "local"
        assertEquals(ScreensaverPreferences.PHOTO_SOURCE_UNSPLASH, prefs.photoSourceType)
    }

    @Test fun `CONTROL - every other stored source is untouched and gets no marker`() {
        for (v in listOf("ha_media", "immich", "supabase", "none", "google_drive")) {
            raw.edit().clear().putString("photo_source_type", v).commit()
            assertEquals(v, ScreensaverPreferences(context).photoSourceType)
            assertFalse("$v must not be marked", raw.contains("retired_local_photo_source_migrated_at"))
        }
    }
}
