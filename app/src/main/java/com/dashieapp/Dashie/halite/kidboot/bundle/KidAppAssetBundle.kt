package com.dashieapp.Dashie.halite.kidboot.bundle

import android.content.res.AssetManager
import android.util.Log

/**
 * Dashie Kids' bundle, shipped IN THE APK (BW-STRUCTURE-dashie-kids-boot.md A3, KS review items 2-4). Layout,
 * written by the web build (`scripts/kid-app/build-kid-app.mjs`, W6):
 *   `<dir>/manifest.json`        the manifest JSON in the SAME format as the downloaded set (KidBundleManifest),
 *                                unsigned: the APK signature authenticates assets;
 *   `<dir>/files/<sha256>`       each file under its hash.
 *
 * What it checks, and what it deliberately does not:
 *  - the manifest parses and names THIS build's dashboard origin. Another origin serves nothing: it would answer
 *    a staging page with prod code (or the reverse);
 *  - every file in the manifest is present in the APK. One missing file serves NOTHING, because a miss would be
 *    fetched from the LIVE origin, and the page would run two versions at once;
 *  - NO signature and NO per-boot re-hash. The build checks each file's sha256 against its bytes (W6), and the
 *    APK signature covers the bytes from then on. The downloaded set's 4 s re-hash gate exists for files the
 *    device fetched itself, and would only cost boot time here.
 *
 * Markers: `KIDAPP: assets serving v=<version> files=<n> origin=<origin>`,
 * `DROP: KIDAPP <why> - serving nothing (every request goes to the network)`.
 */
object KidAppAssetBundle {
    private const val TAG = "KidAppAssets"
    const val DIR = "kid-app"

    /** What an asset directory holds, as narrow as the check needs (tests pass a map). */
    interface Assets {
        /** The manifest's text, or null when absent. */
        fun manifest(dir: String): String?
        /** The names in `<dir>/files`, or null when the directory is absent. */
        fun fileNames(dir: String): Set<String>?
        fun source(dir: String): KidBundleSource
    }

    sealed class Loaded {
        data class Serve(val responder: KidBundleResponder) : Loaded()
        data class Refused(val reason: String) : Loaded()
    }

    /** Main thread is fine: one small read and one directory listing. Never throws. */
    fun load(
        assets: Assets,
        expectedOrigin: String,
        dir: String = DIR,
        onCodeMiss: ((path: String, why: String, refused: Boolean) -> Unit)? = null,
        onAssetMiss: ((path: String, why: String) -> Unit)? = null,
        onPageMiss: ((path: String, why: String) -> Unit)? = null,
        /** D-378: the store build answers a code miss 404 rather than the live origin (KidBundleResponder). */
        refuseCodeMisses: Boolean = storeBuild(),
    ): Loaded {
        val text = try { assets.manifest(dir) } catch (e: Exception) { null }
            ?: return refuse("no $dir/manifest.json in this APK")
        val manifest = when (val p = KidBundleManifest.parse(text)) {
            is KidBundleManifest.Parsed.Bad -> return refuse("manifest refused: ${p.reason}")
            is KidBundleManifest.Parsed.Ok -> p.manifest
        }
        if (manifest.origin != expectedOrigin) {
            return refuse("manifest origin ${manifest.origin} is not this build's origin $expectedOrigin")
        }
        val present = try { assets.fileNames(dir) } catch (e: Exception) { null }
            ?: return refuse("no $dir/files in this APK")
        manifest.files.firstOrNull { it.sha256 !in present }?.let {
            return refuse("${it.path} (${it.sha256.take(12)}) is not in this APK")
        }
        Log.i(TAG, "KIDAPP: assets serving v=${manifest.version} files=${manifest.files.size} origin=${manifest.origin}")
        return Loaded.Serve(KidBundleResponder(manifest, assets.source(dir), ready = { true }, onCodeMiss = onCodeMiss, onAssetMiss = onAssetMiss,
            refuseCodeMisses = refuseCodeMisses, onPageMiss = onPageMiss))
    }

    /**
     * Whether this is the Dashie Kids STORE build (`BuildConfig.KIDS_STORE_BUILD`, KS-STRUCTURE-kids-v1-friends-exclusion-
     * and-hosts-20261018.md §⑨ S5). Injectable for tests.
     */
    @Volatile internal var storeBuild: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD }

    /**
     * The refusal line. 🔴 On a STAGING build it also names the consequence (O's required addition, §⑨ review): a refused
     * set falls back to the network, the network's kid/app.html names the STORE entry (it is the fail-closed default,
     * §⑨ S1), so this staging device will run WITHOUT Talk to a Friend - and the web slot will log the deliberate
     * "excluded in this build (store)" line, which here is a lie. Only the device knows which entry it should have had,
     * so the truth goes here, on EVERY refusal reason (all five exits above come through refuse()), not in the JS.
     */
    internal fun refusalMessage(why: String, store: Boolean): String =
        if (store) "DROP: KIDAPP $why - serving nothing, and NOT the website either: the STORE build shows the " +
            "broken-install screen and answers every same-origin request 404 (KidAppBrokenInstall, D-378)"
        else "DROP: KIDAPP $why - serving nothing (every request goes to the network)" +
            ". This STAGING build will now load the STORE entry from the network: Talk to a Friend will be absent, " +
            "and that is NOT a decision (the slot's 'excluded in this build (store)' line is wrong on this device)"

    private fun refuse(why: String): Loaded {
        Log.w(TAG, refusalMessage(why, storeBuild()))
        return Loaded.Refused(why)
    }

    /** The APK's own assets. */
    fun of(assetManager: AssetManager): Assets = object : Assets {
        override fun manifest(dir: String): String? =
            try { assetManager.open("$dir/manifest.json").use { it.readBytes().decodeToString() } } catch (e: java.io.IOException) { null }

        override fun fileNames(dir: String): Set<String>? =
            assetManager.list("$dir/files")?.takeIf { it.isNotEmpty() }?.toSet()

        override fun source(dir: String) = KidBundleSource.assets(assetManager, dir)
    }
}
