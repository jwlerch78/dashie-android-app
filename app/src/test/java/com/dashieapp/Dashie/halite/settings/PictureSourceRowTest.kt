package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.preferences.AiPreferences
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schemas.VoiceAiPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Picture source (John 10-13: "the user should select the source here with credits opening up the availability of
 * serper"; 10-14: the HA MVP sells no credits). Free is always offered; Google only greys out without credits; an
 * edition that sells no credits gets no row at all. Each "it shows" leg has a "it does not" leg beside it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PictureSourceRowTest {

    private fun row(offersMeteredCloud: Boolean = true, googleAvailable: Boolean = true): SchemaItem.Picker? =
        VoiceAiPageSchema.create(hasAccount = true, cloudAvailable = true, haEnabled = true,
            offersMeteredCloud = offersMeteredCloud, googlePicturesAvailable = googleAvailable)
            .sections.flatMap { it.items }.firstOrNull { it.id == "picture_source" } as SchemaItem.Picker?

    @Test fun `with credits both sources are selectable, free first, and the row writes ai pictureSource`() {
        val r = row()!!
        assertEquals("ai.pictureSource", r.settingKey)
        assertEquals(listOf(AiPreferences.PICTURE_SOURCE_FREE, AiPreferences.PICTURE_SOURCE_GOOGLE), r.options.map { it.value })
        assertTrue(r.options.all { it.enabled })
        assertEquals("only while Retrieve Pictures is on", Condition.IsTrue("ai.retrievePicturesEnabled"), r.visibleWhen)
    }

    @Test fun `CONTROL - without credits Google greys out with the reason, free stays selectable`() {
        val (free, google) = row(googleAvailable = false)!!.options
        assertTrue(free.enabled)
        assertFalse(google.enabled)
        assertEquals("Needs Dashie credits", google.sublabel)
    }

    @Test fun `an edition that sells no credits (HA MVP) has no picture source row at all`() {
        assertNull(row(offersMeteredCloud = false))
        assertTrue("Retrieve Pictures itself stays", VoiceAiPageSchema.create(hasAccount = true, cloudAvailable = true,
            haEnabled = true, offersMeteredCloud = false).sections.flatMap { it.items }.any { it.id == "retrieve_pictures" })
    }

    @Test fun `the pref defaults to free when unset, the brain's default too`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(AiPreferences.PICTURE_SOURCE_FREE, AiPreferences(ctx).pictureSource)
    }
}
