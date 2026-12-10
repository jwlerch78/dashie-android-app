package com.dashieapp.Dashie.halite.widgets

import android.util.Log

/**
 * Who the web shell says is using the device *right now* — the signal native menus
 * gate on when a tablet is configured as a kid tablet.
 *
 * ## Why this is a push and not a preference
 *
 * The kid-tablet configuration lives in exactly two web-owned values
 * (`display.kidsMode` and `display.kidsModeSelection`) with exactly one writer,
 * `setDeviceMode()` in `js/utils/device-mode.js`. Giving Kotlin its own copy — prefs
 * plus `native:` map entries — would make a second writer for a value whose boot-path
 * read must have one source of truth, and would silently invalidate two DUMP_EXEMPT
 * gate rows and a contract row that pass today. So the native side is a *surface*: JS
 * asserts the role, Kotlin holds it in memory for the life of the process and gates
 * its own menus on it. Nothing here is persisted, and nothing here writes back.
 *
 * This is the same shape as [NativeWidgetVisibilityGate] and its `setUiMode` — JS
 * asserts a state, Kotlin gates its surfaces on it — deliberately, so there is one
 * pattern for "the web shell tells the native shell what it is showing" rather than two.
 *
 * ## Why UNKNOWN is not KID
 *
 * The role is only ever [Role.KID] when JS has positively said so. An unreported role,
 * an unrecognised string, or an old webapp that has never heard of `setShellRole` all
 * leave this at [Role.UNKNOWN], which reads as "not a kid" everywhere. That direction
 * is chosen on purpose and matches the web nav-guard's own asymmetry: letting a kid
 * reach Settings is the defect this exists to prevent, but a native menu that empties
 * itself because it could not judge the role would break the product for every adult
 * on every device — including every user whose webapp predates the JS caller. A
 * fail-closed default here would ship exactly that.
 *
 * ## Across a WebView recreation
 *
 * This gate lives on the component registry, not on the bridge, so the role SURVIVES the
 * nightly WebView recreation while JS re-asserts it on the next bootstrap. That is
 * deliberate in both directions: a kid tablet stays restricted across the recreation
 * rather than briefly re-exposing Settings, and a device with a grown-up acting keeps the
 * adult menu rather than blanking until JS speaks.
 *
 * ⚠️ **Amended 2026-09-05 (row 173): surviving a WebView recreation is not the same as surviving
 * a SIGN-OUT, and the role no longer does the latter** — see [noteUiMode]. A recreation is the
 * same session continuing; a sign-out ends the session the role described. The wiring that attaches
 * `onShellRoleChanged` sits in `SensorComponentWiring.wireNativeWidgetCallbacks`, which
 * `HaliteComponentWiring.wireAll()` re-runs on recreation — checked against the criterion
 * from the 2026-09-02 frozen-counts sweep (a per-bridge assignment made once at startup
 * and never re-reached is the defect class; this is not one).
 *
 * Cross-boundary contract: the role STRINGS are shared with
 * `js/modules/MobileDashboard/ui/menu-items.js` (see `.reference/JS_KOTLIN_CONTRACTS.md`).
 */
class ShellRoleGate {

    /** Mirrors the web shell's `userRole`. */
    enum class Role {
        OWNER,
        PARENT,
        FAMILY_MEMBER,

        /** A kid-tablet profile: kids mode is on AND a non-parent profile is active. */
        KID,

        /** Never reported, or reported as something this build does not know. */
        UNKNOWN
    }

    private var role: Role = Role.UNKNOWN

    /**
     * The last UI mode the web shell reported, or null if it has never said. Held ONLY to make
     * the two markers below possible — nothing gates on it, and it must never become a second
     * opinion about the role.
     */
    private var lastUiMode: String? = null

    /** Fired on an actual transition so menus can re-render. */
    var onRoleChanged: ((Role) -> Unit)? = null

    fun setRole(newRole: Role) {
        if (role == newRole) return
        val previous = role
        role = newRole
        Log.i(TAG, "shell role $previous -> $newRole")
        // Marker 1 (standing rule 2). A role asserted while the shell says it is on the
        // login/welcome screen is an anomaly: `setShellRole` is called from the MOBILE shell's
        // renderer, which a signed-out device does not construct. It is not an error and nothing
        // is refused — the web owns this value and fail-open is deliberate (see the header) — but
        // it is worth one loud line, because nothing native ever clears a role and this one then
        // survives until JS says otherwise.
        if (newRole != Role.UNKNOWN && lastUiMode == UI_MODE_OFF) {
            Log.w(TAG, "$MARKER role $newRole asserted while the shell reports SIGNED OUT " +
                "(uiMode=$lastUiMode) — held anyway; nothing native clears a role")
        }
        onRoleChanged?.invoke(newRole)
    }

