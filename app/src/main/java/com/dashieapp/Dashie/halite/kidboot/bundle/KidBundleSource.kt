package com.dashieapp.Dashie.halite.kidboot.bundle

import android.content.res.AssetManager
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Where a bundle's file bytes come from. Both sources use one layout: a file is stored under its sha256
 * (`files/<sha256>`), so the manifest format and [KidBundleResponder] are the same for both.
 *  - [stored]: the kid fast layer's DOWNLOADED set in filesDir ([KidBundleStore]), re-hashed before serving;
 *  - [assets]: Dashie Kids' set shipped in the APK (BW-STRUCTURE-dashie-kids-boot.md A3), authenticated by the
 *    APK signature and checked at build time, so it is never re-hashed at boot.
 */
fun interface KidBundleSource {
    /** The bytes of [file]. Throws when they cannot be opened; the responder sends that request to the network, loudly. */
    fun open(file: KidBundleFile): InputStream

    companion object {
        fun stored(filesDir: File) = KidBundleSource { FileInputStream(File(filesDir, it.sha256)) }

        /** [dir] is the bundle's asset directory, e.g. `kid-app`; files live in `<dir>/files/<sha256>`. */
        fun assets(assets: AssetManager, dir: String) = KidBundleSource { assets.open("$dir/files/${it.sha256}") }
    }
}
