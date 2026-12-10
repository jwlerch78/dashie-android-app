package com.dashieapp.Dashie.halite.videofeed

import org.robolectric.shadows.ShadowLog
import java.net.URLEncoder

/**
 * The one log scan for "a camera password reached logcat" (DirectFeedLoginTest, OnDemandResolveLogTest). Every caller
 * pairs its absence leg with a CONTROL that logs the secret on purpose and sees this return true: without that, a
 * redacted line and a line that never ran look the same.
 */
object LogSecretScan {
    /** True when [secret] appears in any captured log line or throwable, raw or URL-encoded (how a login sits in a URL). */
    fun found(secret: String): Boolean {
        val enc = URLEncoder.encode(secret, "UTF-8")
        val forms = listOf(secret, enc, enc.replace("+", "%20"))
        return ShadowLog.getLogs().any { l -> forms.any { it in l.msg || it in (l.throwable?.toString() ?: "") } }
    }
}
