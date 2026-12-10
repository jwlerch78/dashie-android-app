package com.dashieapp.Dashie.api

import com.dashieapp.Dashie.api.handlers.SettingsApiHandler
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier

/**
 * D-401: `cmd=setPhotoSource` must accept EVERY value the pref can hold, or a change made any other way is a one-way door
 * (trap 363: X moved John's .sideload Samsung off "unsplash" and the API then REFUSED "unsplash" on the way back - it
 * accepted 4 of the 8 PHOTO_SOURCE_* values). The values are read off the constants by REFLECTION, so a new
 * PHOTO_SOURCE_* that the API list forgets fails here instead of on someone's tablet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhotoSourceApiValuesTest {

    private val written = mutableListOf<String>()

    private val callbacks: DashieApiCallbacks =
        java.lang.reflect.Proxy.newProxyInstance(
            DashieApiCallbacks::class.java.classLoader,
            arrayOf(DashieApiCallbacks::class.java)
        ) { _, method, args ->
            when (method.name) {
                "setPhotoSource" -> { written += args!![0] as String; true }
                else -> throw AssertionError("unexpected callback ${method.name}")
            }
        } as DashieApiCallbacks

    /** Every `const val PHOTO_SOURCE_*` on ScreensaverPreferences (Kotlin puts companion consts on the outer class). */
    private val constants: Set<String> = ScreensaverPreferences::class.java.declaredFields
        .filter { it.name.startsWith("PHOTO_SOURCE_") && Modifier.isStatic(it.modifiers) && it.type == String::class.java }
        .map { it.isAccessible = true; it.get(null) as String }
        .toSet()

    private fun set(v: String) = SettingsApiHandler(callbacks).handleSetPhotoSource(mapOf("source" to v))

    @Test fun `CONTROL - reflection reaches the constants`() {
        assertTrue("got $constants", constants.containsAll(listOf("unsplash", "ha_media", "immich", "none")))
    }

    @Test fun `🔴 the API accepts every value the pref can hold`() {
        val refused = constants.filter { set(it).status != NanoHTTPD.Response.Status.OK }
        assertEquals("refused - each is a one-way door", emptyList<String>(), refused)
        assertEquals(constants, written.toSet())
    }

    @Test fun `the retired local value and an unknown value are refused, and nothing is written`() {
        for (v in listOf("local", "dropbox")) {
            assertFalse("$v must be refused", set(v).status == NanoHTTPD.Response.Status.OK)
        }
        assertEquals(emptyList<String>(), written)
    }
}
