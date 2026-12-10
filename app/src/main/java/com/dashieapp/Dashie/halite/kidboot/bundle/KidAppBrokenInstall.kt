package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * 🔴 D-378 (c), O 10-20: what the Dashie Kids STORE build answers when its asset set was REFUSED at load (no manifest,
 * wrong origin, a missing file). Before this, a refused set served nothing and every request went to the live origin:
 * the whole Kids app running from the website, working, so nothing looked wrong (Apple 2.5.2 covers all of it then).
 *
 * Same origin only (the origin the set should have been for): a page (.html, or a path with no extension) gets
 * [PAGE], a screen a person can read and act on; everything else gets an empty 404, so no module, stylesheet or asset
 * comes from the website. Other origins are not ours to refuse (the household's data APIs keep their normal path).
 * Staging never comes here: it keeps the network fall-back, which is how a broken staging set stays diagnosable.
 */
internal object KidAppBrokenInstall {

    /** The answer for one request, or null for the normal path (another origin). Pure. */
    fun respond(url: Uri, origin: String): WebResourceResponse? {
        if (KidBundleResponder.originOf(url) != origin) return null
        val path = url.path ?: "/"
        val last = path.substringAfterLast('/')
        val page = path.endsWith(".html") || !last.contains('.')
        val body = if (page) PAGE.toByteArray() else ByteArray(0)
        return WebResourceResponse(if (page) "text/html" else "text/plain", "utf-8", ByteArrayInputStream(body)).apply {
            // 200 for the page so every WebView renders it; the header says what it is.
            if (page) setStatusCodeAndReasonPhrase(200, "OK") else setStatusCodeAndReasonPhrase(404, "Not Found")
            responseHeaders = mapOf("Cache-Control" to "no-store", "X-Dashie-Kid-Bundle" to "broken-install")
        }
    }

    /**
     * 🔴 D-391 (O 10-21): the answer to a NAVIGATION to a same-origin page a VALID store set does not contain (the set
     * itself was accepted; this one page is not in it). vc442 went to the website's /login/ live instead. 200 so every
     * WebView renders it; the header and the code say what it is. The one way on is the app's own entry page, which a
     * valid set always holds.
     */
    fun pageMissing(): WebResourceResponse =
        WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(PAGE_MISSING.toByteArray())).apply {
            setStatusCodeAndReasonPhrase(200, "OK")
            responseHeaders = mapOf("Cache-Control" to "no-store", "X-Dashie-Kid-Bundle" to "page-missing")
        }

    /** No script, no external resource: it must render with nothing else loading. */
    internal const val PAGE = "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Dashie Kids</title></head>" +
        "<body style=\"margin:0;font-family:sans-serif;background:#ffffff;color:#1f2933;display:flex;" +
        "align-items:center;justify-content:center;min-height:100vh;text-align:center\">" +
        "<main style=\"max-width:32em;padding:24px\"><h1 style=\"font-size:1.6em\">Dashie Kids can't start</h1>" +
        "<p style=\"font-size:1.1em;line-height:1.5\">Part of this app is missing. Ask a grown-up to reinstall " +
        "Dashie Kids from the app store.</p><p style=\"color:#52606d;font-size:.9em\">Code: KIDAPP-SET-REFUSED</p>" +
        "</main></body></html>"

    /** D-391: same look as [PAGE]; a link back to the entry page instead of "reinstall" (the install is fine). */
    internal const val PAGE_MISSING = "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Dashie Kids</title></head>" +
        "<body style=\"margin:0;font-family:sans-serif;background:#ffffff;color:#1f2933;display:flex;" +
        "align-items:center;justify-content:center;min-height:100vh;text-align:center\">" +
        "<main style=\"max-width:32em;padding:24px\"><h1 style=\"font-size:1.6em\">This part of Dashie Kids isn't here</h1>" +
        "<p style=\"font-size:1.1em;line-height:1.5\">Go back and try something else. If it keeps happening, ask a " +
        "grown-up to update Dashie Kids.</p><p><a href=\"/kid/app.html\" style=\"font-size:1.1em\">Back to Dashie Kids</a></p>" +
        "<p style=\"color:#52606d;font-size:.9em\">Code: KIDAPP-PAGE-MISSING</p></main></body></html>"
}
