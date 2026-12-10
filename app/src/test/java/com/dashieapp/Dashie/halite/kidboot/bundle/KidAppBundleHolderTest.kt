package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

/**
 * KidAppBundleHolder: the main WebView's one bundle answer (KS-STRUCTURE-dashie-kids-a3-wiring.md, O's 3 changes).
 * The off leg is first: the hook runs on EVERY flavor (it sits above DashieWebViewClient's ALLOW_URL_CONFIG return),
 * so a non-kids build must do nothing at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidAppBundleHolderTest {

    private val origin = "https://dev.dashieapp.com"
    private val page = "<html>kids</html>".toByteArray()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val manifest = JSONObject()
        .put("format", 1).put("version", 1792100000L).put("gitSha", "abc1234").put("origin", origin)
        .put("entry", "/kid/app.html").put("nativeApi", 1).put("handoverVersion", 1).put("cacheSchema", 1)
        .put("minBundleVersion", 0)
        .put("files", JSONArray().put(JSONObject().put("path", "/kid/app.html").put("sha256", sha(page))
            .put("size", page.size).put("mime", "text/html")))
        .toString()

    private var assetReads = 0
    private val fake = object : KidAppAssetBundle.Assets {
        override fun manifest(dir: String): String { assetReads++; return manifest }
        override fun fileNames(dir: String) = setOf(sha(page))
        override fun source(dir: String) = KidBundleSource { ByteArrayInputStream(page) }
    }

    // The staging miss (network) unless a leg says otherwise: the dashieKidsProd variant defaults to the D-378 refusal.
    private val savedStore = KidAppAssetBundle.storeBuild

    private fun on() {
        KidAppAssetBundle.storeBuild = { false }
        KidAppBundleHolder.enabled = { true }
        KidAppBundleHolder.expectedOrigin = { origin }
        KidAppBundleHolder.assetsOf = { fake }
    }

    private fun logs(tag: String = "KidAppAssets") = ShadowLog.getLogsForTag(tag).map { it.msg }

    @After fun reset() { KidAppBundleHolder.resetForTest(); KidAppAssetBundle.storeBuild = savedStore }

    // The guard's DEFAULT is the build flag: false on every family flavor (prod, firetv, sideload…), true only in Dashie
    // Kids. Mutation: default the guard to true ⇒ red on every family variant.
    @Test fun theGuardDefaultsToTheBuildFlag() {
        assertEquals(com.dashieapp.Dashie.BuildConfig.KIDS_APP, KidAppBundleHolder.enabled())
    }

    // Mutation: drop the `if (!enabled()) return null` guard ⇒ red (a family / firetv build would load and serve).
    @Test fun offTheHookDoesNothingAtAll() {
        KidAppBundleHolder.enabled = { false }          // what every family flavor's default is (leg above)
        KidAppBundleHolder.assetsOf = { fake }          // assets ARE present; only the guard stands in the way
        assertNull(KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET"))
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertEquals("the asset set is never even read", 0, assetReads)
        assertEquals("no summary, no DROP", emptyList<String>(), logs())
    }

    // Positive control for the leg above: the same assets, guard on, DO serve.
    @Test fun onItServesTheEntryAndSummarisesTheLoadWithHookRan() {
        on()
        assertNotNull(KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET"))
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertTrue(logs().any { it.startsWith("KIDAPP: summary hook=ran asked=1 served=1 network=0 code-misses=0 asset-misses=0 v=1792100000") })
    }

    // O's change 2: served=0 must say whether the hook ran.
    @Test fun anEntryLoadTheHookNeverSawIsItsOwnDrop() {
        on()
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertTrue(logs().any { it.startsWith("KIDAPP: summary hook=absent asked=0 served=0") })
        assertTrue(logs().any { it.startsWith("DROP: KIDAPP the entry page loaded but the hook was never asked") })
    }

    // Counters are per page load: the second load reports its own numbers, not the process total.
    @Test fun theSummaryIsPerPageLoad() {
        on()
        KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET")
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        KidAppBundleHolder.respond(null, Uri.parse("$origin/api/x.json"), "GET")
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertTrue(logs().last { it.startsWith("KIDAPP: summary") }.startsWith("KIDAPP: summary hook=ran asked=1 served=0 network=1 code-misses=0"))
    }

    // Mutation: stop reporting code misses ⇒ red (a mixed-version page would look clean).
    @Test fun aCodeMissIsADropOncePerPathAndCounted() {
        on()
        repeat(2) { KidAppBundleHolder.respond(null, Uri.parse("$origin/js/live-only.js"), "GET") }
        KidAppBundleHolder.respond(null, Uri.parse("$origin/artwork/x.png"), "GET")   // not code: no DROP
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertEquals(1, logs().count { it.startsWith("DROP: KIDAPP code request went to the network: /js/live-only.js") })
        assertTrue(logs().any { it.contains("code-misses=2") })
    }

    // D-378: in the store build the same miss is REFUSED, and the line says so (never "went to the network").
    // Mutation: word both cases the same ⇒ red.
    @Test fun aStoreCodeMissIsARefusedDropCountedAndNotNetwork() {
        val saved = KidAppAssetBundle.storeBuild
        try {
            on()
            KidAppAssetBundle.storeBuild = { true }
            repeat(2) { KidAppBundleHolder.respond(null, Uri.parse("$origin/js/live-only.js"), "GET") }
            KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
            assertEquals(1, logs().count { it.startsWith("DROP: KIDAPP code request refused (store build, 404): /js/live-only.js") })
            assertFalse(logs().any { it.startsWith("DROP: KIDAPP code request went to the network") })
            assertTrue(logs().any { it.contains("network=0 code-misses=2") })
        } finally { KidAppAssetBundle.storeBuild = saved }
    }

    // D-378 (c): a set REFUSED at load. Store build: the entry page is the broken-install screen, code and assets 404,
    // other origins keep their path; staging (the control, same broken assets) sends the entry to the network.
    // Mutations: drop the storeBuild check ⇒ the staging leg reds; return null on refusal ⇒ the store legs red.
    private val noManifest = object : KidAppAssetBundle.Assets {
        override fun manifest(dir: String): String? = null
        override fun fileNames(dir: String): Set<String>? = null
        override fun source(dir: String) = KidBundleSource { ByteArrayInputStream(ByteArray(0)) }
    }

    @Test fun aRefusedSetInTheStoreBuildShowsTheBrokenInstallScreenAndNeverTheWebsite() {
        on(); KidAppBundleHolder.assetsOf = { noManifest }
        KidAppAssetBundle.storeBuild = { true }
        val page = KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET")
        assertNotNull("store: the entry page is answered, not fetched", page)
        assertEquals(200, page!!.statusCode)
        assertTrue(page.data.readBytes().decodeToString().contains("Dashie Kids can't start"))
        for (p in listOf("/js/kid-app/kid-app-entry.js", "/css/kid.css", "/artwork/x.png")) {
            assertEquals(p, 404, KidAppBundleHolder.respond(null, Uri.parse("$origin$p"), "GET")!!.statusCode)
        }
        assertNull("another origin keeps its path", KidAppBundleHolder.respond(null, Uri.parse("https://cwg.supabase.co/rest/v1/x"), "GET"))
        assertTrue(logs().any { it.startsWith("DROP: KIDAPP store build refused /kid/app.html (the asset set was refused: no kid-app/manifest.json") })
    }

    @Test fun aRefusedSetInStagingStillFallsBackToTheNetwork() {
        on(); KidAppBundleHolder.assetsOf = { noManifest }
        assertNull("CONTROL staging: the network", KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET"))
        assertNull(KidAppBundleHolder.respond(null, Uri.parse("$origin/js/x.js"), "GET"))
    }

    // The screen must render with nothing else loading: no script, no external resource. Mutation: add a <script> ⇒ red.
    @Test fun theBrokenInstallScreenStandsAlone() {
        val p = KidAppBrokenInstall.PAGE
        assertFalse(p.contains("<script", ignoreCase = true))
        assertFalse(Regex("(src|href)=").containsMatchIn(p))
        assertTrue(p.contains("reinstall"))
    }

    // O 10-18: vc415 fetched 10 celebration GIFs live and the code-only counter said nothing. Positive control: a
    // deliberately absent non-code asset fires the WARN, once per path, path only (the query never reaches the log).
    // Mutation: route non-code misses nowhere (drop onAssetMiss) ⇒ red.
    @Test fun anAssetMissIsAWarnOncePerPathCountedAndPathOnly() {
        on()
        repeat(2) { KidAppBundleHolder.respond(null, Uri.parse("$origin/artwork/__absent-control.png?token=secret"), "GET") }
        KidAppBundleHolder.respond(null, Uri.parse("https://cdn.example/x.png"), "GET")   // cross-origin: not counted
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        assertEquals(1, logs().count { it.startsWith("WARN: KIDAPP asset request went to the network: /artwork/__absent-control.png (not-in-manifest)") })
        assertFalse("never the query", logs().any { it.contains("secret") })
        assertFalse("never a code DROP for an image", logs().any { it.startsWith("DROP: KIDAPP code request") })
        assertTrue(logs().any { it.contains("code-misses=0 asset-misses=2") })
    }

    // O 10-18 condition 1: the floor prints after every summary, clean or not. Mutation: drop Log.i(TAG, FLOOR) ⇒ red.
    @Test fun theFloorPrintsAfterACleanSummaryToo() {
        on()
        KidAppBundleHolder.respond(null, Uri.parse("$origin/kid/app.html"), "GET")
        KidAppBundleHolder.onPageFinished("$origin/kid/app.html")
        val l = logs()
        val i = l.indexOfFirst { it.startsWith("KIDAPP: summary") }
        assertTrue(l[i].contains("network=0 code-misses=0 asset-misses=0"))
        assertEquals(KidAppBundleHolder.FLOOR, l[i + 1])
        assertTrue(l[i + 1].contains("NOT cross-origin"))
    }

    // The seam (§1): nothing but the holder loads the asset set, so no second "which bundle is current" can grow.
    @Test fun theHolderIsTheOnlyCallerOfLoad() {
        val main = File("src/main/java")
        assertTrue("run from the app module: ${main.absolutePath}", main.isDirectory)
        val callers = main.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("KidAppAssetBundle.load(") }.map { it.name }.toList()
        assertEquals(listOf("KidAppBundleHolder.kt"), callers)
    }

    // vc413 on the Samsung (10-18): the WS-proxy pre-fetch loaded the entry page as data, so the hook never saw it and the
    // page imported 176 modules live. The entry must be loaded directly. Mutation: return false ⇒ red.
    @Test fun theKidsEntryPageMustLoadDirectlySoTheHookServesIt() {
        KidAppBundleHolder.enabled = { true }
        assertTrue(KidAppBundleHolder.mustLoadDirect("https://dev.dashieapp.com/kid/app.html"))
        assertTrue(KidAppBundleHolder.mustLoadDirect("https://dev.dashieapp.com/kid/app.html?cb=1"))
        assertFalse("another page keeps its own route", KidAppBundleHolder.mustLoadDirect("https://dev.dashieapp.com/login/"))
        assertFalse(KidAppBundleHolder.mustLoadDirect("not a url %%"))
        KidAppBundleHolder.enabled = { false }
        assertFalse("a family build never takes this branch", KidAppBundleHolder.mustLoadDirect("https://dev.dashieapp.com/kid/app.html"))
    }

    // GATE: MainUrlHandler asks mustLoadDirect BEFORE the WS-proxy branch, or the pre-fetch wins again.
    // Mutation: move the branch below `needsWsProxy()` ⇒ red.
    @Test fun mainUrlHandlerAsksBeforeTheWsProxyBranch() {
        val src = File("src/main/java/com/dashieapp/Dashie/MainUrlHandler.kt").readText()
        val direct = src.indexOf("KidAppBundleHolder.mustLoadDirect(url)")
        val proxy = src.indexOf("wsProxyDelegate?.needsWsProxy() == true")
        assertTrue("MainUrlHandler must call mustLoadDirect", direct > 0)
        assertTrue("the WS-proxy branch anchor must exist", proxy > 0)
        assertTrue("mustLoadDirect must come before the WS-proxy branch", direct < proxy)
    }
}
