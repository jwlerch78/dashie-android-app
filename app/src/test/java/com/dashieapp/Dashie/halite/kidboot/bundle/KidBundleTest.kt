package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.CompletableFuture

/**
 * The downloaded kid bundle (dashieapp_staging `.reference/build-plans/20260929_KID_PAGE_DOWNLOADED_BUNDLE.md`):
 * signature and origin, manifest validation, two-phase storage, incremental staging, the skew checks and the
 * server's all-or-nothing rule. Each leg names the mutation that turns it red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidBundleTest {

    @get:Rule val tmp = TemporaryFolder()

    private val origin = "https://dev.dashieapp.com"
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val spki = Base64.encodeToString(keys.public.encoded, Base64.NO_WRAP)
    private val sig = KidBundleSignature(mapOf(origin to spki))

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** path → content */
    private val content = mapOf(
        "/kid/index.html" to "<html>kid</html>",
        "/js/kid-entry/kid-entry.js" to "console.log('kid')",
        "/css/core/base.css" to "body{}",
    )

    private fun payload(
        files: Map<String, String> = content, version: Long = 100, o: String = origin, nativeApi: Int = 1,
        handover: Int = 1, cacheSchema: Int = 1, minBundle: Long = 0,
    ): String {
        val arr = JSONArray()
        files.forEach { (p, c) ->
            val mime = when { p.endsWith(".html") -> "text/html"; p.endsWith(".css") -> "text/css"; else -> "text/javascript" }
            arr.put(JSONObject().put("path", p).put("sha256", sha(c.toByteArray())).put("size", c.toByteArray().size).put("mime", mime))
        }
        return JSONObject().put("format", 1).put("version", version).put("gitSha", "abc1234").put("origin", o)
            .put("entry", "/kid/index.html").put("nativeApi", nativeApi).put("handoverVersion", handover)
            .put("cacheSchema", cacheSchema).put("minBundleVersion", minBundle).put("files", arr).toString()
    }

    private fun envelope(payload: String, signer: KeyPair = keys): String {
        val bytes = payload.toByteArray()
        val s = Signature.getInstance("SHA256withECDSA").apply { initSign(signer.private); update(bytes) }.sign()
        return JSONObject().put("payload", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .put("signature", Base64.encodeToString(s, Base64.NO_WRAP)).toString()
    }

    // ── signature ─────────────────────────────────────────────────────────────────────────────

    @Test fun aValidEnvelopeVerifies() {
        val v = sig.verify(envelope(payload()), origin)
        assertTrue(v.toString(), v is KidBundleSignature.Verified.Ok)
        assertEquals(3, (v as KidBundleSignature.Verified.Ok).manifest.files.size)
    }

    // Mutation: skip v.verify(sig) ⇒ red (a tampered manifest would be trusted).
    @Test fun aTamperedPayloadIsRejected() {
        val good = JSONObject(envelope(payload()))
        val evil = payload(files = content + ("/js/evil.js" to "steal()"))
        good.put("payload", Base64.encodeToString(evil.toByteArray(), Base64.NO_WRAP))
        assertRejected(sig.verify(good.toString(), origin), "signature")
    }

    @Test fun anotherKeysSignatureIsRejected() {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertRejected(sig.verify(envelope(payload(), other), origin), "signature")
    }

    // Mutation: drop the origin comparison ⇒ red (staging's bundle would run on another environment).
    @Test fun aManifestSignedForAnotherOriginIsRejected() {
        val twoOrigins = KidBundleSignature(mapOf(origin to spki, "https://app.dashieapp.com" to spki))
        assertRejected(twoOrigins.verify(envelope(payload(o = origin)), "https://app.dashieapp.com"), "signed for")
    }

    @Test fun noPinnedKeyMeansNoBundle() {
        assertFalse(KidBundleSignature().hasKeyFor("https://app.dashieapp.com"))
        assertTrue("staging is pinned", KidBundleSignature().hasKeyFor("https://dev.dashieapp.com"))
        assertRejected(sig.verify(envelope(payload()), "https://local.dashieapp.com"), "no pinned key")
    }

    @Test fun garbageIsRejectedNotThrown() {
        assertRejected(sig.verify("not json", origin), "unverifiable")
        assertRejected(sig.verify("{}", origin), "unverifiable")
    }

    // The contract's other half: a manifest the REAL JS build wrote and signed (gen-kid-bundle-fixture.mjs)
    // verifies and parses here. Mutation: rename a field in buildPayload and regenerate ⇒ red.
    @Test fun theJsSignedGoldenManifestVerifiesAndParses() {
        val text = javaClass.classLoader!!.getResource("kid-bundle/golden.json")!!.readText()
        val g = JSONObject(text)
        val origin = g.getString("origin")
        val v = KidBundleSignature(mapOf(origin to g.getString("spki"))).verify(g.getJSONObject("envelope").toString(), origin)
        assertTrue(v.toString(), v is KidBundleSignature.Verified.Ok)
        val m = (v as KidBundleSignature.Verified.Ok).manifest
        val expect = g.getJSONObject("expect")
        assertEquals(expect.getLong("version"), m.version)
        assertEquals(expect.getString("entry"), m.entry)
        val paths = expect.getJSONArray("paths")
        assertEquals((0 until paths.length()).map { paths.getString(it) }, m.files.map { it.path })
        assertEquals(KidBundle.NATIVE_API, m.nativeApi)
    }

    // ── manifest ─────────────────────────────────────────────────────────────────────────────

    // Mutation: drop any one validation ⇒ its line goes red.
    @Test fun manifestValidationRefusesTheWholeSet() {
        fun bad(p: String) = KidBundleManifest.parse(p) as? KidBundleManifest.Parsed.Bad
        assertNotNull("path traversal", bad(payload(files = mapOf("/kid/index.html" to "x", "/../etc/passwd" to "y"))))
        assertNotNull("entry missing", bad(payload(files = mapOf("/js/a.js" to "x"))))
        assertNotNull("format", bad(JSONObject(payload()).put("format", 2).toString()))
        assertNotNull("mime", bad(JSONObject(payload()).apply { getJSONArray("files").getJSONObject(0).put("mime", "application/x-sh") }.toString()))
        assertNotNull("sha", bad(JSONObject(payload()).apply { getJSONArray("files").getJSONObject(0).put("sha256", "ABC") }.toString()))
        assertNotNull("origin", bad(payload(o = "ftp://x")))
        assertTrue(KidBundleManifest.parse(payload()) is KidBundleManifest.Parsed.Ok)
    }

    // KS 10-26: the cap, both ways. Today's Dashie Kids set (1,576 files) parses; one file over the cap is refused, naming it.
    // Mutation: put MAX_FILES back to 1000 => the first line reds; drop the check => the second does.
    @Test fun theFileCapAdmitsTodaysKidsSetAndRefusesOneOver() {
        fun files(n: Int) = (listOf("/kid/index.html") + (1 until n).map { "/js/vendor/twemoji/$it.svg" }).associateWith { "x$it" }
        assertTrue("1,576 files", KidBundleManifest.parse(payload(files = files(1576))) is KidBundleManifest.Parsed.Ok)
        val over = KidBundleManifest.parse(payload(files = files(KidBundleManifest.MAX_FILES + 1))) as? KidBundleManifest.Parsed.Bad
        assertNotNull("one over the cap", over)
        assertTrue(over!!.reason, over.reason.contains("max ${KidBundleManifest.MAX_FILES}"))
    }

    // ── store + updater ──────────────────────────────────────────────────────────────────────

    private class Live : KidBundleUpdater.LiveVersions {
        var recorded: List<Any>? = null
        override fun record(version: Long, handoverVersion: Int, cacheSchema: Int, minBundleVersion: Long) {
            recorded = listOf(version, handoverVersion, cacheSchema, minBundleVersion)
        }
    }

    private inner class Server(var files: Map<String, String> = content, var manifest: String = envelope(payload())) {
        val downloads = mutableListOf<String>()
        val drops = mutableListOf<String>()
        fun fetch(url: String): String? = if (url.startsWith("$origin${KidBundle.MANIFEST_PATH}?t=")) manifest else null
        /** The off-file's answer; null = a network error. Default: no off-file (404). */
        var off: KidBundleUpdater.HttpAnswer? = KidBundleUpdater.HttpAnswer(404, null)
        fun install(url: String, dest: File, expectSha: String): String? {
            downloads += url
            val path = Uri.parse(url).path!!
            val body = files[path] ?: return "404"
            if (sha(body.toByteArray()) != expectSha) return "sha256 MISMATCH"
            dest.writeText(body)
            return null
        }
        fun updater(store: KidBundleStore, live: Live = Live()) =
            KidBundleUpdater(store, sig, live, ::fetch, ::install, fetchOff = { off }) { drops += it }
    }

    private fun store() = KidBundleStore(File(tmp.root, "kid-bundle"))

    // Mutation: activate a set without its COMPLETE marker ⇒ red (a half-downloaded bundle would be served).
    @Test fun stagingIsTwoPhaseAndOnlyACompleteSetActivates() {
        val st = store()
        val srv = Server()
        assertTrue(srv.updater(st).run(origin, now = 1).startsWith("staged v=100"))
        assertTrue("nothing active until the next boot", st.readActive(sig, origin) is KidBundleStore.Read.None)
        assertEquals("activated", st.activatePending())
        val ok = st.readActive(sig, origin) as KidBundleStore.Read.Ok
        assertNull(st.verifyFiles(ok.loaded))
        assertTrue("every download is cache-busted by its sha", srv.downloads.all { Regex("\\?v=[0-9a-f]{16}$").containsMatchIn(it) })

        st.beginPending() // an interrupted download: no COMPLETE
        assertNull("an incomplete set is never activated", st.activatePending())
        assertTrue("the active set survives", st.readActive(sig, origin) is KidBundleStore.Read.Ok)
    }

    // Mutation: always download ⇒ red (every deploy would re-fetch ~1.2 MB).
    @Test fun aNewDeployDownloadsOnlyTheChangedFiles() {
        val st = store()
        val srv = Server()
        srv.updater(st).run(origin); st.activatePending()
        srv.downloads.clear()
        val changed = content + ("/js/kid-entry/kid-entry.js" to "console.log('kid v2')")
        srv.files = changed
        srv.manifest = envelope(payload(files = changed, version = 200))
        val out = srv.updater(st).run(origin)
        assertTrue(out, out.contains("downloaded=1 reused=2"))
        assertEquals(1, srv.downloads.size)
        assertEquals("up to date after activation", true, st.activatePending() == "activated" && srv.updater(st).run(origin).startsWith("up to date v=200"))
    }

    // Mutation: stage despite a failed file ⇒ red (an incomplete set would become active next boot).
    @Test fun oneBadFileStagesNothing() {
        val st = store()
        val srv = Server(files = content + ("/css/core/base.css" to "body{color:red}")) // served ≠ signed
        val out = srv.updater(st).run(origin)
        assertTrue(out, out.startsWith("failed:") && out.contains("/css/core/base.css") && out.contains("sha256 MISMATCH"))
        assertEquals(1, srv.drops.size)
        assertNull("nothing pending", st.activatePending())

        // Mutation: wipe pending on each attempt ⇒ red. The retry fetches ONLY the file that failed.
        srv.files = content
        srv.downloads.clear()
        val retry = srv.updater(st).run(origin)
        assertTrue(retry, retry.startsWith("staged v=100") && retry.contains("downloaded=1") && retry.contains("kept="))
        assertEquals(listOf("/css/core/base.css"), srv.downloads.map { Uri.parse(it).path })
        assertEquals("activated", st.activatePending())
    }

    // ── the off-file (plan §3.4) ─────────────────────────────────────────────────────────────

    private fun off(code: Int, body: String?) = KidBundleUpdater.classifyOff(KidBundleUpdater.HttpAnswer(code, body), origin)

    // Mutation: read "200" as off ⇒ red on the captive portal (the fleet would switch off on hotel wifi).
    @Test fun aCaptivePortalPageIsNotAnOffFile() {
        val portal = "<!DOCTYPE html><html><head><title>Sign in to Hotel WiFi</title></head><body>Accept terms</body></html>"
        assertEquals(KidBundleUpdater.OffCheck.Unknown(null), off(200, portal))
    }

    // Mutation: drop any condition ⇒ its line goes red.
    @Test fun onlyTheExactSentinelSwitchesOffAndAFailedOffFileIsLoud() {
        assertEquals(KidBundleUpdater.OffCheck.Off, off(200, "{\"off\": true, \"origin\": \"$origin\"}"))
        assertEquals(KidBundleUpdater.OffCheck.Absent, off(404, null))
        assertEquals("network error: quiet, no change", KidBundleUpdater.OffCheck.Unknown(null), KidBundleUpdater.classifyOff(null, origin))
        assertEquals(KidBundleUpdater.OffCheck.Unknown(null), off(503, null))
        assertEquals(KidBundleUpdater.OffCheck.Unknown(null), off(200, "off"))
        fun loud(body: String, contains: String) {
            val c = off(200, body) as KidBundleUpdater.OffCheck.Unknown
            assertTrue("$body -> ${c.loud}", c.loud?.contains(contains) == true)
        }
        loud("{\"off\": true, \"origin\": \"https://app.dashieapp.com\"}", "origin https://app.dashieapp.com != device $origin")
        loud("{\"off\": true, \"origin\": \"$origin/\"}", "!= device")
        loud("{\"off\": \"true\", \"origin\": \"$origin\"}", "not true")
        loud("{\"of\": true, \"origin\": \"$origin\"}", "not true")
        loud("{\"off\": true, \"origin\": \"$origin\", \"x\": 1}", "unexpected keys")
        loud("{\"off\": tru", "not valid JSON")
    }

    // Traps 133: the network is messier than a tidy double. Each of these is something today's staging edge
    // or a real network can hand over; every one must keep the bundle SERVING.
    @Test fun messyAnswersNeverSwitchOff() {
        fun notOff(code: Int, body: String?, loud: Boolean) {
            val c = off(code, body)
            assertTrue("$code '$body' -> $c", c is KidBundleUpdater.OffCheck.Unknown && (c.loud != null) == loud)
        }
        notOff(200, "{\"off\": true, \"origin\": \"$origin", loud = true)           // truncated mid-object
        notOff(200, "{\"off\": tr", loud = true)                                     // truncated mid-value
        notOff(200, "", loud = false)                                                 // empty 200
        notOff(200, "   \n", loud = false)                                             // whitespace only
        notOff(200, "{\"error\": {\"code\": \"502\", \"message\": \"Bad gateway\"}}", loud = true) // CDN error envelope
        notOff(200, "[{\"off\": true}]", loud = false)                                 // JSON, but not an object
        notOff(200, "\uFEFF{\"off\": true, \"origin\": \"$origin\"}", loud = false)  // a BOM: not our file's bytes
        notOff(200, null, loud = false)                                               // no body at all
        // An ERROR status carrying the exact sentinel (a CDN or origin error page that echoes a cached body): the
        // status alone must refuse it. Found by per-guard mutation: without this leg the non-2xx guard survived
        // deletion, because every other error case had no body and the body check caught it by accident.
        notOff(503, "{\"off\": true, \"origin\": \"$origin\"}", loud = false)
        notOff(302, "{\"off\": true, \"origin\": \"$origin\"}", loud = false)
    }

    // The REAL fetch against a deliberately badly-behaved server (not a tidy double): a dropped connection
    // mid-body, a redirect to another host, and a server error must all come back as "no usable answer" or
    // as a body the classifier then judges, never as a silent off.
    @Test fun theRealFetchSurvivesABadlyBehavedServer() {
        val server = okhttp3.mockwebserver.MockWebServer().apply { start() }
        try {
            // Dropped mid-body: the read fails, so there is no answer at all (no state change).
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("{\"off\": true, \"origin\": \"$origin\"}")
                .setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val dropped = KidBundleUpdater.httpGetWithStatus(server.url("/kid/bundle/off.json").toString())
            assertTrue("dropped -> $dropped", dropped == null || KidBundleUpdater.classifyOff(dropped, origin) != KidBundleUpdater.OffCheck.Off)

            // A redirect that lands on a login page with 200: followed, and the HTML body decides (quiet, not off).
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", server.url("/portal").toString()))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("<html>Sign in</html>"))
            val redirected = KidBundleUpdater.httpGetWithStatus(server.url("/kid/bundle/off.json").toString())
            assertEquals(KidBundleUpdater.OffCheck.Unknown(null), KidBundleUpdater.classifyOff(redirected, origin))

            // A 503 with a JSON-looking body: not 2xx, so quiet and no change.
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503).setBody("{\"off\": true, \"origin\": \"$origin\"}"))
            val err = KidBundleUpdater.httpGetWithStatus(server.url("/kid/bundle/off.json").toString())
            assertEquals(KidBundleUpdater.OffCheck.Unknown(null), KidBundleUpdater.classifyOff(err, origin))
        } finally {
            server.shutdown()
        }
    }

    // Only a definitive 404 may switch a deactivated bundle back on; an unusable answer changes nothing.
    @Test fun onlyA404Reactivates() {
        val st = store()
        val srv = Server(); srv.updater(st).run(origin); st.activatePending()
        srv.off = KidBundleUpdater.HttpAnswer(200, "{\"off\": true, \"origin\": \"$origin\"}")
        srv.updater(st).run(origin)
        for (answer in listOf(KidBundleUpdater.HttpAnswer(200, "<html>portal</html>"), KidBundleUpdater.HttpAnswer(503, null),
                KidBundleUpdater.HttpAnswer(200, "{\"off\": tr"), KidBundleUpdater.HttpAnswer(200, ""))) {
            srv.off = answer
            srv.updater(st).run(origin)
            assertTrue("still off after $answer", st.isOff)
        }
    }

    // Traps 133 again: the REAL download path (the updater's default install → ModelInstaller) against a server
    // that behaves like staging's Cloudflare edge did on 2026-09-30: it injects an analytics <script> into HTML
    // unless the request says Accept: */*. Every other updater test injects a tidy install and so cannot see
    // whether the header is still sent. Mutation: drop DOWNLOAD_HEADERS from the default install ⇒ red.
    @Test fun theRealDownloadGetsSignedBytesFromAnEdgeThatRewritesHtml() {
        val html = "<html><body>chores</body></html>"
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                if (request.path?.startsWith("/kid/bundle/off.json") == true) return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                val accept = request.getHeader("Accept")
                val injected = accept == null || accept.contains("text/html")
                val body = if (injected) html.replace("</body>", "<script src=\"https://beacon.example/b.js\"></script></body>") else html
                return okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/html").setBody(body)
            }
        }
        server.start()
        try {
            val mockOrigin = server.url("/").toString().trimEnd('/')
            val files = mapOf("/kid/index.html" to html)
            val env = envelope(payload(files = files, o = mockOrigin))
            val mockSig = KidBundleSignature(mapOf(mockOrigin to spki))
            val drops = mutableListOf<String>()
            val st = store()
            val out = KidBundleUpdater(st, mockSig, Live(), fetchText = { env }, drop = { drops += it }).run(mockOrigin)
            assertTrue("$out $drops", out.startsWith("staged v=100"))
            assertEquals("activated", st.activatePending())
            assertNull(st.verifyFiles((st.readActive(mockSig, mockOrigin) as KidBundleStore.Read.Ok).loaded))
        } finally {
            server.shutdown()
        }
    }

    // Mutation: delete on off ⇒ red (switching back on would cost a full re-download).
    @Test fun anOffFileDeactivatesWithoutDeletingAndItsRemovalReactivates() {
        val st = store()
        val srv = Server()
        srv.updater(st).run(origin); st.activatePending()
        val live = KidBundleSelector.Live(1, 1, 0)
        assertTrue(KidBundleSelector.choose(st, sig, origin, live) is KidBundleSelector.Choice.Serve)

        srv.off = KidBundleUpdater.HttpAnswer(200, "{\"off\": true, \"origin\": \"$origin\"}")
        assertTrue(srv.updater(st).run(origin).startsWith("off-file in force"))
        assertEquals("off-file", (KidBundleSelector.choose(st, sig, origin, live) as KidBundleSelector.Choice.Network).reason)
        assertTrue("files kept", st.readActive(sig, origin) is KidBundleStore.Read.Ok)

        srv.off = null // a network error must not switch it back on
        srv.updater(st).run(origin)
        assertTrue(st.isOff)

        srv.off = KidBundleUpdater.HttpAnswer(404, null)
        srv.downloads.clear()
        assertTrue(srv.updater(st).run(origin).contains("reactivated"))
        assertTrue(KidBundleSelector.choose(st, sig, origin, live) is KidBundleSelector.Choice.Serve)
        assertTrue("nothing re-downloaded", srv.downloads.isEmpty())
    }

    @Test fun aWrongOriginOffFileKeepsServingButSaysSo() {
        val st = store()
        val srv = Server(); srv.updater(st).run(origin); st.activatePending()
        srv.off = KidBundleUpdater.HttpAnswer(200, "{\"off\": true, \"origin\": \"https://dashieapp.com\"}")
        srv.drops.clear()
        srv.updater(st).run(origin)
        assertTrue(srv.drops.single(), srv.drops.single().startsWith("off-file ignored: origin https://dashieapp.com != device $origin"))
        assertFalse(st.isOff)
    }

    @Test fun theKillSwitchRemovesTheActiveSetAtTheNextCheck() {
        val st = store()
        val srv = Server()
        srv.updater(st).run(origin); st.activatePending()
        srv.manifest = envelope(payload(version = 150, minBundle = 9_999))
        val out = srv.updater(st).run(origin)
        assertTrue(out, out.startsWith("bundles switched off"))
        assertTrue(st.readActive(sig, origin) is KidBundleStore.Read.None)
        assertTrue(srv.drops.single().startsWith("kill switch"))
    }

    @Test fun theLiveVersionsAreRecordedAndATooNewBundleIsNotStaged() {
        val st = store()
        val live = Live()
        val srv = Server(manifest = envelope(payload(nativeApi = 2, handover = 3, cacheSchema = 4)))
        val out = srv.updater(st, live).run(origin)
        assertEquals(listOf<Any>(100L, 3, 4, 0L), live.recorded)
        assertTrue(out, out.contains("needs nativeApi 2"))
        assertTrue(srv.downloads.isEmpty())
    }

    @Test fun storedFilesAreRehashed() {
        val st = store()
        Server().updater(st).run(origin); st.activatePending()
        val ok = st.readActive(sig, origin) as KidBundleStore.Read.Ok
        File(ok.loaded.filesDir, sha("body{}".toByteArray())).writeText("body{}!")
        assertNotNull(st.verifyFiles(ok.loaded))
    }

    // ── selector ─────────────────────────────────────────────────────────────────────────────

    // Mutation: drop any skew line ⇒ its assertion goes red.
    @Test fun skewAgainstTheLiveDashboardTakesTheNetwork() {
        val m = (KidBundleManifest.parse(payload()) as KidBundleManifest.Parsed.Ok).manifest
        val same = KidBundleSelector.Live(1, 1, 0)
        assertNull(KidBundleSelector.skew(m, same))
        assertNull("never seen = no opinion", KidBundleSelector.skew(m, KidBundleSelector.Live(-1, -1, 0)))
        assertTrue(KidBundleSelector.skew(m, same.copy(handoverVersion = 2))!!.reason.startsWith("handoverVersion"))
        assertTrue(KidBundleSelector.skew(m, same.copy(cacheSchema = 2))!!.reason.startsWith("cacheSchema"))
        assertTrue(KidBundleSelector.skew(m, same.copy(minBundleVersion = 101))!!.dropActive)
        val tooNew = (KidBundleManifest.parse(payload(nativeApi = 2)) as KidBundleManifest.Parsed.Ok).manifest
        assertTrue(KidBundleSelector.skew(tooNew, same)!!.dropActive)
    }

    @Test fun theSelectorSaysWhy() {
        val st = store()
        val live = KidBundleSelector.Live(1, 1, 0)
        assertEquals("no-bundle", (KidBundleSelector.choose(st, sig, origin, live) as KidBundleSelector.Choice.Network).reason)
        assertEquals("no-key", (KidBundleSelector.choose(st, sig, "https://app.dashieapp.com", live) as KidBundleSelector.Choice.Network).reason)
        Server().updater(st).run(origin); st.activatePending()
        assertTrue(KidBundleSelector.choose(st, sig, origin, live) is KidBundleSelector.Choice.Serve)
    }

    // ── server ───────────────────────────────────────────────────────────────────────────────

    private fun loaded(): KidBundleStore.Loaded {
        val st = store()
        Server().updater(st).run(origin); st.activatePending()
        return (st.readActive(sig, origin) as KidBundleStore.Read.Ok).loaded
    }

    // Mutation: serve paths outside the manifest, or another origin ⇒ red.
    @Test fun theServerAnswersOnlyManifestPathsOnItsOrigin() {
        val server = KidBundleServer(loaded(), CompletableFuture.completedFuture(null)) { error("must not fail") }
        val page = server.respond(Uri.parse("$origin/kid/index.html"), "GET")!!
        assertEquals("text/html", page.mimeType)
        assertEquals("<html>kid</html>", page.data.readBytes().decodeToString())
        assertNotNull("query ignored", server.respond(Uri.parse("$origin/css/core/base.css?v=1"), "GET"))
        assertNull("not in the manifest", server.respond(Uri.parse("$origin/js/other.js"), "GET"))
        assertNull("another origin", server.respond(Uri.parse("https://evil.example/kid/index.html"), "GET"))
        assertNull("not a GET", server.respond(Uri.parse("$origin/kid/index.html"), "POST"))
        assertEquals(2, server.served.get())
        assertEquals("only same-origin misses count as network", 2, server.network.get())
        // Mutation: stop recording ⇒ red (CL could not tell which 20 requests went to the network).
        assertEquals(listOf("/js/other.js" to "not-in-manifest", "/kid/index.html" to "POST"),
            server.networkRequests.map { it.second to it.third })
    }

    // Mutation: serve before (or despite) the re-hash ⇒ red (a corrupted set would run).
    @Test fun aFailedFileCheckServesNothingAndSaysSoOnce() {
        val failures = mutableListOf<String>()
        val server = KidBundleServer(loaded(), CompletableFuture.completedFuture("sha256 of /css/core/base.css does not match")) { failures += it }
        assertNull(server.respond(Uri.parse("$origin/kid/index.html"), "GET"))
        assertNull(server.respond(Uri.parse("$origin/css/core/base.css"), "GET"))
        assertEquals(1, failures.size)
        assertEquals(0, server.served.get())
    }

    private fun assertRejected(v: KidBundleSignature.Verified, contains: String) {
        assertTrue("expected rejection containing '$contains', got $v",
            v is KidBundleSignature.Verified.Rejected && v.reason.contains(contains))
    }
}
