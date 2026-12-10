package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.security.MessageDigest

/**
 * Dashie Kids' APK-shipped bundle (KidAppAssetBundle, BW-STRUCTURE-dashie-kids-boot.md A3). Every refusal has its
 * own leg, and the first leg is the positive control the refusals are measured against: the same assets, intact,
 * DO serve.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidAppAssetBundleTest {

    private val origin = "https://dev.dashieapp.com"
    private val page = "<html>kids</html>".toByteArray()
    private val script = "export const k = 1;".toByteArray()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun manifest(origin: String = this.origin) = JSONObject()
        .put("format", 1).put("version", 1792100000L).put("gitSha", "abc1234").put("origin", origin)
        .put("entry", "/kid/app.html").put("nativeApi", 1).put("handoverVersion", 1).put("cacheSchema", 1)
        .put("minBundleVersion", 0)
        .put("files", JSONArray()
            .put(JSONObject().put("path", "/kid/app.html").put("sha256", sha(page)).put("size", page.size).put("mime", "text/html"))
            .put(JSONObject().put("path", "/js/kid-app/kid-app-entry.js").put("sha256", sha(script)).put("size", script.size).put("mime", "text/javascript")))
        .toString()

    private class Fake(val manifestText: String?, val files: Map<String, ByteArray>?) : KidAppAssetBundle.Assets {
        override fun manifest(dir: String) = manifestText
        override fun fileNames(dir: String) = files?.keys
        override fun source(dir: String) = KidBundleSource { f -> ByteArrayInputStream(files!!.getValue(f.sha256)) }
    }

    private fun intact() = mapOf(sha(page) to page, sha(script) to script)

    // Positive control: without it every refusal below could pass against a loader that never serves.
    @Test fun intactAssetsServeEveryManifestPathOnTheirOrigin() {
        // The staging answer for a miss (network); the store build's 404 has its own leg below (D-378). Pinned, so this
        // reads the same on the dashieKidsProd variant, where the default is the refusal.
        val r = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin, refuseCodeMisses = false) as KidAppAssetBundle.Loaded.Serve).responder
        assertEquals("<html>kids</html>", r.respond(Uri.parse("$origin/kid/app.html"), "GET")!!.data.readBytes().decodeToString())
        assertNotNull(r.respond(Uri.parse("$origin/js/kid-app/kid-app-entry.js?v=2"), "GET"))
        assertNull("not in the manifest: the network, and counted", r.respond(Uri.parse("$origin/js/family.js"), "GET"))
        assertEquals(2, r.served.get())
        assertEquals(listOf("/js/family.js" to "not-in-manifest"), r.networkRequests.map { it.second to it.third })
    }

    // D-378 (O 10-20): the STORE build answers a same-origin code miss 404, never the live origin. The staging leg is the
    // control: the same miss, the same assets, goes to the network (null). Mutations: ignore refuseCodeMisses ⇒ the store
    // leg reds; refuse assets too ⇒ the png leg reds; refuse in staging ⇒ the control reds.
    @Test fun theStoreBuildRefusesACodeMiss404AndStagingSendsItToTheNetwork() {
        fun responder(store: Boolean) = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin, refuseCodeMisses = store)
            as KidAppAssetBundle.Loaded.Serve).responder
        val refusedCalls = mutableListOf<Boolean>()
        val store = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin, refuseCodeMisses = true,
            onCodeMiss = { _, _, refused -> refusedCalls.add(refused) }) as KidAppAssetBundle.Loaded.Serve).responder
        for (p in listOf("/js/core/voice/ha-voice-context.js", "/js/x.mjs", "/css/x.css", "/kid/other.html")) {
            val r = store.respond(Uri.parse("$origin$p?v=1"), "GET")
            assertNotNull("store: $p is answered, not sent to the network", r)
            assertEquals(p, 404, r!!.statusCode)
        }
        assertEquals(listOf(true, true, true, true), refusedCalls)
        assertEquals(listOf(4, 0), listOf(store.refused.get(), store.network.get()))
        assertTrue("a refusal is not a network request", store.networkRequests.isEmpty())
        assertNull("store: an IMAGE miss still goes to the network", store.respond(Uri.parse("$origin/artwork/x.png"), "GET"))
        assertNull("store: another origin is not ours to refuse", store.respond(Uri.parse("https://cdn.example/x.js"), "GET"))
        assertEquals("<html>kids</html>", store.respond(Uri.parse("$origin/kid/app.html"), "GET")!!.data.readBytes().decodeToString())
        val staging = responder(false)
        assertNull("CONTROL staging: the same code miss goes to the network", staging.respond(Uri.parse("$origin/js/x.mjs"), "GET"))
        assertEquals(listOf(0, 1), listOf(staging.refused.get(), staging.network.get()))
    }

    // 🔴 D-391 (O 10-21): vc442, signed out, NAVIGATED to /login/ (extensionless: not a code file) and the WebView fetched
    // the website's sign-in page live, with a valid set loaded. The store build now answers a navigation to a page its set
    // lacks with the page-missing screen. Controls: a fetch() (navigation=false) of the same path is NOT handed a page;
    // a navigation to a page IN the set is served; staging sends the same navigation to the network.
    // Mutations: drop the navigation branch ⇒ the store leg reds (null, network); ignore `navigation` ⇒ the fetch leg reds.
    @Test fun theStoreBuildAnswersANavigationToAMissingPageWithTheScreenNeverTheNetwork() {
        val pages = mutableListOf<String>()
        val store = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin, refuseCodeMisses = true,
            onPageMiss = { p, _ -> pages.add(p) }) as KidAppAssetBundle.Loaded.Serve).responder
        for (p in listOf("/login/", "/", "/family.html")) {
            val r = store.respond(Uri.parse("$origin$p"), "GET", navigation = true)
            assertNotNull("store: a navigation to $p is answered, not sent to the website", r)
            assertEquals(p, 200, r!!.statusCode)
            assertEquals(p, "page-missing", r.responseHeaders["X-Dashie-Kid-Bundle"])
            val body = r.data.readBytes().decodeToString()
            assertTrue(p, body.contains("KIDAPP-PAGE-MISSING") && body.contains("href=\"/kid/app.html\""))
            assertFalse("no script on the screen", body.contains("<script"))
        }
        assertEquals(listOf("/login/", "/", "/family.html"), pages)
        assertEquals(listOf(3, 0), listOf(store.refused.get(), store.network.get()))
        assertNull("CONTROL fetch: the same extensionless path, not a navigation, still takes its normal path",
            store.respond(Uri.parse("$origin/api/thing"), "GET", navigation = false))
        assertEquals("CONTROL: a navigation to a page IN the set is served", "<html>kids</html>",
            store.respond(Uri.parse("$origin/kid/app.html"), "GET", navigation = true)!!.data.readBytes().decodeToString())
        assertNull("another origin is not ours", store.respond(Uri.parse("https://accounts.google.com/o"), "GET", navigation = true))
        val staging = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin, refuseCodeMisses = false)
            as KidAppAssetBundle.Loaded.Serve).responder
        assertNull("CONTROL staging: the same navigation goes to the network", staging.respond(Uri.parse("$origin/login/"), "GET", navigation = true))
        assertEquals(listOf(0, 1), listOf(staging.refused.get(), staging.network.get()))
    }

    @Test fun theRefusalDefaultsToTheStoreFlag() {
        val saved = KidAppAssetBundle.storeBuild
        try {
            KidAppAssetBundle.storeBuild = { true }
            val r = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin) as KidAppAssetBundle.Loaded.Serve).responder
            assertEquals(404, r.respond(Uri.parse("$origin/js/x.js"), "GET")!!.statusCode)
            KidAppAssetBundle.storeBuild = { false }
            val s = (KidAppAssetBundle.load(Fake(manifest(), intact()), origin) as KidAppAssetBundle.Loaded.Serve).responder
            assertNull("CONTROL", s.respond(Uri.parse("$origin/js/x.js"), "GET"))
        } finally { KidAppAssetBundle.storeBuild = saved }
    }

    // Mutation: drop the origin check ⇒ red (a staging page would run prod code, or the reverse).
    @Test fun anotherOriginsManifestServesNothing() {
        val r = KidAppAssetBundle.load(Fake(manifest("https://app.dashieapp.com"), intact()), origin)
        assertTrue(r is KidAppAssetBundle.Loaded.Refused && r.reason.contains("not this build's origin"))
    }

    // Mutation: serve whatever is present ⇒ red (the missing file would come from the LIVE origin: two versions at once).
    @Test fun oneMissingFileServesNothing() {
        val r = KidAppAssetBundle.load(Fake(manifest(), mapOf(sha(page) to page)), origin)
        assertTrue(r is KidAppAssetBundle.Loaded.Refused && r.reason.contains("/js/kid-app/kid-app-entry.js"))
    }

    @Test fun noManifestOrNoFilesOrABadManifestServesNothing() {
        assertTrue(KidAppAssetBundle.load(Fake(null, intact()), origin) is KidAppAssetBundle.Loaded.Refused)
        assertTrue(KidAppAssetBundle.load(Fake(manifest(), null), origin) is KidAppAssetBundle.Loaded.Refused)
        assertTrue(KidAppAssetBundle.load(Fake("{not json", intact()), origin) is KidAppAssetBundle.Loaded.Refused)
    }

    // §⑨ (O's required addition): a refused STAGING set lands on the network's STORE entry, so the line must say the
    // friends feature is absent by accident. Mutation: drop the staging clause ⇒ leg 1 red; add it on store ⇒ leg 2 red.
    @Test
    fun `a staging refusal names the store-entry fallback and that the missing friends feature is not a decision`() {
        val m = KidAppAssetBundle.refusalMessage("manifest refused: unparseable", store = false)
        assertTrue(m.startsWith("DROP: KIDAPP manifest refused: unparseable - serving nothing"))
        assertTrue(m.contains("STAGING build will now load the STORE entry"))
        assertTrue(m.contains("Talk to a Friend will be absent"))
    }

    // D-378 (c): this leg USED to pin "every request goes to the network" for the store build - the hole, written down as
    // the expected behaviour. It was the red-first anchor (red against the new message, 10-20). Mutation: restore it ⇒ red.
    @Test
    fun `a store refusal says the website is NOT the fall-back (broken-install screen, 404)`() {
        val m = KidAppAssetBundle.refusalMessage("no kid-app/files in this APK", store = true)
        assertTrue(m.startsWith("DROP: KIDAPP no kid-app/files in this APK - serving nothing, and NOT the website"))
        assertTrue(m.contains("broken-install screen"))
        assertFalse("never the staging consequence", m.contains("goes to the network"))
    }

    @Test
    fun `this variant's field reaches refuse() (control - staging flavor and family flavors read false)`() {
        assertEquals(com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD, KidAppAssetBundle.storeBuild())
    }
}
