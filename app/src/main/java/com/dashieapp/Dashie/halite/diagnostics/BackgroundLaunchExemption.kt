package com.dashieapp.Dashie.halite.diagnostics

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * May this app start an Activity when it has no foreground one? ONE copy of the answer.
 *
 * Android 10+ refuses a background activity start, and the refusal is SILENT — `startActivity`
 * returns and nothing opens (see [ForegroundLaunchCheck]). The platform lists two exemptions that could matter to
 * us: "Display over other apps" (SYSTEM_ALERT_WINDOW) and holding the Home role. Only the first is used to DECIDE
 * ([mayLaunchFromBackground]); the Home role is reported ([isHomeApp], [describe]) but not trusted - see there.
 *
 * ## Why this is shared rather than copied
 *
 * The predicate had two homes: `PermissionsCatalog` (which shows the user both rows) and
 * `ForegroundLaunchCheck` (which reads only the overlay and then names the Home app in its own
 * fix hint — so its diagnostic could say "allow overlays or be the Home app" while never having
 * checked the second). [MainLifecycleHandler.performRestartApp] needed it as a THIRD caller, which
 * is the point at which the seam rule says share instead of mirroring (CLAUDE.md).
 *
 * 🧩 **lint:discovery triage 2026-10-08 (X): BENIGN — no `JS_KOTLIN_CONTRACTS.md` row.** The
 * duplication this file REMOVES was Kotlin↔Kotlin (`PermissionsCatalog`'s private `isHomeApp`).
 * Nothing here crosses a language or repo boundary: both inputs are Android platform state
 * (`SYSTEM_ALERT_WINDOW`, the Home role), read LIVE from the OS on every call, so there is no
 * stored value, no wire value, and no JS/console counterpart that could drift out of agreement.
 * ⚠️ The mirror-shaped phrasing above is kept ON PURPOSE — the gate detects by comment phrase, so
 * rewording it would delete this site from the gate's view instead of registering it (playbook,
 * "NEVER triage by rewording the comment").
 */
object BackgroundLaunchExemption {

    /**
     * The actionable sentence, so every caller gives the user the same repair. Overlay ONLY: the Home-app half was
     * removed 2026-10-11 because it did not work on Android 14 (BW1 arm ④) and, on Fire OS, can only be done over adb -
     * John: "This isn't practical for the average family though for a kid app."
     */
    const val FIX_HINT: String =
        "Fix: allow \"Display over other apps\" (Advanced › Permissions)"

    fun canDrawOverlays(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun isHomeApp(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) return rm.isRoleHeld(RoleManager.ROLE_HOME)
        }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }

    /**
     * May Dashie start an Activity from the background (a dead process, a receiver, a sticky service)? The ONE
     * answer every launch decision asks. It is "Display over other apps" ONLY.
     *
     * 🔴 The Home role is deliberately NOT an input. Measured 2026-10-11 (BW1 arm ④, Samsung SM-X200, Android 14):
     * Dashie held the Home role with the overlay off and Android refused the start (BAL_BLOCK). Android 10-13 and
     * Fire OS are UNMEASURED. On those, a Home-only device now declines a start it might have made - the safe
     * direction (a stale-but-alive tablet beats exit(0) with no route back). Every caller that declines must log
     * [describe], so a Home-only device shows `homeApp=true` in its DROP line; those lines are the field evidence for
     * re-adding Home on the platforms that honour it. [isHomeApp] stays as REPORTED data (PermissionsCatalog) only.
     *
     * This replaces `isExempt` (overlay OR Home), which read as "is permitted" while encoding the unmeasured premise.
     *
     * ⚠️ Not a guarantee in the TRUE direction either: an OEM, device policy or battery restriction can still refuse.
     */
    fun mayLaunchFromBackground(context: Context): Boolean = canDrawOverlays(context)

    /** For a log line: both inputs, so a reader never has to guess which one was missing. */
    fun describe(context: Context): String =
        "displayOverOtherApps=${canDrawOverlays(context)} homeApp=${isHomeApp(context)}"
}
