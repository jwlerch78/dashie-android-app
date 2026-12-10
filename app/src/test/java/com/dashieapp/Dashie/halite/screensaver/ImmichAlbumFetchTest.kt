package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * Regression tests for the 2026-09-08 Immich album report: "I set the Halloween album and it's
 * still showing photos outside it — a small group cycling through."
 *
 * Two defects in series, and the second is what let the first ship silently:
 *
 *  1. `getAlbumAssets` collapsed FOUR outcomes into `emptyList()`, so a failed read was
 *     indistinguishable from an empty album. `sync()` then reported `success = true`.
 *  2. The on-disk photo cache was only cleared on a *size* heuristic, which cannot tell two
 *     same-sized albums apart — so `getPhotos()` kept returning the first album's photos.
 *
 * ⚠️ RULE 9 — each assertion below was SHOWN RED against the pre-fix code before being recorded.
 * The injections and the failures they produced are listed in X-status s5 cont.14. The oracle
 * that matters is the CONTRADICTION (the fetch fails AND success is reported), not "photos are
 * served" — photos were served throughout the incident, which is precisely why nobody caught it.
 *
 * ── 2026-09-08, second pass: the ROOT CAUSE, measured (X-status s6 cont.1) ──────────────────
 *
 * Immich 3.1.0's `GET /api/albums/{id}` returns a correct `assetCount` and **no `assets` array
 * at all** — on every album, with no parameter that restores it. So defect 1 above was not a
 * malformed response; it was the current shape of the API, and `getAlbumAssets` now falls back
 * to `POST /api/search/metadata`.
 *
 * One leg asserts on the OUTGOING REQUEST rather than the response, because `withExif:true` has
 * no observable effect on the photos that come back — `ImmichPhotoSource` re-fetches missing
 * `exifInfo` per asset. What the flag buys is one round-trip per displayed photo, and only the
 * request can show whether it was asked for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImmichAlbumFetchTest {

    private lateinit var server: MockWebServer
    private lateinit var context: Context
    private lateinit var prefs: ScreensaverPreferences

    private val albumId = "86615de7-492e-4700-839e-8be31c32de7e"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        context = ApplicationProvider.getApplicationContext()
        prefs = ScreensaverPreferences(context)
        prefs.immichServerUrl = server.url("/").toString().trimEnd('/')
        prefs.immichAccessToken = "test-token"
        prefs.immichSelectedAlbums = """["$albumId"]"""
        cacheDir().deleteRecursively()
    }

    @After
    fun tearDown() {
        server.shutdown()
        cacheDir().deleteRecursively()
    }

    private fun cacheDir() = java.io.File(context.cacheDir, "immich_cache")

    private fun client() = ImmichApiClient(prefs.immichServerUrl, prefs.immichAccessToken)

    /**
     * The Immich 3.x album-detail shape: a correct `assetCount` and no `assets` key. Keeping
     * `assetCount` in the fixture matters — it is exactly why the album picker looks healthy
     * while every album resolves to zero photos.
     */
    private fun albumWithoutAssetsArray(assetCount: Int) = MockResponse().setResponseCode(200)
        .setBody("""{"id":"$albumId","albumName":"Halloween","assetCount":$assetCount}""")

    /** One `POST /api/search/metadata` page. `nextPage` is a string, or null on the last page. */
    private fun searchPage(ids: List<String>, nextPage: String?): MockResponse {
        val items = ids.joinToString(",") {
            """{"id":"$it","type":"IMAGE","originalFileName":"$it.jpg"}"""
        }
        val next = nextPage?.let { "\"$it\"" } ?: "null"
        return MockResponse().setResponseCode(200).setBody(
            """{"assets":{"count":${ids.size},"total":${ids.size},
                 "items":[$items],"nextPage":$next}}"""
        )
    }

    // ── getAlbumAssets: the four exits must be distinguishable ──────────────

    /**
     * THE FIELD DEFECT, and as of 2026-09-08 its ROOT CAUSE is known (X-status s6 cont.1):
     * Immich 3.1.0 returns the album with a correct `assetCount` and **no `assets` array at
     * all**. So this is no longer a failure — it is the trigger for the search fallback, and
     * a read that recovers must report the photos.
     *
     * RED before the fallback existed: returned null.
     */
    @Test
    fun `200 with no assets array RECOVERS through search-metadata`() = runBlocking {
        server.enqueue(albumWithoutAssetsArray(assetCount = 2))
        server.enqueue(searchPage(ids = listOf("a1", "a2"), nextPage = null))

        val result = client().getAlbumAssets(albumId)

        assertEquals(
            "An album Immich only exposes through search must still yield its photos",
            2, result?.size
        )
    }

    /**
     * The other half of the same branch: the fallback must not turn every unreadable album
     * into a silent empty one. If search fails too, the read has failed.
     *
     * This is the leg that keeps the need-103 contract alive now that the no-array branch is
     * no longer failure by itself.
     */
    @Test
    fun `no assets array AND a failing search is still a FAILURE`() = runBlocking {
        server.enqueue(albumWithoutAssetsArray(assetCount = 42))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))

        assertNull(
            "When neither shape can be read, that is a failure — not an empty album",
            client().getAlbumAssets(albumId)
        )
    }

    /**
     * `withExif` is what makes the search response carry `exifInfo`. Omitting it is not a
     * correctness bug — `ImmichPhotoSource` re-fetches details per asset when `exifInfo` is
     * null — but it costs **one extra HTTP request for every photo the slideshow displays**,
     * and nothing about the resulting photos would ever show it.
     *
     * Asserted on the outgoing request for exactly that reason: the effect is invisible in the
     * response by construction.
     */
    @Test
    fun `the search request asks for exif`() = runBlocking {
        server.enqueue(albumWithoutAssetsArray(assetCount = 1))
        server.enqueue(searchPage(ids = listOf("a1"), nextPage = null))

        client().getAlbumAssets(albumId)

        // ⚠️ TIMED overloads, deliberately — a bare takeRequest() BLOCKS FOREVER when the
        // request never arrives. Found by running this file's own rule-9 injection: with the
        // search fallback removed, no second request is made, and the bare call hung the whole
        // suite for 11 minutes instead of going red. A leg that hangs under the defect it
        // guards is not protection — it is a stalled build. (X-status s6 cont.5.)
        server.takeRequest(5, TimeUnit.SECONDS)  // the album-detail call
        val searchRequest = server.takeRequest(5, TimeUnit.SECONDS)

        assertNotNull(
            "no search request was made at all — the fallback never ran",
            searchRequest
        )
        val sentBody = org.json.JSONObject(searchRequest!!.body.readUtf8())

        assertTrue(
            "withExif must be requested, or every photo costs an extra details round-trip",
            sentBody.optBoolean("withExif", false)
        )
        assertEquals(albumId, sentBody.getJSONArray("albumIds").getString(0))
    }

    /**
     * `nextPage` is a STRING page number, or null on the last page (measured against Immich
     * 3.1.0: 143 assets at size 50 gave "2", "3", null). `total` and `count` are PER PAGE, so
     * neither can end the loop — a fix that read either would silently truncate every album
     * bigger than one page.
     */
    @Test
    fun `search pagination follows nextPage to the end`() = runBlocking {
        server.enqueue(albumWithoutAssetsArray(assetCount = 3))
        server.enqueue(searchPage(ids = listOf("a1", "a2"), nextPage = "2"))
        server.enqueue(searchPage(ids = listOf("a3"), nextPage = null))

        val result = client().getAlbumAssets(albumId)

        assertEquals("Every page must be collected, not just the first", 3, result?.size)
    }

    /** A non-200 is a failure too, and was already logged — kept so the contract is total. */
    @Test
    fun `non-200 is a failure`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        assertNull(client().getAlbumAssets(albumId))
    }

    /**
     * The distinction the whole fix rests on: an album that really has no images returns an
     * EMPTY LIST, not null. If this ever returns null, "empty album" becomes an error and the
     * user gets a failure message for a correct state.
     */
    @Test
    fun `album with an empty assets array is empty, NOT a failure`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"id":"$albumId","albumName":"Halloween","assets":[]}""")
        )
        val result = client().getAlbumAssets(albumId)
        assertNotNull("An empty album is a successful read of zero photos", result)
        assertEquals(0, result!!.size)
    }

    /** The happy path, so the tests above are not all satisfied by a blanket null. */
    @Test
    fun `album with images returns them`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"$albumId","assets":[
                     {"id":"a1","type":"IMAGE","originalFileName":"pumpkin.jpg"},
                     {"id":"a2","type":"IMAGE","originalFileName":"ghost.jpg"}
                   ]}"""
            )
        )
        val result = client().getAlbumAssets(albumId)
        assertEquals(2, result?.size)
    }

    // ── sync(): a failed fetch must not report success ──────────────────────

    /**
     * 🔴 THE CONTRADICTION ORACLE. Pre-fix this returned `success = true` with
     * `photosFound = 0` — so every caller, and every log line, said the sync had worked while
     * the screensaver went on showing the previous album. A leg asserting "photos are served"
     * passes in both worlds; only this one separates them.
     */
    @Test
    fun `sync reports FAILURE when the album cannot be read`() = runBlocking {
        // Both shapes unreadable: no inline array, and the search fallback fails too.
        server.enqueue(albumWithoutAssetsArray(assetCount = 42))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val source = ImmichPhotoSource(context, prefs)
        source.setCredentials(prefs.immichServerUrl, prefs.immichAccessToken)

        val result = source.sync()

        assertFalse(
            "A failed album read must not be reported as a successful sync",
            result.success
        )
    }

    /** A genuinely empty album is still a success — the mirror of the test above. */
    @Test
    fun `sync reports SUCCESS for an album that is really empty`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"id":"$albumId","assets":[]}""")
        )
        val source = ImmichPhotoSource(context, prefs)
        source.setCredentials(prefs.immichServerUrl, prefs.immichAccessToken)

        val result = source.sync()

        assertTrue("An empty album is not an error", result.success)
        assertEquals(0, result.photosFound)
    }

    /**
     * 🎯 THE OUTCOME LEG for the 2026-09-08 report, at the level the user experiences: on a
     * server that exposes album assets only through search, a sync must SUCCEED and find the
     * photos. Every other leg here proves a component; this one is the product working.
     */
    @Test
    fun `sync SUCCEEDS on a server that only exposes assets through search`() = runBlocking {
        // Unlike the legs above, this one runs far enough into sync() to reach the thumbnail
        // prefetch, which issues requests this test says nothing about. Fail those fast rather
        // than let an empty queue block the dispatcher — the assertion is about the read, and
        // a prefetch that downloads nothing still leaves photosFound correct.
        server.dispatcher = okhttp3.mockwebserver.QueueDispatcher().apply {
            setFailFast(MockResponse().setResponseCode(404))
        }
        server.enqueue(albumWithoutAssetsArray(assetCount = 2))
        server.enqueue(searchPage(ids = listOf("a1", "a2"), nextPage = null))
        val source = ImmichPhotoSource(context, prefs)
        source.setCredentials(prefs.immichServerUrl, prefs.immichAccessToken)

        val result = source.sync()

        assertTrue("An album readable through search is a successful sync", result.success)
        assertEquals(2, result.photosFound)
    }

    // ── the cache must belong to the selection that filled it ───────────────

    /**
     * The masking defect. A cache populated under album A must not be served after the user
     * selects album B. Pre-fix the only guard was `abs(newCount - previousCount) > 5`, so two
     * albums of similar size cleared nothing and `getPhotos()` returned A's photos forever —
     * which is exactly what the reporter saw.
     *
     * Uses a marker file rather than real downloads: the assertion is about cache OWNERSHIP,
     * and a jpg on disk is the thing that survives a process restart.
     */
    @Test
    fun `cache from a different album selection is discarded on construction`() {
        cacheDir().mkdirs()
        val strayPhoto = java.io.File(cacheDir(), "old-album-photo.jpg")
        strayPhoto.writeBytes(ByteArray(64) { 1 })
        java.io.File(cacheDir(), ".selection").writeText("""["a-different-album-entirely"]""")

        // Constructing under the CURRENT selection must not adopt the previous album's cache.
        ImmichPhotoSource(context, prefs)

        assertFalse(
            "A photo cached for another album must not survive into this selection",
            strayPhoto.exists()
        )
    }

    /** The other direction: an unchanged selection must KEEP its cache, or every launch re-downloads. */
    @Test
    fun `cache for the SAME selection is kept`() {
        cacheDir().mkdirs()
        val ownPhoto = java.io.File(cacheDir(), "current-album-photo.jpg")
        ownPhoto.writeBytes(ByteArray(64) { 2 })
        java.io.File(cacheDir(), ".selection").writeText("""["$albumId"]""")

        ImmichPhotoSource(context, prefs)

        assertTrue(
            "An unchanged selection must not have its cache thrown away",
            ownPhoto.exists()
        )
    }
}
