package com.dashieapp.Dashie.halite.preferences.scope

/**
 * What sign-out does to every piece of stored state: the vocabulary of the sign-out manifest.
 *
 * John, 2026-09-16: *"sign-out shouldn't actually clear everything… It really should only clear
 * dashie account specific things."* So every SharedPreferences key, pref file and on-disk store the
 * app writes is DECLARED here as one of three things, and [SignOutSweeper] does exactly what the
 * declaration says. The per-key decisions (and John's 12 answers) are in dashieapp_staging
 * `.reference/threads/SO-settings-scope-review.md`.
 *
 * 🔴 The declaration is enforced by a BUILD GATE (`npm run lint:signout-scope`,
 * `scripts/check-signout-scope.mjs`): a pref file, key or on-disk store the code touches that has no
 * declaration fails the APK build. At runtime an undeclared key in a declared file is CLEARED and
 * logged `SIGNOUT_UNDECLARED:`. The gate keeps that branch unreachable in shipped builds, and the
 * gate matches this file's call shapes (`wholeFile(`, `keyed(`, `clear(`, `keep(`, `reset(`,
 * `clearPrefix(`, `keepPrefix(`, `directory(`) by name, so keep the manifest in that form.
 */
enum class SignOutRule { CLEAR, KEEP }

/**
 * **Who owns this value** — a different axis from [SignOutRule], which says what sign-out does to it.
 *
 * The two are independent, and the proof is a pair inside one scope: `zip_code` and
 * `temperature_unit` are both HOUSEHOLD, yet the first is CLEAR and the second KEEP. A zip code
 * identifies the household that left; "°F on a 12-hour clock" is how this panel should render for
 * whoever arrives. So neither field may be derived from the other.
 *
 * Two consumers read this and cannot read prose: the web console's device-settings renderer (it
 * shows [DEVICE] and [HOUSEHOLD] rows and never [LOCAL] ones), and the sign-out sweep. The decision
 * itself is older than both — `.reference/build-plans/20251201_SETTINGS_DEVICE_SPECIFIC_PLAN.md`
 * settled it with a per-setting `Scope` column, as a table in a document. This promotes it to data.
 *
 * Plan: `.reference/build-plans/20260917_CONSOLE_SCHEMA_ALIGNMENT.md` (P0).
 */
enum class SettingScope {
    /** This screen's own value, synced to `user_devices` so the console can read and set it. */
    DEVICE,

    /** One value for the whole household, in `user_settings`. */
    HOUSEHOLD,

    /** Never leaves this device — machine state, caches, one-shot flags, credentials held off the wire. */
    LOCAL,
}

/**
 * The finite, named set of "reset to a no-account value" actions (O -27, 2026-09-17: named, no inline
 * lambdas, each unit-tested on both branches). Used where removing a key would leave the device in a
 * wrong state rather than a default one. Implementations: [SignOutResets].
 */
enum class SignOutReset {
    /** Cloud STT/TTS/AI/control method → the HA Voice Assist floor (VoicePresetSeeder.revertOffCloud). */
    REVERT_VOICE_OFF_CLOUD,
    /** Widgets / single panel → the default layout; a panel set to kiosk stays kiosk (John, Q5). */
    RESET_LAYOUT_UNLESS_KIOSK,
    /** A photo source that is the Dashie account or its Google login → none; house sources stay (John, Q6). */
    CLEAR_PHOTO_SOURCE_IF_ACCOUNT,
}

/** Where an on-disk store lives. */
enum class StoreRoot { FILES, CACHE, EXTERNAL_FILES }

sealed class StoreDecl {
    abstract val name: String

    /** Every key in the file shares one rule. */
    data class WholeFile(override val name: String, val rule: SignOutRule) : StoreDecl()

    /** A file whose keys differ. Undeclared keys found at runtime are cleared and logged. */
    data class KeyedFile(
        override val name: String,
        val rules: Map<String, SignOutRule>,
        val resets: Map<String, SignOutReset>,
        val prefixRules: List<Pair<String, SignOutRule>>,
        /** Who owns each key — see [SettingScope]. Empty for keys still declared in the un-scoped form. */
        val scopes: Map<String, SettingScope> = emptyMap(),
    ) : StoreDecl() {
        fun ruleFor(key: String): SignOutRule? =
            rules[key] ?: prefixRules.firstOrNull { key.startsWith(it.first) }?.second
    }

    /** A directory under filesDir / cacheDir. */
    data class Directory(val root: StoreRoot, val path: String, val rule: SignOutRule) : StoreDecl() {
        override val name: String get() = "${root.name.lowercase()}/$path"
    }
}

// ── Manifest DSL: plain calls so the build gate can read them without running Kotlin ──

fun wholeFile(name: String, rule: SignOutRule) = StoreDecl.WholeFile(name, rule)

fun directory(root: StoreRoot, path: String, rule: SignOutRule) = StoreDecl.Directory(root, path, rule)

class KeyedFileBuilder internal constructor(private val name: String) {
    private val rules = linkedMapOf<String, SignOutRule>()
    private val resets = linkedMapOf<String, SignOutReset>()
    private val prefixes = mutableListOf<Pair<String, SignOutRule>>()
    private val scopes = linkedMapOf<String, SettingScope>()

    // ── Scoped forms: every key declares BOTH what sign-out does to it and who owns it ──
    // ⚠️ `SettingScope` comes FIRST on clear/keep and SECOND on reset, so that the build gate's
    // existing regexes keep reading the quoted keys unchanged — `clear|keep` capture `([^)]*)`,
    // and `reset` requires `SignOutReset.` immediately after `reset(`. Do not reorder.
    fun clear(scope: SettingScope, vararg keys: String) = keys.forEach { put(it, SignOutRule.CLEAR, scope) }
    fun keep(scope: SettingScope, vararg keys: String) = keys.forEach { put(it, SignOutRule.KEEP, scope) }
    fun reset(fn: SignOutReset, scope: SettingScope, vararg keys: String) = keys.forEach {
        require(it !in rules && it !in resets) { "sign-out manifest: '$it' declared twice in $name" }
        resets[it] = fn
        scopes[it] = scope
    }

    // ── Un-scoped forms: DECLARE-phase only ──
    // 🔴 These are deleted in the ENFORCE commit, which makes the Kotlin compiler the gate: a key
    // added without a scope stops compiling, rather than needing a regex to notice it is missing.
    // Until then they remain so prefixes and any un-migrated call keep building.
    fun clear(vararg keys: String) = keys.forEach { put(it, SignOutRule.CLEAR) }
    fun keep(vararg keys: String) = keys.forEach { put(it, SignOutRule.KEEP) }
    fun reset(fn: SignOutReset, vararg keys: String) = keys.forEach {
        require(it !in rules && it !in resets) { "sign-out manifest: '$it' declared twice in $name" }
        resets[it] = fn
    }

    fun clearPrefix(prefix: String) { prefixes += prefix to SignOutRule.CLEAR }
    fun keepPrefix(prefix: String) { prefixes += prefix to SignOutRule.KEEP }

    private fun put(key: String, rule: SignOutRule, scope: SettingScope? = null) {
        require(key !in rules && key !in resets) { "sign-out manifest: '$key' declared twice in $name" }
        rules[key] = rule
        if (scope != null) scopes[key] = scope
    }

    internal fun build() =
        StoreDecl.KeyedFile(name, rules.toMap(), resets.toMap(), prefixes.toList(), scopes.toMap())
}

fun keyed(name: String, block: KeyedFileBuilder.() -> Unit): StoreDecl.KeyedFile =
    KeyedFileBuilder(name).apply(block).build()