    /**
     * The web shell's UI mode, forwarded here purely so the markers can fire. Takes the RAW
     * string the bridge received rather than the other gate's enum, so this class stays a pure
     * in-memory holder with no dependency to mock.
     *
     * 🔴 Marker 2, and now the BELT, exist because of a real device session (row 173, 2026-09-05):
     * after a sign-out and a switch to another account, kid restrictions persisted into the NEXT
     * user's session on a Fire tablet. Y's device read established the mechanism, and it exonerates
     * this class: `setShellRole` has exactly ONE caller — the mobile-dashboard renderer's
     * constructor — so a process that booted signed in as a kid-shell user pushed `kid`, and the
     * switch to another account happened **in the same process** on a shell that never constructs
     * that renderer and therefore pushed nothing. Kotlin kept exactly what it was told, which is
     * the documented contract.
     *
     * So the belt below invalidates the role on sign-out, and its claim is narrow on purpose:
     * **sign-out invalidates any role we were told.** It is NOT the fix — a role re-asserted after
     * a new sign-in is indistinguishable from a legitimate one, and only the web can tell them
     * apart. Y owns the fix (push on every shell construction, plus an explicit reset).
     *
     * ⚠️ **What this does NOT catch, stated so nobody reads the belt as a guard:** in row 173 the
     * stale role survived a switch that never passed through a signed-out state at all. Marker 1
     * is silent for that, and so is the belt. What this pair gives is evidence at the transition
     * and a narrower window — not detection of the re-push.
     */
    fun noteUiMode(rawMode: String?) {
        val normalized = rawMode?.lowercase()
        if (normalized == lastUiMode) return
        val previous = lastUiMode
        lastUiMode = normalized
        if (normalized == UI_MODE_OFF && role != Role.UNKNOWN) {
            Log.w(TAG, "$MARKER shell signed out (uiMode $previous -> $normalized) while role is " +
                "$role — INVALIDATING it (row 173 belt). The role we were told belonged to the " +
                "session that just ended; the next shell push decides the new one.")
            // 🔴 THE BELT, and its framing is the whole of what it claims: SIGN-OUT INVALIDATES
            // ANY ROLE WE WERE TOLD. ⚠️ 2026-10-06: false as written for the NATIVE sign-out
            // (ACTION_DASHIE_SIGN_OUT) — it reloads the kiosk shell and Kotlin moves the gate itself,
            // so no JS 'off' arrives and this never runs; the kid role survived into the signed-out
            // kiosk shell (row 173's defect, live bypass). That path now resets the role directly in
            // SignOutUiReset.resetKidState. This belt still covers JS-driven sign-outs. It is not the fix for row 173 and must not be described as
            // one — a role re-asserted after a NEW sign-in is indistinguishable from a
            // legitimate one, and only the web can tell them apart (Y owns that half: push on
            // every shell construction, plus an explicit reset).
            //
            // Reset TOWARDS Role.UNKNOWN specifically, never towards a guess: UNKNOWN reads as
            // "not a kid" everywhere, so the belt can only ever un-restrict. A belt that could
            // restrict would be a native opinion about who is acting, which is exactly what the
            // header says this class must not have.
            //
            // Via setRole so the listener fires and native menus re-render — otherwise the state
            // would be corrected while the surface stayed restricted until the next push.
            setRole(Role.UNKNOWN)
        }
    }

    fun getRole(): Role = role

    /**
     * True only when the web shell positively reported a kid profile. Native menus
     * restrict themselves on THIS, never on the absence of information.
     */
    fun isKid(): Boolean = role == Role.KID

    companion object {
        private const val TAG = "ShellRoleGate"

        /** The grep-able marker both role/auth warnings carry (standing rule 2). */
        const val MARKER = "ROLEAUTH:"

        /** The raw UI-mode string that means login/welcome — see NativeWidgetVisibilityGate. */
        private const val UI_MODE_OFF = "off"

        /**
         * Parse the wire string. Anything unrecognised is [Role.UNKNOWN] and says so
         * loudly — a role string that quietly parses to a wrong value is how a native
         * menu ends up gated on nothing (standing rule 2: no silent drops).
         */
        fun parseRole(raw: String): Role = when (raw) {
            "owner" -> Role.OWNER
            "parent" -> Role.PARENT
            "family-member" -> Role.FAMILY_MEMBER
            "kid" -> Role.KID
            else -> {
                Log.w(TAG, "DROP: unrecognised shell role '$raw' — treating as UNKNOWN (not kid)")
                Role.UNKNOWN
            }
        }
    }
}
