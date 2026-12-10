package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thread DB F15 (2026-10-06): the Dashie Cloud slideshow kept 8 photos and deleted the oldest
 * file, so a library over 8 photos was re-downloaded on every pass — 527 GB/month of prod egress.
 *
 * The oracle is the number of image GETs the server sees. Pass 1 MUST download every photo (the
 * positive control — a zero on pass 2 means nothing unless pass 1 proves the counter counts).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SupabasePhotoDiskReuseTest {

    private lateinit var server: MockWebServer
    private lateinit var context: Context
    private val imageGets = AtomicInteger()
    private val signCalls = AtomicInteger()
    private val library = (1..12).map { "photo-$it" }.toMutableList()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        cacheDir().deleteRecursively()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                if (path.startsWith("/img/")) {
                    imageGets.incrementAndGet()
                    return MockResponse().setBody(Buffer().write(ByteArray(2048) { 7 }))
                }
                val body = JSONObject(request.body.readUtf8())
                return when (body.getString("operation")) {
                    "list_photos" -> MockResponse().setBody(JSONObject().put("photos", JSONArray().apply {
                        library.forEach { id ->
                            put(JSONObject().put("id", id).put("filename", "$id.jpg")
                                .put("storage_path", "u/$id.jpg").put("thumbnail_path", JSONObject.NULL))
                        }
                    }).toString())
                    "get_signed_urls" -> {
                        signCalls.incrementAndGet()
                        val paths = body.getJSONObject("data").getJSONArray("storage_paths")
                        val urls = JSONObject()
                        for (i in 0 until paths.length()) {
                            val p = paths.getString(i)
                            urls.put(p, server.url("/img/$p").toString())
                        }
                        MockResponse().setBody(JSONObject().put("signed_urls", urls).toString())
                    }
                    else -> MockResponse().setResponseCode(400)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        cacheDir().deleteRecursively()
    }

    private fun cacheDir() = File(context.cacheDir, "supabase_photo_cache")

    private fun source(): SupabasePhotoSource {
        val conn = ConnectionPreferences(context)
        conn.supabaseJwt = "test-jwt"
        return SupabasePhotoSource(
            context, conn, ScreensaverPreferences(context),
            edgeFunctionUrl = server.url("/functions/v1/database-operations").toString()
        )
    }

    @Test
    fun `second pass over a 12-photo library downloads nothing`() = runBlocking {
        val src = source()
        assertTrue(src.sync().success)
        repeat(library.size) { assertNotNull(src.getNextPhoto()) }
        val pass1 = imageGets.get()
        // Positive control: every photo had to come over the network once.
        assertEquals("pass 1 downloads each photo once", library.size, pass1)

        val signsBefore = signCalls.get()
        repeat(library.size * 2) { assertNotNull(src.getNextPhoto()) }
        assertEquals("passes 2-3 download nothing", pass1, imageGets.get())
        assertEquals("passes 2-3 sign nothing", signsBefore, signCalls.get())
        assertEquals("every photo is on disk", library.size, cacheDir().listFiles()!!.count { it.extension == "jpg" })
    }

    @Test
    fun `a restarted source reuses the disk instead of downloading`() = runBlocking {
        val first = source()
        assertTrue(first.sync().success)
        repeat(library.size) { first.getNextPhoto() }
        val afterFirst = imageGets.get()
        assertTrue("positive control: first source downloaded", afterFirst >= library.size)

        val second = source()
        assertTrue(second.sync().success)
        repeat(library.size) { assertNotNull(second.getNextPhoto()) }
        assertEquals("restart downloads nothing", afterFirst, imageGets.get())
    }

    @Test
    fun `a photo removed from the library leaves the disk on the next sync`() = runBlocking {
        val src = source()
        assertTrue(src.sync().success)
        repeat(library.size) { src.getNextPhoto() }
        assertTrue(File(cacheDir(), "photo-12.jpg").exists())
        repeat(8) { src.getNextPhoto() }  // window is now photo-2..photo-9, so photo-12 is not on screen

        library.remove("photo-12")
        assertTrue(src.sync().success)
        assertEquals(false, File(cacheDir(), "photo-12.jpg").exists())
    }

    @Test
    fun `byte cap trims least-recently-shown, never the photos on screen`() {
        val dir = File(context.cacheDir, "disk-cache-trim-test").apply { deleteRecursively(); mkdirs() }
        val cache = SupabasePhotoDiskCache(dir, maxBytes = 3_000)
        cache.put("a", "jpg", ByteArray(1_000), keep = emptySet())
        File(dir, "a.jpg").setLastModified(1_000)
        cache.put("b", "jpg", ByteArray(1_000), keep = emptySet())
        File(dir, "b.jpg").setLastModified(2_000)
        cache.put("c", "jpg", ByteArray(1_000), keep = emptySet())
        File(dir, "c.jpg").setLastModified(3_000)
        assertNotNull("under the cap nothing is trimmed", File(dir, "a.jpg").takeIf { it.exists() })

        cache.put("d", "jpg", ByteArray(1_000), keep = setOf("a"))  // a is on screen
        assertTrue("on-screen photo kept", File(dir, "a.jpg").exists())
        assertTrue("least-recent other photo trimmed", !File(dir, "b.jpg").exists())
        assertNull("trimmed photo is a miss", cache.get("b"))
        assertNotNull(cache.get("d"))
        dir.deleteRecursively()
    }
}
