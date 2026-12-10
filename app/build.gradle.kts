plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.play.publisher)
    kotlin("plugin.serialization") version "2.2.0"
}

// File-size budget gate — fails the build when a Kotlin file outgrows its budget.
// Grandfathered files: file-size-baseline.txt. Details in file-size-gate.gradle.
apply(from = "file-size-gate.gradle")

/**
 * 🔴 BUILD STAMP — the machine-readable identity of this APK.
 *
 * Required by the 2026-08-02 versioning policy, which is what created the gap: versionName is
 * now a hand-assigned letter suffix and versionCode is frozen until a store release, so
 * **neither field discriminates two builds any more.** T hit this in the field — a Mio and a
 * Samsung both reporting `1.0.16-staging` / code 176, installed ten hours apart, one of them
 * predating the whole lease wiring. Nothing on the device could tell them apart.
 *
 * Letter suffixes stay John's human-facing label; this is the discriminator. Same shape the
 * kiosk and brain bundles already use (`builtFrom` + SHA).
 *
 * Fails SOFT to "unknown": a build from a tarball with no git, or a git that errors, must not
 * break the build over a diagnostic string.
 */
fun gitStamp(): String = try {
    val sha = providers.exec {
        commandLine("git", "rev-parse", "--short=9", "HEAD")
    }.standardOutput.asText.get().trim()
    val dirty = providers.exec {
        commandLine("git", "status", "--porcelain")
    }.standardOutput.asText.get().trim().isNotEmpty()
    if (sha.isEmpty()) "unknown" else if (dirty) "$sha-dirty" else sha
} catch (e: Exception) {
    "unknown"
}

val buildGitSha: String = gitStamp()

// 🔑 THE DASHIE KIDS VERSION LINE (O ruling 11-21): its own counter, allocated by O, applied by the two dashieKids*
// flavor blocks. defaultConfig's versionCode/versionName is the FAMILY line. Ledger: the 456-508 Kids entries next to
// defaultConfig. 508 / 1.0.1f = KS's vc508 (Kids PIN at sign-in), the Kids line's value at the merge.
val KIDS_VERSION_CODE = 508
val KIDS_VERSION_NAME = "1.0.1f"

android {
    namespace = "com.dashieapp.Dashie"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dashieapp.Dashie"
        // Lowered to API 23 (Android 6) for older device support
        // Note: This is experimental - some features may not work on Android 6 devices
        // CameraX requires API 23 minimum, Notification channels fallback for API <26
        minSdk = 23
        targetSdk = 36
        // 🔴 VERSIONING POLICY (John, 2026-08-02): branches do NOT climb the version.
        // versionName on a non-release branch = the last SHIPPED release plus a letter
        // (1.0.16B, 1.0.16C, …) — human-readable, and it cannot race the release line upward.
        // versionCode is RESERVED for store releases and is assigned at /publish time as
        // last-shipped + 1; a sideload installs over any code via `adb install -r`, and the only
        // collision that ever mattered is a store upload, which only the release line does.
        //
        // ⚠️ AMENDED 2026-08-04 (John, the 1.1.0 wake charter) — the lines below no longer
        // follow the letter-suffix rule, and that is deliberate rather than a violation.
        // OPENING a release line is the one act the policy reserves to John, and he opened
        // 1.1.0 (the voice line — see memory `release_lines_v1`, and .reference/release-state
        // .json, whose last SHIPPED entry is 1.0.16 / code 176). So 177 IS "last-shipped + 1",
        // the policy's own formula, applied at the moment the policy says to apply it.
        //
        // The letter-suffix rule is untouched and still governs ordinary branch work: it is
        // what you do BETWEEN release lines, not instead of one.
        //
        // 📌 This comment used to end "So this stays at the last shipped code (176) rather
        // than claiming 177." It was true when written and the bump made it false. Rewritten
        // with the bump, in the same change, because a policy note that outlives its own
        // condition is the exact defect class the brand-gen provenance leg exists to catch —
        // and prose has no gate.
        // ⚠️ RE-AMENDED 2026-08-18 (John's recut word, executed by O): 1.0.17 un-shelved and
        // took 177 (release/v1.0.17, A s168 cont.10), so last-shipped becomes 177 and the
        // 1.1.0 line takes 178 — the same last-shipped + 1 formula, re-applied. The 1.1.0
        // freeze tag advances from prod-voice-mvp-apk-9b4ce64a to the commit carrying this bump.
        // ⚠️ RE-AMENDED 2026-08-22 (John's re-cut word, executed by O): four artifacts came to
        // share vc178 across the 1.1.0 iteration (T s43 cont.24's version-identity flag), so the
        // 0ffb0d43 re-cut takes 179 — 178 is spent, exactly as 177 was. versionName stays 1.1.0
        // (John: "keep version name"; the line has never shipped to a store, so the name holds
        // and the code disambiguates). The freeze tag advances to the commit carrying this bump.
        // ⚠️ RE-AMENDED 2026-08-23 (the vc180 advance, executed by O per the accepted release
        // train): vc179 re-collided across two artifacts (T s43 cont.33), and this advance
        // carries A's cont.5–8 batch (TTS-window barge-in bar 70% — John's product ruling —
        // suppressed-fire + echo-deafness + AEC-engagement instrumentation, wake-tail decoder
        // fix, provenance per-bundle stamps, AiModelChangeGuard WARN fix). Same formula:
        // 179 is spent, this build takes 180; versionName holds 1.1.0. The freeze tag advances
        // to the commit carrying this bump.
        // ⚠️ RE-AMENDED 2026-08-23 (the vc181 advance, executed by A per John's ship ruling —
        // "Keep at 1.1.0. We're still pre any 1.1 releases."): the wake-word RE-ARM RACE fix
        // folds INTO the 1.1.0 line rather than waiting for a 1.1.1 that does not exist yet,
        // so the vc180 lock dissolves into a pin ADVANCE, not a reopen. 180 is spent; this
        // build takes 181; versionName holds 1.1.0 for the same reason as every advance above
        // (the line has never shipped to a store, so the name holds and the code disambiguates).
        //
        // What this advance carries, all Thread A, and NOTHING from another thread rides along
        // (verified: `git log d121e05d..HEAD` is six commits, all mine):
        //   22cb40d3  WeatherTemplate.kt answers "tomorrow"/"precip_timing" (the third twin)
        //   b47d596a  tail-skip KDoc correction — the net-skip arithmetic (0ms/180ms)
        //   710d72bf  …and its amendment, withdrawing "IS FALSIFIED" after T retracted cont.39
        //   76c10ace  RE-ARM RACE fix: MWW back-fills the history it missed; every discard loud
        //   8105a76e  9 device-free vectors + a negative control over the back-fill arithmetic
        //   986fb796  reach matched to EI's window; re-arm settle bar dropped (device-verified)
        //
        // 📌 The cold-start settle window stays ~3 s, DOCUMENTED AND DELIBERATELY NOT RETUNED
        // (John: "Not worried about cold start on app boot"). It is a separate call from this
        // fix, and MicroWakeWordDetector.COLD_START_MIN_INFERENCES records why.
        //
        // The freeze tag advances to the commit carrying this bump.
        // ⚠️ RE-AMENDED 2026-08-23 (the vc182 advance, executed by A): carries the moonshine-base
        // .onnx re-export John ruled INTO 1.1.0 (download 111 MB -> 48 MB, on-disk 141 -> 64),
        // the overlay-dismiss race fix, and the closure of the AND-gate-during-playback question.
        // 181 is spent; this build takes 182; versionName holds 1.1.0.
        //
        // 🔴 THIS PIN HAS AN EXTERNAL PRECONDITION THE OTHERS DID NOT: the model archive must be
        // live at SttModelRegistry's DASHIE_MODELS path before the download leg can pass. As of
        // this commit the bucket returns HTTP 400 (does not exist). The failure is loud and safe
        // — ModelInstaller fails CLOSED on a bad response — but a device pass run before the
        // upload will red on the model leg for a reason that is not in this code. Probe first:
        //   curl -sI <DASHIE_MODELS>/moonshine-base-en-onnx-2026-08-23.tar.bz2   # expect 200
        //
        // Everything else in this pin is testable now: the three commits below are code-only.
        //   b78a3bf3  AND-gate-during-playback closed NEGATIVE on T cont.8 (comment-only)
        //   e2cacf8e  overlay-dismiss race — the orange bar no longer vanishes mid-sentence
        //   e621083b  .onnx re-export: per-family members, sweep for superseded installs,
        //             narrowed edition-independence gate, new build/runtime parity gate
        //
        // ⚠️ RE-AMENDED 2026-08-23 (the vc184 advance, executed by A): 183 is spent; this build
        // takes 184; versionName holds 1.1.0.
        //
        // 🟢 THE RE-ARM RACE IS CLOSED, and this is the first pin in the sequence that says so on
        // evidence rather than on machinery. Full-placement sweep, John's acceptance:
        //     LEAD-IN (his scenario)   5/5 WOKE   — T s44 cont.14 measured 0/5 on vc182
        //     ≥0.5 s ladder            4/4 WOKE   — no regression
        //     COLD START               WOKE, and verifiably did not back-fill
        //
        // The fix is "prime long, honour short": the back-fill's job is to make microWakeWord
        // arrive WARM after a re-arm, not to reach far into the past. A wide honoured reach only
        // exposed unsettled frames as ghosts — and those ghosts burned MWW's 1.5 s cooldown, which
        // is what blocked the real wake 800 ms later. See MicroWakeWordRearmPolicy for the
        // measurement that shows the "detection" and the wake were different sounds.
        //
        // Carries, since 63cd7ea7:
        //   8bcd0e8e  EI scoring serialised — scoreWindowEndingAt raced the live loop's scratch
        //             buffers (MfeFeatureExtractor + TFLite Interpreter are not thread-safe)
        //   a1785e55  the re-arm fix + the which-audio-was-compared diagnostic that found it
        // ⚠️ ADVANCED 2026-08-26 (vc191, executed by A): 190 is spent; this build takes 191;
        // versionName holds 1.1.0.
        //
        // 🔀 THE HA-ASSIST / CASCADE REPLY-LANE UNIFICATION (row 73). The HA-Assist reply now
        // goes through the SAME TTS router as the cascade, so `voice.ttsProvider` is honoured on
        // both lanes — the Piper defect John found by ear, where 0 attempts + 0 warnings were the
        // signature of a setting never consulted rather than one failing over. This is the
        // unification, not the patch: the cascade had grown a ROUTER while HA-Assist called a
        // LEAF, so every capability added to the router was inherited by one lane and silently
        // missed by the other, and the gap widened by itself.
        //
        // Carries:
        //   · asymmetry 2 — `VoiceStageTiming.reportTts` now fires on the HA-Assist lane (its
        //     TTS latency was invisible to every benchmark), and on the DEVICE branch of both
        //   · asymmetry 3 — the WS-D.1 degraded override, WITHOUT which routing this lane would
        //     have opened a billing hole: the override's owner (DegradedVoiceMode, coordinator-
        //     scoped) does not exist on HA-Assist, so the lane would have had none at all
        //   · the `isCommand` tone gate hoisted ABOVE the engine branch
        //   · #64 — the per-turn line now names the resolved ENGINE (`device:tts.piper`), not
        //     just the stage, which is what makes any of this checkable from a log
        // ⚠️ ADVANCED 2026-08-28 (vc193, executed by A): 191 was this branch's last pin and
        // **192 IS SPENT** — 1.1.0 shipped to Play/sideload/Amazon as vc192 (JOHN-DECISIONS,
        // 2026-08-27 late night), cut from the release line rather than here, which is why this
        // file still read 191. So this build takes 193, not 192. versionName holds 1.1.0.
        //
        // 🚢 THE FIRST POST-FLIP PIN, and it carries SIX units rather than one — deliberately.
        // Two are sweep-class, so a pin per unit would have cost six acceptance rounds and six
        // audio windows of John's time for changes that share one lane:
        //   · DeviceTtsSpeaker extraction        — HaliteVoiceController 1977 → 1884 (need 63)
        //   · capability sync accessor           — DashieNative.getVoiceCapabilities(), B's blocker
        //   · #43 + #56 (WakeRestartScheduler)   — 🔊 WAKE-PATH: start() is destructive, not
        //                                           idempotent; one owner for four restart sites
        //   · watchdog collapse (StateWatchdog)  — three copies → one; HaVoiceService 1127 → 1062
        //   · row 76 (SilentTurnEarlyClose)      — 🔊 LISTENING-PATH: false-wake dead air 10.1s → ~4s
        //   · row 81 (BuiltInAgentFallback)      — announced fallback to HA's built-in agent
        //
        // Acceptance is T's, and splits by noise: the SILENT legs (barge-headless, settings-in-force,
        // linger-75 idle-arm) can run the moment T has the artifact; the AUDIBLE legs (full-placement
        // sweep, gap/during-tts) need John's audio window. Do not block the silent half on it.
        // ⚠️ ADVANCED 2026-08-28 (vc194, executed by A): 193 is spent. Same six units, plus the
        // fix for the ONE regression T found in them — vc193 was HELD, not shipped.
        //
        // 🔴 THE REGRESSION, and it was worse than the problem it came from: row 76's early close
        // ended a turn while the STT provider's session was still LIVE. That teardown callback is
        // asynchronous, so it landed after the NEXT turn's onSessionStarted had set listening=true
        // — and then called stopCapture() on a turn that was genuinely listening. The pump died,
        // the early-close check became a no-op, and nothing remained to deliver a transcript the
        // decoder had already produced correctly. The user waited out the 20 s watchdog and got
        // silence. T: 5/5 deterministic against a 6/6 control; the discriminator was that every
        // failure had `STT session ended` BEFORE its `STT session started`.
        // ⚠️ Trigger = a FALSE WAKE, i.e. exactly the event row 76 exists to make less annoying,
        // so it cost 4 s of dead air AND the user's next real command. Held on T's word, rightly.
        //
        // Fixed in two layers, cause then class:
        //   · the early close now tears down the PROVIDER session too — it was the only end-path
        //     that ended a turn from outside without doing so (every other is provider-initiated
        //     or already cancels);
        //   · TurnGuard stamps every callback with its turn and no-ops the stale ones. Cancelling
        //     at turn start narrows the window but cannot close it — cancelling a session does not
        //     un-queue callbacks already in flight. Only identity does.
        //
        // 🔢 ALLOCATION 2026-08-29 (A, answering N via O) — READ THIS BEFORE STAMPING A NEW PIN.
        // **vc195 is ALLOCATED to N's Amazon 1.1.0 resubmission** and is NOT built from this
        // branch: N's artifact is `release/1.1.0-vc192` + its four compliance cherry-picks +
        // A's `efc1b9d4` (the publish-amazon-submit.sh self-locate). Deliberately not cut from
        // feature-voice — N caught that doing so would ship ~25 commits / ~3423 lines of this
        // branch's UNVALIDATED in-flight work to a channel that has already rejected three times.
        // ⇒ **The next pin stamped on THIS branch takes 196, not 195.**
        //
        // 📌 Why this note exists here and not only in a status file: the next stamper reads
        // `versionCode = 194` and computes "next = 195". That is precisely the same-code /
        // different-content collision the whole amendment chain above exists to prevent, and a
        // decision recorded three files away does not reach the moment of the edit. Same reason
        // as need 87 — a caller reads the method, not a note elsewhere.
        // ✅ Verified free at allocation time: a sweep of every local + origin ref found 195 on
        // NONE of them (194 here, 192 on release/1.1.0-vc192 + release/v1.1, 191 on
        // feature-amazon-iap, ≤178 below). ⚠️ 193 is SPENT, not free — vc193 was declared, built
        // and installed before T stopped it, so no ref carries it and it must never be reissued.
        // A ref sweep alone would have wrongly offered it.
        // ⚠️ RE-AMENDED 2026-09-03 (the vc198 pin, executed by A s183 on O's word after John's
        // device verification): the note above computes "next = 196" and that is now WRONG —
        // 196 AND 197 were both spent while this branch sat at 194. Verified free by a ref sweep
        // at stamp time (every local + origin ref): 197 on the Amazon line (three artifacts —
        // N's held build, O's payment-dead build, N's fixed 6f3669c3…, all on
        // feature/amazon-iap*/release/1.1.0-amazon), 196 on pin/vc196-debbie-spotfix, 194 here,
        // ≤192 below. 198 appears on NOTHING. ⚠️ 199 is ALLOCATED to N's Amazon submission at
        // John's word — do not take it here.
        //
        // What this pin carries:
        //   2911dc61  Control Center chrome reachable by remote again (the D-pad fix)
        //             — DEVICE-VERIFIED by John on the Guest Office Fire TV (AFTMM .41) with a
        //               real remote, 2026-09-03 ~18:50, via N's amazon build 6f3669c3… which
        //               cherry-picked it as 63261235.
        //   394677a6  frozen-counts sweep — UNIT-TESTED ONLY, no device proof. Said plainly here
        //             because a pin that reads as uniformly "verified" is how an unproven half
        //             gets treated as proven.
        //   2da64635  the resume-time permission-request loop on the signed-out sign-in screen
        //   ca3f2cce  + its launcher-level request record
        //             — both reproduced RED and verified GREEN on the field Fire tablet
        //               (GN43T4035025014Q): 16 prompt launches + 14 stacked dialogs per 10 s
        //               before, 0 after.
        //   6625f257  kiosk overlay bundles synced (they were 9 days behind their source)
        //   5a700fb9  O's Amazon public verification key in assets
        // ⚠️ RE-AMENDED 2026-09-04 (the vc200 STAGING PIN — the Goal 6A alpha build, John's
        // word: "have A cut a fresh staging pin and install on the fire tablet for staging").
        // 199 is N's Amazon submission candidate, so this line takes 200.
        //
        // 🔴 READ THIS BEFORE SWEEPING FOR A FREE CODE. The obvious sweep —
        //     git show <ref>:app/build.gradle.kts | grep -oE 'versionCode = [0-9]+' | head -1
        // reads the COMMENT block above (it quotes older values verbatim) and reports a stale
        // number. Measured today: it said feature-voice was 194 when the branch was 198, i.e.
        // it would have offered a SPENT code as free. Use scripts/version-code-sweep.sh, which
        // anchors on the assignment's leading indentation, and run it WITH a positive control
        // (a ref whose code you already know). The control is what caught this, not the output
        // looking wrong.
        // ✅ Verified free at stamp time by that script: 200 on NO local or origin ref
        // (199 feature/amazon-iap-1.1.0 · 198 feature-voice · 197 the amazon line · 196
        // pin/vc196-debbie-spotfix · ≤192 below), positive control passing on two refs.
        //
        // What this pin carries beyond vc198: the kid-tablet native gating (7e6a7f32,
        // 70bf08c9, 6282ad8e — the POINT of this build), the sign-out widget-gate fix
        // (03cdaaeb) and the resume re-assert guard (staging 1e6d4fe67 + its kiosk bundle),
        // both of which are ⚠️ STRUCTURAL, CAUSE UNPROVEN for the .41 logout-widgets report.
        // ⚠️ RE-AMENDED 2026-09-04 (the vc202 STAGING PIN — cut on O's word after batch 8 went
        // live, for John's kid-tablet wizard pass on the Fire tablet's STAGING slot).
        // 201 is SPENT THREE TIMES on N's Amazon line (feature/amazon-iap-1.1.0): the crash-fix
        // candidate `edb1183cad755571…` (dex GIT_SHA 4909e68ad) installed on the Guest Office
        // Fire TV .41, `22d5dfd7d2add178…` installed on the Fire tablet's AMAZON slot, and
        // `c804e748…db1b13` (dex GIT_SHA daa0f8649). Three artifacts, one code — so this line
        // takes 202, and 201 must never be reissued.
        // ✅ Verified free at stamp time by scripts/version-code-sweep.sh WITH its positive
        // control (feature-voice had to read 200, the code I stamped for the vc200 pin, and it
        // did): 202 appears on NO local or origin ref (201 feature/amazon-iap-1.1.0 · 200 here ·
        // 197 the amazon line · 196 pin/vc196-debbie-spotfix · ≤192 below).
        // 📌 Read the spent map above as well as the sweep: codes are consumed by DECLARATION,
        // not by a branch pointer, so a ref sweep alone would offer 193 and 199 as free.
        //
        // What this pin carries beyond vc200 — enumerated from the branch, not from the routing:
        //   b830e8fe  need 139 — the 17 silent drops on the native Settings screens are loud.
        //             Behaviour unchanged; one shared resolver. UNIT-TESTED ONLY, no device proof.
        //   d808d038  need 120 — frozen-counts site 4 (the music profile family list). The chain
        //             onto onFamilyMembersLoaded is REMOVED, not re-applied. UNIT-TESTED ONLY.
        //   8aaff068  row 145 — the native "This device" (kid tablet) row: Kotlin surface,
        //   901f4b76  JS writer. ⚠️ The row has NEVER been seen PRESENT on a device — the rig
        //   cdae5229  proof covered only the degradation path. That is what John's pass tests.
        //   474862a1  the KIDGATE marker reported a number that invited the wrong conclusion.
        //
        // ⚠️ NOT in this pin, though the routing said it was: N's row-151 Amazon strips. They are
        // on feature/amazon-iap-1.1.0 (daa0f864, f6b4d2c4, 3f5399aa, 297b2c00) and belong there;
        // O corrected the enumeration rather than cherry-picking them into a staging artifact.
        // ⚠️ Row 140's fixes: only the KOTLIN half (03cdaaeb, already in vc200) is in any APK.
        // Its JS half (1e6d4fe67 + 491fbc096) ships by WEB DEPLOY — batch 8 carries it — so
        // "vc202 carries row 140" is true only of the Kotlin half, and both halves remain
        // labelled STRUCTURAL, CAUSE UNPROVEN for the .41 logout-widgets report.
        // ✅ Kiosk bundles: NOT rebuilt, and that is a measurement, not an omission — `node
        // build.js` wrote 0 of 3 ("Unchanged"), the working tree stayed clean, and all four
        // synced APK assets hash-match the repo's dist. Row 153 needs no bundle change.
        //
        // ── vc204, cut 2026-09-05 (A s185) for John's 1.1.1 verification on the Fire tablet ──
        //
        // 🔴 204, NOT 203, and the reason is the trap this comment block already documents twice:
        // codes are consumed by DECLARATION, not by a branch pointer. `scripts/version-code-sweep.sh`
        // reports 202 as the highest ref (this branch) and 201 for the Amazon line, so a naive
        // max+1 gives 203 — but 203 is RESERVED on `feature/amazon-iap-1.1.0`, in a COMMENT no ref
        // carries: "201 is already spent on throwaway builds, and 203 goes on the build that
        // passes" (that file, line 260). The sweep cannot see a reservation written in prose, which
        // is exactly its documented blind spot, so this pin steps over it.
        //
        // Sweep control (rule 10, one detected + one provably missed):
        //   · DETECTED — the sweep reports 202, which is independently known spent: it is the
        //     staging pin installed on the Fire tablet right now, signed in as charlielerch12.
        //   · MISSED — it reports nothing for 203, the reserved code above. An instrument shown
        //     detecting one known value and provably blind to another is characterised, not merely
        //     trusted.
        //
        // WHAT THIS CARRIES beyond vc202: Y's native theme picker rows + the Layout picker label
        // (1a7beb9e, bf60688a) · A's animations-overlay gate (370099d9) · the ROLEAUTH markers and
        // the row-173 sign-out belt (0a35d6ad, 4a6f916e) · and the four voice/permission fixes that
        // were already on this branch.
        // ❌ Kiosk bundles: the paragraph that stood here was WRONG and is corrected in place
        // rather than deleted (A s185 cont.5 retracted it in status; nobody fixed the artifact,
        // which is the same class of error twice). It said the bundles were verified. What was
        // verified was the STAGING REPO's `kiosk-overlay/dist/` — `node build.js` writing "0 of 3"
        // is evidence about a different directory in a different repo. The APK ships from this
        // tree's `app/src/main/assets/webapp/`, and `sync-kiosk-overlay.sh` is the step between
        // them; it was never run. Measured after the fact, from the artifact: vc204's
        // `assets/webapp/dist/kiosk-shell.bundle.js` is `3675f523…`, the STALE asset, and
        // `[undisplayable]` is absent from it. 🔴 **vc204 does NOT carry H's kiosk logger shim.**
        // John accepted that ("vc204 as-is with H's shim on the next pin is fine").
        //
        // versionName STAYS 1.1.0: opening the 1.1.1 line is John's act (see the 2026-08-02 policy
        // at the top of this block), and this pin exists so he can verify the fix set BEFORE he
        // opens it.
        //
        // ── vc205, cut 2026-09-06 (A s186) — the pin that carries the shim, and the day's fixes ──
        //
        // 205, and the sweep's blind spot is unchanged rather than re-derived: 204 is SPENT (the
        // pin above, declared here), and 203 stays RESERVED on `feature/amazon-iap-1.1.0` in a
        // comment no ref carries (that file, line 260 — "203 goes on the build that passes"; still
        // unspent today, its versionCode is still 201). Codes are consumed by DECLARATION.
        //
        // Sweep control (rule 10), re-run today rather than quoted from yesterday:
        //   · DETECTED — the sweep reports 204 as the highest ref, which is independently known
        //     spent: it is the pin cut yesterday and hash-declared in A-status.
        //   · MISSED — it still reports nothing for 203. Same instrument, same characterised
        //     blindness, now on a second day's data.
        //
        // WHAT THIS CARRIES beyond vc204:
        //   · row 182 — `haOnlyDisplay` had two writers and NO clearer, so a device that signed in
        //     from the HA view kept `showsDashboard=false` with the widgets dashboard on screen
        //     (John hand-tested it on the Samsung). Four sites through one loud writer.
        //   · row 178 — the MQTT broker field now accepts `mqtt://host:port` and a bare IP alike.
        //   · row 180 (all three sites) — the paywall gate, the trial-expired overlay, and the
        //     Account page's Subscribe row no longer treat a signed-in kiosk customer as the
        //     account-free edition. Ported from N's Amazon line; the amazon FLAVOR of this branch
        //     deliberately still strips (no IAP SDK here — see AccountBillingSections).
        //   · V's Unit A Kotlin half — the native conversation path passes the utterance, so it
        //     gets the same room-scoped entity set the JS lane has had since batch 12.
        //   · N's `com.amazon.**` ProGuard keep rule, ported so the two lines cannot diverge.
        // ✅ Kiosk bundles: REBUILT AND SYNCED (`da45f2dc`), and this time the claim is about the
        // right artifact — `assets/webapp/dist/kiosk-shell.bundle.js` here is now `ef0b6f65…`,
        // matching the staging repo's dist, and `[undisplayable]` is present. The literal, not a
        // function name: the bundle is minified and identifiers are mangled, so a name grep
        // returns 0 and proves nothing. Verified again INSIDE the built APK — see A-status.
        // ── vc206, cut 2026-09-06 (A s186) on John's word "cut vc206 now" ──
        //
        // 206: the sweep reports 205 (this branch, yesterday's pin declared here) and 201 for the
        // Amazon line; 203 remains RESERVED there in a comment no ref carries, and 204/205 are
        // spent by declaration. Sweep control, re-run rather than quoted: it DETECTS 205
        // (independently known spent — it is the pin whose hash is in A-status) and is still
        // BLIND to 203, the same characterised blindness on a third day's data.
        //
        // CUT FROM A CLEAN WORKTREE at the feature-voice tip, not the main tree, and that is not
        // a shortcut: the main tree holds another thread's uncommitted sports-bridge work, so a
        // build there would stamp GIT_SHA `-dirty` AND put unfinished foreign code on John's two
        // devices. `sync-kiosk-overlay.sh` was pointed at this worktree with ANDROID_DEST (the
        // override documented at that script's line 21), so the assets synced and the tree built
        // are the same tree — which is the real rule behind "sync from the main tree".
        //
        // WHAT THIS CARRIES beyond vc205: row 182 (haOnlyDisplay had two writers and no clearer)
        // · row 178 (the MQTT broker field) · row 180 all three sites · V's Unit A Kotlin half ·
        // N's com.amazon.** keep rule · issue #6 (rebootDevice answered OK on devices that cannot
        // reboot — the HA integration's Reboot button was the thing lying) · the SportsPreferences
        // import repair.
        //
        // NOT IN THIS PIN, deliberately: issue #5 (its suite had not finished at cut time, so it
        // rides vc207 per O's instruction) and row 183 (FAILED N's device check twice; round 3 is
        // in flight and goes on a pin only after his device says it works).
        //
        // ✅ Kiosk bundles: rebuilt (`build.js` wrote 1 of 3 — the shell's source had changed),
        // committed BEFORE the sync so the APK ships from committed state, then synced into this
        // worktree. Verified by hash on both sides and by the `[undisplayable]` literal.
        //
        // ══════════════════════════════════════════════════════════════════════════════════════
        // 🔀 MERGE RESOLUTION 2026-09-08 (A s191): `feature/amazon-iap-1.1.0` → `feature-voice`.
        //
        // Both version histories above and below are REAL and both are kept — they are the two
        // lines' pin narratives and neither is noise. What could not be kept is either side's
        // stamp, and that is the one decision in this hunk worth reading:
        //
        //   feature-voice declared  versionCode = 209  versionName = "1.1.0"
        //   amazon line declared    versionCode = 208  versionName = "1.1.1"
        //
        // 🔴 BOTH CODES ARE SPENT, so taking either side would reuse one. Measured, not assumed:
        //   git log --all -S"versionCode = 208" -- app/build.gradle.kts  → 1 hit
        //   git log --all -S"versionCode = 209" -- app/build.gradle.kts  → 1 hit
        //   git log --all -S"versionCode = 210" -- app/build.gradle.kts  → 0 hits
        // 208 is N's Amazon candidate (four artifacts, one submittable); 209 is the staging build
        // O installed on John's Samsung and Fire tablet today. An artifact wearing a code another
        // artifact already wears cannot be identified by it — the exact hazard the notes below
        // spend paragraphs on. So the merged line DECLARES 210, which is new work and earns one.
        //
        // versionName takes the AMAZON side's "1.1.1": opening that line was John's act
        // (2026-09-05, recorded below), it is already taken, and he is assembling 1.1.1 now.
        // feature-voice's "1.1.0" is simply older — this is not a choice between two claims.
        // ══════════════════════════════════════════════════════════════════════════════════════
        // vc195 ALLOCATED BY THREAD A (its s180 cont.5) for this Amazon submission.
        // NOT derived from a ref sweep, and must not be re-derived that way: A's note
        // records that vc193 is SPENT-but-unreferenced (declared, built and installed,
        // then stopped for the row-76 regression), so no ref carries it and a sweep
        // would cheerfully offer it as free. Codes are consumed by DECLARATION here,
        // not by a branch pointer. A's next pin takes 196.
        //
        // ── AMENDMENT 2026-08-31: vc197 ALLOCATED by JOHN (via O). Verbatim: "vc197 to N".
        // vc195 above is SPENT-IN-REVIEW — the artifact carrying it is with Amazon right now —
        // and this rebuild REPLACES that submission, so reusing 195 would put two different
        // artifacts under one code. That is not hypothetical here: it is the collision that
        // already cost this project a contaminated Play upload, and it happened AGAIN,
        // independently of me, while this branch sat waiting (see 194 below).
        //
        // THE SPENT MAP as I know it, because a ref sweep gets this wrong by construction —
        // codes are consumed by DECLARATION, not by a branch pointer:
        //   193  SPENT-UNREFERENCED — declared, built, installed, then stopped for the row-76
        //        regression. No ref carries it; a sweep would cheerfully offer it as free.
        //   194  the certified pin's code — AND a stray amazon build cut from feature-voice
        //        turned up under it, carrying 4 external-payment URLs (my gate, 08-31). Now
        //        quarantine-renamed. Two artifacts, one code, exactly the failure this
        //        allocation discipline exists to prevent.
        //   195  SPENT-IN-REVIEW — the artifact this rebuild supersedes.
        //   196  A's certified spot-fix pin (r2, sha256 8b488f13…, GIT_SHA 650f33aa2).
        //   197  THIS artifact.  A's next takes 198.
        //
        // WHY THE REBUILD EXISTS, both halves, so the next reader does not have to reconstruct it:
        //   ① the certified Debbie/silent-swallow fix (patch-identical to A's certified pin picks
        //      — verified with `git patch-id --stable`, not inferred from clean cherry-picks), and
        //   ② the STT ENGINE, which vc195 shipped WITHOUT: `app/src/sttEngine/` and
        //      `app/src/sttVad/` are gitignored and populated by scripts/fetch-stt-models.sh, so a
        //      fresh-worktree build omits sherpa + the silero VAD silently and the runtime
        //      substitutes to HA/cloud. Nothing looks broken, which is why it survived a boot
        //      smoke, a payment-URL gate and a human walk. Run that script before building here.
        //
        // versionName stays 1.1.0: John's word was "get 1.1.0 submitted to Amazon", and
        // this branch is release/1.1.0-vc192 (the build Play + sideload validated) plus
        // only the compliance commits and the certified fix — deliberately NOT feature-voice,
        // which carries 25 commits / +3423 of post-1.1.0 voice work that never went through
        // 1.1.0's release validation (and whose amazon build is the non-compliant stray above).
        // ── vc199: the AMAZON SUBMISSION CANDIDATE, allocated by John (via O), 2026-09-03.
        // John's word verbatim: "stamp vc199." NOT an upload word — the submission itself
        // stays his separate word after U7a/U7b.
        //
        // SPENT MAP, updated at the line the next stamper edits. Codes are consumed by
        // DECLARATION, not by a branch pointer, so a ref sweep alone gets this wrong:
        //   196  A's certified Debbie spot-fix pin (pin/vc196-debbie-spotfix)
        //   197  SPENT THREE TIMES OVER and this is why hashes, not codes, identify an
        //        artifact here: d169d862 (no IAP, no D-pad), c1e69167 (could not take a
        //        payment — no ResponseReceiver, SDK stripped by R8), 6f3669c3 (correct).
        //        A fourth, 2ceefc99, is the row-124 STAGING-BACKEND test build now on the
        //        Fire tablet — same package, signer and version as the store build and
        //        indistinguishable by eye, which is why check-amazon-artifact.py leg 4
        //        asserts a submission carries the PROD Supabase URL and not the staging one.
        //   199  🛑 STRUCK 2026-09-04. Built (bcf37aef…) and gated green on all four legs,
        //        then U7a on a real Fire TV found it CRASHES: AmazonIapSeam.start() had no
        //        callers, so PurchasingService.getProductData threw IllegalStateException and
        //        the app died when a trial-expired customer pressed Subscribe. NEVER SUBMIT
        //        199. Kept spent rather than reused — two artifacts under one code is the
        //        confusion this map exists to prevent, and a struck code is still spent.
        //   200  A's fresh staging pin (Goal 6A alpha)
        //   201  THIS artifact — the amazon submission candidate, with the crash fixed
        // Swept all 77 local+origin refs at stamp time: none carried 199. ⚠️ That sweep
        // first came back "no collision" because it had read NOTHING — zsh applied `:a` as
        // a history modifier inside `git show "$r:app/…"`. It is trustworthy only because a
        // positive control (my own branch must read 197) failed and exposed it.
        //
        // ── versionName 1.1.0 → 1.1.1 (2026-09-05, John's word) ───────────────────────
        // Superseded reason, kept because it explains why this line sat at 1.1.0 for a
        // week: "John's word was 'get 1.1.0 submitted to Amazon', and this branch is
        // release/1.1.0-vc192 plus only the compliance commits, the certified fix and the
        // IAP unit."
        //
        // That stopped being true when row 170 cherry-picked the 1.1.1 fix set onto this
        // branch. John, verbatim: "we'll update to 1.1.1. Last submission from Amazon was
        // rejected and this will keep it consistent with the Play and sideload when we do
        // the next release with these fixes."
        //
        // ⚠️ Measured, because the ruling turned on it: NO 1.1.0 HAS EVER BEEN LIVE ON
        // AMAZON. `.reference/release-state.json` — 1.0.14/vc174 is the live Amazon build
        // (liveAt 2026-07-18); 1.0.15/vc175 and 1.1.0/vc195 are both `rejected` with
        // liveAt null. So there is no 1.1.0 line to continue on that store, and the jump a
        // customer actually sees is 1.0.14 → 1.1.1. (1.1.0 IS live on Play and sideload —
        // that is why the general claim "the 1.1.0 binaries were never live" is wrong and
        // only holds for this channel.)
        //
        // 📌 CONSEQUENCE FOR WHOEVER WRITES THE STORE NOTES: they must cover 1.0.14 →
        // 1.1.1, i.e. 1.1.0's shipped notes PLUS 1.1.1's. The 1.1.1 scope doc's "release
        // notes drawn from (a) only" is right for Play and wrong here.
        //
        // versionCode stays 201 until a device walk passes: declaring consumes the code,
        // 201 is already spent on throwaway builds, and 203 goes on the build that passes.
        //
        // ── vc208, cut 2026-09-07 (N s13) on John's word: "we can cut to 208 or 209,
        //    whatever makes sense" + O -de's ruling. ─────────────────────────────────────
        //
        // ⚠️ THE "203" TWO LINES UP IS DEAD. It was RESERVED in this comment and NO REF EVER
        // CARRIED IT, so it stayed bookable for a week while the staging line spent
        // 202/204/205/206/207 and pinned 209. Verified rather than assumed:
        // `git log --all -S"versionCode = 208" -- app/build.gradle.kts` returns NOTHING on
        // any ref, and 208 clears both floors — > 195 (the REJECTED Amazon submission) and
        // > 174 (the LIVE Amazon build, 1.0.14). 209 was rejected as the choice because A
        // reports five internal staging builds already read 209 today: a published artifact
        // wearing a versionCode five throwaways also wear cannot be identified by it.
        //
        // WHY THIS IS A RE-CUT AND NOT A STAMP: the previous candidate `a3c8f19e` was built
        // at GIT_SHA `0da7872a`, THREE commits behind this tip, and therefore carries
        // NEITHER `bd42164a` (P0 — a paying customer told "Plan: None") NOR `8befa092`
        // (row 217 — the web half never told after a native IAP grant). Stamping that
        // artifact would have shipped the release without the fixes the release is for.
        //
        // 🔴 KIOSK BUNDLE: SHIPPED AS THIS BRANCH'S OWN, DELIBERATELY NOT CARRYING STAGING'S
        // 2026-09-07 THEME WORK (Y's row 218). This is a RULED ABSENCE, not an oversight —
        // recorded here because a ruled absence that is not written down reads as a mistake
        // and gets "fixed" by the next person who diffs the bundles. Reasons: (1) row 218 is
        // NOT device-proven — Y set the bar at dark on 6/6 relaunches and nobody has run it,
        // and unproven cross-branch work does not belong in a resubmission Amazon has
        // already rejected once; (2) the theme bug is PRE-EXISTING and intermittent, so
        // Amazon customers on 1.0.14 already have it — not taking the fix leaves them where
        // they are, while taking it either closes the bug or moves it and nobody knows
        // which; (3) this artifact's scope is the two rejection findings plus the 1.1.1 IAP
        // fixes, and a resubmission carries no passengers. O -de's ruling, 2026-09-07.
        //
        // ⚠️ IF YOU ARE HERE BECAUSE "as-is" AND "verify the bundle is fresh" LOOK LIKE A
        // CONTRADICTION — THEY ARE ONE, AND THIS IS THE RESOLUTION. Do not re-derive it.
        // The ruling came with a second instruction: verify the bundle is fresh against the
        // Amazon line's OWN sources. On this branch that instruction cannot be followed,
        // because THIS BRANCH HAS NO KIOSK SOURCE. The source lives in
        // `dashieapp_staging/kiosk-overlay/` on `dev`; the Android tree carries only the
        // BUILT output under app/src/main/assets/webapp/dist/. So "rebuild fresh from our
        // own sources" and "do not import staging's 09-07 theme work" are the SAME ACTION
        // pointing opposite ways: rebuilding reads `dev`, which moved today, and would
        // import exactly what was ruled out.
        // ⇒ "AS-IS" RESOLVES TO: DO NOT REBUILD. Ship the assets committed at `67672f42`.
        //
        // The general rule the second instruction was reaching for — *a green sync proves
        // copying, never freshness* — is correct everywhere else and simply does not apply
        // on a branch that builds nothing. Two checks DO discriminate here and both were run
        // before this cut:
        //   ① NOT SILENTLY STALE — the committed kiosk-shell.bundle.js still carries H's
        //     logger-shim literal (`[undisplayable]` = 1), which is what 67672f42 delivered.
        //   ② NO ORPHANED HALF — `8befa092` (row 217, "the WEB half was never told") is
        //     Kotlin-only (SubscribeUi.kt + its test), so the 09-06 bundle is not hiding a
        //     JS counterpart that would have shipped without its partner. Had it not been,
        //     this bundle decision would have shipped one half of a two-sided fix.
        //
        // WHAT THIS CARRIES that vc201 did not: the whole Amazon IAP integration through
        // row 211 (restore could not restore a completed purchase), row 217, and P0.
        // Both vc195 rejection findings are covered: ① FUNCTIONAL (D-pad) via `63261235`,
        // confirmed an ancestor of this tip by `merge-base --is-ancestor`, and ②
        // MONETIZATION via the IAP seam itself.
        //
        // ⚠️ ROW 76 IS ON THIS BRANCH BY CHERRY-PICK (A, 2026-09-05, row 170b): the silence-aware
        // early close AND the two-layer regression fix that followed it — `e937cea2` then
        // `d7197540` — are both present, in that order, which is the only order that is safe: the
        // early close alone ended a turn while the STT provider session was still LIVE, and that
        // asynchronous teardown then landed inside the NEXT turn and swallowed a real command
        // (T: 5/5 deterministic). `ddb50586` (the third commit of that set on feature-voice) was
        // picked here for completeness and carries NO code — only the vc194 / 1.1.0 stamp and its
        // narrative, which is feature-voice's version history and NOT this line's. The stamp below
        // is therefore unchanged, deliberately, and that is the whole of the conflict resolution.
        // ── 210 / 1.1.1 → 211 / 1.1.1a (2026-09-09, John's word) ──────────────────────
        // John, verbatim: "the 1.1.1 builds were premature. We needed to test first. That zoom
        // bug is a big regression. We need to build 1.1.1a." + "if we need to iterate internally
        // let's append letters."
        //
        // ⇒ 1.1.1a is an INTERNAL iteration, not a store cut. The public release stays bare
        // `1.1.1`; letters are how this line iterates before it ships. Precedent: the pre-1.0
        // beta line used a `B` suffix, so the convention is resumed, not invented.
        //
        // versionCode 211: codes are consumed by DECLARATION here (see the 2026-08-02 policy
        // above), so 210 is spent by the six artifacts cut this morning off 8a7fe628 and
        // 898f0ebb — they exist on disk, are identified by dex GIT_SHA, and two of them were
        // graded against the Amazon compliance gate. Reusing 210 would put a third and fourth
        // distinct build behind one code, which is the exact confusion the s191 close-out
        // recorded (208/209 both spent, three artifacts wearing one code).
        //
        // ⚠️ The eventual STORE cut is therefore `1.1.1` at versionCode 212, not 211. A reader
        // finding "vc212 = 1.1.1" later should not read it as a collision: 211 was spent by
        // this internal letter build, deliberately.
        //
        // WHAT 211 CARRIES over 210: row 223 — the HA viewport latch polled a document the
        // reload that armed it had already destroyed, so a zoom apply left the user at visibly
        // wrong layout for a full 20 s (staging 3f2e5ecd3, X). The fix splits one 20 s budget
        // into a 5 s DOCUMENT deadline and a verify window measured from first document.
        // 🔴 It ships in `kiosk-shell.bundle.js`, an APK-SERVED asset — NOT Kotlin — so it
        // reaches a device only via build.js + sync-kiosk-overlay.sh + a new APK.
        // ── 211 / 1.1.1a → 212 / 1.1.1b (2026-09-09, John's word) ─────────────────────
        // John: "let's get a build made for the fire tv that includes the latest zoom code
        // and the IAP updated modal UI." 1.1.1b carries BOTH:
        //   • row 223  — X's HA viewport latch fix (staging 3f2e5ecd3), in the kiosk bundle
        //   • the Amazon subscribe modal — N's 8be5a646, native Kotlin
        // Neither branch contained the other; merged here, one file, no conflict.
        //
        // 🔴 THE AMAZON FLAVOR IS NOT A PREFERENCE, IT IS THE ONLY FLAVOR THAT CAN SHOW THE
        // MODAL. `AmazonIapPurchaseDialog` lives in `src/amazonIapImpl/`, and the source-set
        // loop below (search `amazonIapImpl`) compiles that set into the `amazon` flavor ONLY —
        // every other flavor gets `amazonIapStub`. Its layout `dialog_amazon_subscribe.xml`
        // lives in `src/amazon/res/`. So a `staging` build cannot render this dialog at all,
        // and testing the modal on one would be testing a stub.
        //
        // versionCode 212, consumed by DECLARATION as always: 210 is spent by the six
        // artifacts cut off 8a7fe628/898f0ebb, and 211 by 1.1.1a, which is installed on the
        // Samsung's staging slot AND on the Fire TV .41's staging slot.
        // ⚠️ The eventual STORE cut is bare `1.1.1` at versionCode 213 — pre-release builds
        // carry a letter and only the store cut is bare (CLAUDE.md, staging 6abcb2a85).
        //
        // ⚠️ THREE BUILDS ON THIS DESK ANSWER TO "1.1.1" (measured 2026-09-09): N's amazon
        // vc208, the vc210 staging line, and 1.1.1a/vc211 — plus a Samsung `.local` slot
        // claiming vc210/1.1.1 while holding a build 2h45m older. Today a human confirmed a
        // fix on the WRONG BUILD because the slot advertised the version he was asked for.
        // ⇒ THE VERSION STRING IS NOT AN IDENTIFIER HERE. Quote package + dex GIT_SHA.
        // ── 212 / 1.1.1b → 213 / 1.1.1c (2026-09-09, N s15) ───────────────────────────
        // 1.1.1b's modal fix was half right. Re-theming the AlertDialog BUILDER cannot retheme
        // a hierarchy already inflated against the ACTIVITY: `activity.layoutInflater.inflate(…)`
        // ran first, and `dialog_amazon_subscribe.xml` is four bare <Button>s with no style, no
        // background and nothing set at runtime. 1.1.1c inflates from `dialog.layoutInflater`
        // after `create()`, then `setView`.
        //   Why that PINS the cause rather than fitting it: a bare <Button> under a
        //   MaterialComponents theme is substituted for MaterialButton and filled with
        //   colorPrimary; under plain AppCompat it stays AppCompatButton with the platform grey.
        //   John saw GREY — positive evidence the Material inflater never ran.
        //
        // ⚠️ versionCode 213 WAS EARMARKED FOR THE STORE CUT (CLAUDE.md, staging 6abcb2a85).
        // Codes are consumed by DECLARATION here, so this internal build spends it and
        // **THE STORE CUT IS NOW BARE `1.1.1` AT versionCode 214.** Stated here because two
        // documents say "213 = the store cut" and this line is what makes that false. Anyone
        // reconciling later: 210 = the 8a7fe628/898f0ebb artifacts, 211 = 1.1.1a, 212 = 1.1.1b,
        // 213 = 1.1.1c. Each was a real artifact that reached a device or a gate.
        // ── 213 / 1.1.1c → 214 / 1.1.1d (2026-09-09, N s15) ───────────────────────────
        // 1.1.1c measured GREY on .41, and the marker gated into it named the cause in twelve
        // seconds: `dialog inflated by Button factory` — a RAW android.widget.Button, not even
        // AppCompatButton. An AppCompatDialog installs its view factory when its CONTENT is
        // created, which has not happened when `dialog.layoutInflater` is read, so 1.1.1c's
        // inflater change could never have worked. Its own comment asserted the opposite;
        // falsified on device rather than in another argument, and REVERTED — a justification
        // that is falsified does not get to stay on the grounds that it looks harmless.
        //
        // 1.1.1d stops asking a theme at all: `dialog_amazon_subscribe.xml` now sets
        // @drawable/button_primary / @drawable/button_border per button, exactly as
        // view_trial_expired.xml — the surface John pointed at — already did. This dialog was
        // the ONLY one asking a theme. The share we should have made first.
        //
        // ⚠️ `android.widget.Button` is spelled out in that layout DELIBERATELY: MaterialButton
        // THROWS on android:background. So the marker is now a crash tripwire, not a colour
        // report — `MaterialButton` in that log means the purchase dialog is one inflate from
        // throwing. Gate literals (derived from source, not from prose):
        //     "dialog inflated "                                (trailing space, uninterpolated)
        //     "DROP: purchase dialog inflated MaterialButton"    (the tripwire)
        //
        // ⚠️ versionCode 214 WAS the store code as of an hour ago — 213 was before that. Codes
        // are consumed by DECLARATION and 1.1.1c is INSTALLED ON .41, so 213 is genuinely spent
        // and this build spends 214. **THE STORE CUT IS NOW BARE `1.1.1` AT versionCode 215.**
        // Ledger: 210 = the 8a7fe628/898f0ebb artifacts · 211 = 1.1.1a · 212 = 1.1.1b · 213 =
        // 1.1.1c · 214 = 1.1.1d. Every one reached a device or a gate.
        // ⇒ 1.1.1d's STAMP is superseded below; its narrative is kept because it records why
        //   211–214 are spent, which is the part a later reader needs.
        //
        // vc215 / 1.1.1e — N s16, the purchase-dialog presence fix (5208557e) + the 8 s handoff
        // disarm (383a1e57). Cut on John's word ("you can cut and install on the firetv") to put
        // those two commits on `.41`, which was still on vc214 / 1.1.1d and therefore could not
        // have been testing either of them.
        //
        // ⚠️ 211–214 are CONSUMED — this branch still declared 210 because A cut those on the
        // artifact line, which never merged back here. Verified before choosing 215 with
        // `git log --all -S"versionCode = N"` per code: 211/212/213 → 2 hits, 214 → 1, 215 → 0.
        // A letter suffix because this is a pre-release iteration, not a store cut (John, 09-09).
        // ── 215 / 1.1.1e → 216 / 1.1.1f (2026-09-09, John's split, relayed by O) ──────
        // 🔴 THIS IS THE AMAZON **LAT** SUBMISSION ARTIFACT — a real store upload, not a
        // sideload. It is NOT the store cut: the production release stays a separate decision
        // and a separate versionCode. Do not promote this one.
        //
        // 215 is spent — `.41` is running vc215 / 1.1.1e (GIT_SHA d94aa0a7c), so reusing it
        // would put two distinct builds behind one code on the one device that matters.
        //
        // ⚠️ THE CONFLICT THAT PRODUCED THIS STAMP IS THE POINT. Two branches each declared a
        // version here and git HALTED — which is the SAFE case, exactly as the s191 close-out
        // recorded: a conflict forces a human read, while an auto-merge is silent. Resolved to
        // a THIRD value rather than either side, because both sides were correct about their
        // own artifact and neither is this one. Both narratives above are kept deliberately;
        // the ledger they carry is the only durable record of which codes are spent.
        //
        // Ledger: 210 = the 8a7fe628/898f0ebb six · 211 = 1.1.1a · 212 = 1.1.1b · 213 = 1.1.1c
        // · 214 = 1.1.1d · 215 = 1.1.1e (on .41) · 216 = 1.1.1f, the LAT artifact.
        //
        // 🔴 SIGNING: this MUST be `assembleAmazonRelease`, which uses signingConfigs["release"]
        // = the upload keystore. `assembleAmazonDebug` uses the DEBUG keystore, and a signature
        // mismatch forces an uninstall on `.41` — which destroys the charlielerch12 sign-in and
        // N's purchase fixture. See the fallback at signingConfigs["release"]: if
        // DASHIE_UPLOAD_KEYSTORE_PATH is unset it SILENTLY falls back to the debug keystore and
        // produces an artifact that looks release-signed and cannot upgrade the installed app.
        // ── 216 / 1.1.1f → 217 / 1.1.1g (2026-09-09, John's word via O) ──────────────
        // John's THEME-TEST build for the Fire TV. Carries BOTH theme fixes:
        //   • row 226 (b5af67b2) — pinned sidebar stuck light in kiosk. Already an ancestor of
        //     216; re-verified with `merge-base --is-ancestor` rather than taken on report.
        //   • row 227 (e540a3e2) — weather/photos white-on-white. NOT in 216; arrived by
        //     merging origin/feature-voice, and confirmed present in the tree afterwards.
        //     ⇒ A cut from the 216 line alone would have shipped ONE of the two fixes John
        //       asked to compare, and looked complete doing it.
        //
        // ⚠️ NOT a store cut and NOT the LAT artifact. 216 is spent by the LAT upload; the
        // production release remains a separate decision and a separate code.
        //
        // 🔴 SIGNING IS LOAD-BEARING, and the reason is a fixture, not a policy: `.41`'s
        // `com.dashieapp.Dashie` slot holds N's charlielerch12 sign-in. A MATCHING signature
        // lets `install -r` upgrade in place and the fixture survives; a mismatch forces an
        // uninstall and destroys it. So this is `assembleAmazonRelease` (upload keystore via
        // signingConfigs["release"]) — never `assembleAmazonDebug`, which silently uses the
        // debug keystore. ⚠️ And the match must be re-measured against whatever is ACTUALLY on
        // the device at install time: `.41` has changed hands and versions repeatedly today.
        // ── 217 / 1.1.1g → 218 / 1.1.1h (2026-09-09 evening, John tests first thing) ───
        // ONE artifact so John does ONE install, carrying all three:
        //   • row 226 (b5af67b2) — pinned sidebar stuck light in kiosk
        //   • row 227 (e540a3e2) — weather/photos white-on-white
        //   • 41266976 — the purchase-hang ROOT CAUSE, and it is OURS, not Amazon's:
        //     `purchase()` enqueues the activity start on a foreground pipeline that only
        //     drains on an activity RESUME; the listener was registered lazily at press time
        //     from an already-resumed activity, so the resume never came and the task parked
        //     silently. Fix: `AmazonIapSeam.start()` from `MainActivity.onCreate`.
        //     ⚠️ UNIT-proven (919/0, AmazonIapRegistrationSiteTest red-first), NOT device-proven.
        //     John's morning press is the device leg. That channel has rejected us twice, so
        //     this must not be promoted to a store cut on the unit result alone.
        //
        // 🔴 NO RESERVED STORE CODE — this build takes 218 and the store cuts take 219+.
        // 213 was declared "the store code" and spent within the hour; 214 was declared it next
        // and spent within the hour. A third reservation would be the same mistake a third time.
        // Codes are consumed by DECLARATION; the ledger, not a reservation, is the record.
        // Ledger: 210 = the 898f0ebb six · 211 = 1.1.1a · 212 = 1.1.1b · 213 = 1.1.1c ·
        // 214 = 1.1.1d · 215 = 1.1.1e · 216 = 1.1.1f (LAT upload) · 217 = 1.1.1g · 218 = THIS.
        //
        // 🔴 DO NOT ADD A LOG-STRIPPING PROGUARD RULE FOR `com.amazon.**`. The morning oracle is
        // three D/Kiwi DEBUG markers — `found intent` present, `No UI visible to execute task`
        // ABSENT, `ContextManagerImplV3` present before the press. They survive R8 ONLY because
        // nothing strips them and `-keep class com.amazon.**` (line ~210) is in force. An
        // `assumenosideeffects` rule would kill the oracle SILENTLY: the markers would vanish,
        // the absence would read as a pass, and John would press into a build that cannot answer
        // him. Verified at this stamp: 0 assumenosideeffects rules, both amazon keeps present.
        // ── 218 / 1.1.1h → 219 / "1.1.1" — 🔴 THIS IS THE STORE STAMP ─────────────────
        // BARE `1.1.1`, no letter: John's convention is that letters mark pre-release
        // iterations and the bare name is reserved for what actually ships to a store. This is
        // the Play + sideload release of the fixes he device-proved on 2026-09-09.
        //
        // Ships rows 223 · 224 · 225 · 226 · 227 · the Amazon IAP register-early fix · U's
        // relay item 3. ⚠️ The IAP fix rides along but CANNOT EXECUTE here — `amazonIapImpl`
        // compiles into the amazon flavour only (see the source-set loop below), so Play and
        // sideload carry the stub. That is why these two channels did not have to wait for it.
        //
        // 🔴 THE LEDGER, and why there is no reserved store code: 213 was declared "the store
        // code" and spent within the hour; 214 was declared it next and spent within the hour.
        // A reservation never survived a day like 09-09, so O ruled reservations out and this
        // takes the next free code at the moment of shipping.
        //   210 = the 8a7fe628/898f0ebb six · 211 = 1.1.1a · 212 = 1.1.1b · 213 = 1.1.1c ·
        //   214 = 1.1.1d · 215 = 1.1.1e · 216 = 1.1.1f (the Amazon LAT upload) ·
        //   217 = 1.1.1g · 218 = 1.1.1h (John's device-proof build) · 219 = THIS, the store cut.
        // Next free: 220+. Last SHIPPED before this: Play 192, sideload 192, Amazon 174.
        //
        // ⚠️ THE PUBLISH SCRIPTS BUILD THE LOCAL WORKING TREE, NOT `origin`. A push is not
        // enough: whoever runs `publish-beta-release.sh` must pull FIRST and confirm the local
        // tree reads 219 before building. Twice on 09-09/10 a local tree sat commits behind
        // `origin/feature-voice` — once 14 behind, still reading vc215 — clean, every gate
        // green, and would have built the wrong artifact.
        // A s193: 221 / bare "1.1.1" — THE AMAZON STORE CUT (O's R-6).
        //
        // 🔴 THE BARE NAME IS DELIBERATE AND SO IS THE REPEAT. John's convention: a letter
        // marks an internal iteration, and only the build that actually ships to a store
        // carries the bare name. Play and sideload shipped `1.1.1` at vc219; this is the
        // SAME RELEASE reaching a THIRD channel, so it carries the same name. ⚠️ Same
        // versionName across channels at DIFFERENT versionCodes is the documented normal
        // case here, not a collision — 1.0.12 shipped as vc170 / vc169 / vc172. Do not
        // "fix" it by inventing 1.1.2 for Amazon; that would tell a customer comparing two
        // devices that they are running different releases when they are not.
        //
        // ⚠️ Codes are consumed by DECLARATION: 219 = the Play/sideload 1.1.1, 220 = the
        // F2 device-proof `1.1.2a`, spent the moment it was written even though that
        // artifact never left this Mac. ⇒ next free is 222.
        // A s194: 223 / "1.1.3a" — the Month/Week device-look build for John's Fire TV.
        //
        // 🔴 NOT 221. `feature-voice` was left declaring 221 / bare "1.1.1", which is the
        // identity of the AMAZON ARTIFACT NOW IN REVIEW. Building at that stamp would put a
        // second thing on this desk answering to a submitted store cut — the precise hazard
        // that cost two misattributed bug reports on 09-09, when three builds all answered to
        // "1.1.1" and the version string stopped being an identifier.
        //
        // ⚠️ 222 is spent too — X's sideload `1.1.2` D-003a cut (release-state.json
        // /history[0], 2026-09-11T01:10Z). Codes are consumed by DECLARATION, and a ledger one
        // thread publishes is true only until the next thread declares, with no notification.
        // ⇒ READ release-state.json, never a remembered number.
        // 226 / 1.1.3d (A s196, 2026-09-13): promo test build for .41 off b037979a. Picked from
        // scripts/version-code-sweep.sh (positive control: feature-voice read 225; highest declared
        // on any ref 225) above release-state.json's highest (222).
        // 227 / 1.1.3e (A s196, 2026-09-13): carries PC's native promo success state (ddfab53a).
        // Sweep positive control: feature-voice read 226, highest declared on any ref 226.
        // 228 / 1.1.3f (A s196, 2026-09-13): PC's COMPLETE promo success-state unit — ddfab53a (success
        // state) + 2d5a92d7 (redeem refreshes the cache through EntitlementApplier). vc227 carried only the
        // first half and was never installed. Sweep positive control: feature-voice read 227, highest 227.
        // 229 / 1.1.3g (A s196, 2026-09-13): U's Apple sign-in KIOSK onboarding (kiosk assets synced
        // from staging 3fa20fcf1 in 66a1d162), on top of vc228. Sweep positive control: feature-voice
        // read 228, highest 228.
        // 230 / 1.1.3h (A s196, 2026-09-13): PC's promo letter-box focus highlight (7e619d36) on top of
        // vc229 — the .41 test build (John could not see where the code was going). Sweep positive
        // control: feature-voice read 229, highest 229. Next free after this: 231 — record it.
        // 231 / 1.1.3i (A s196, 2026-09-13): Event Theme switch-back-and-forth native (d37a85b4) + camera
        // popout hardening (1dadb000) + D-038 M11 screensaver fix, on top of vc230 — John's Mio large-screen
        // theme test and X's D-038 post-fix leg. Sweep positive control: feature-voice read 230, highest 230;
        // `git log --all -S"versionCode = 231"` 0 hits. Next free after this: 232 — record it.
        // 232 / 1.1.3j (A s196, 2026-09-13): the sidebar Week icon shows the number of days (7) inside the
        // calendar instead of four vertical rules (John) — the Mio on-device preview build, on top of vc231.
        // Sweep positive control: feature-voice read 231, highest 231. Next free after this: 233 — record it.
        // 233 / 1.1.3k (A s196, 2026-09-13): Event Theme chooser opened below the header game-day banner
        // (fa266941, native half; the hamburger row STAYS this APK) + the sidebar Week "7" below Month
        // (75cfa525) + U's AccountDisplay relay-address guard (e83e1484), on top of vc232. Install only after
        // Y's chooser web half is served (John: web first, then APK). Sweep positive control: feature-voice
        // read 232, highest 232. Next free after this: 234 — record it.
        // 234 / 1.1.3l (A s197, 2026-09-13): PC's five-letter promo code dialog (2697b9ae) + U's Control Center
        // account card and exit dialog via AccountDisplay (29f7ed61, trimmed to budget d700c165), on top of vc233.
        // The hamburger Event Theme row still stays (removal not built). Sweep positive control: feature-voice
        // read 233, highest 233; ledger 0 declarations of 234. Next free after this: 235 — record it.
        // 235 / 1.1.3m (A s197, 2026-09-14): the hamburger popout binds before measure so Control Center no
        // longer falls off the bottom (8e004205, plan 214ff3a13 A6/A7) + the hamburger Event Theme row removed
        // (a75e5043), on top of vc234. Sweep positive control: feature-voice read 234, highest 234; ledger 0
        // declarations of 235. Next free after this: 236 — record it.
        // 236 / 1.1.3n (A s197, 2026-09-14): the Event Theme chooser's fallback reads "Your team" (40fbb641) + the
        // always-present "Change default theme" row, the no-teams chooser and getEventThemeChooserVersion() = 2
        // (39e88473), on top of vc235. Built on John's word via O -33. Sweep positive control: feature-voice read
        // 235, highest 235; ledger 0 declarations of 236. Next free after this: 237 — record it.
        // 237 / 1.1.3o (A s198, 2026-09-14): the Event Theme chooser text smaller (title 18sp, labels 17sp; d6b0dcc9) +
        // Settings opened from the dashboard closes back to the dashboard, not the Control Center (1305d80f), on top
        // of vc236. Built on John's word via O -12 ("Build + install .41 and Samsung"). Sweep positive control:
        // feature-voice read 236, highest 236 over 118 refs; pickaxe 0 hits for 237; ledger 0 declarations of 237.
        // Next free after this: 238 — record it.
        // 238 / 1.1.3p (A s199, 2026-09-14): native youth-team Settings — Kids' teams on the Sports page with team /
        // calendars / sport screens over dashieSports (d1877660, + discovery triage 564cbeea) + the Event Theme chooser
        // chip's LEFT stripe in the team's second colour (e5ef12a5, native half of Y's fddfccfaa) + kiosk-shell assets
        // rebuilt to carry I's youth bridge (8c2c5278; listYouthSports 1, was 0), on top of vc237. Built on John's word
        // via O -79 ("Yes — .41 AND the Samsung"). Sweep positive control: feature-voice read 237, highest 237 over 89
        // refs; pickaxe 0 hits for 238; ledger 0 declarations of 238. Next free after this: 239 — record it.
        // 239 / 1.1.3q (A s199, 2026-09-14): youth-team Remove wording (992ff377) + the D-pad youth-team color picker
        // (5d5b5cb3) + kiosk-shell assets carrying I's roster-payload fix and "color" spelling (android asset commit,
        // staging 8b6f919bf), on top of vc238. Built on John's word via O -3d. Sweep positive control: feature-voice read
        // 238, highest 238 over 89 refs; pickaxe 0 hits for 239; ledger 0 declarations of 239. Next free after this: 240.
        // 240 / 1.1.3r (A s199, 2026-09-14): KEYLESS replacement for vc239 - same Android content, kiosk-shell rebuilt with the
        // Google-key guard (staging 1d8af3b05; key 0, was 2 in vc239) + Y's orange-first Florida. Built on John's word via
        // O -3d ("Google Maps key should not be in there"); install held for John. Sweep control feature-voice 239, highest
        // 239 over 89 refs; pickaxe 0 hits for 240; ledger 0 declarations of 240. Next free after this: 241.
        // 241 / 1.1.3s (A s199, 2026-09-14): the release alpha gates - AlphaSurfaces.sports the one predicate for the CC
        // Sports card, Theme's Event themes, the Sports deep link and the header chooser (69227fc7 + cb3f20bf), on top of
        // vc240. The .staging PROOF build for the 09-15 Samsung non-alpha run (O -3d cleared both commits; install held for
        // O's Samsung grant). Internal letter, not the store cut: the store build becomes vc242 / 1.1.3. Sweep control
        // feature-voice 240, highest 240 over 89 refs; pickaxe 0 hits for 241; ledger 0 declarations of 241. Next free: 242.
        // 242 / 1.1.3 (A s199, 2026-09-15): THE STORE BUILD - bare version per the pre-release rule. vc241's alpha gates
        // (device-proven on the Samsung) + the publish-sideload.sh refusal (edb23afd) + kiosk-shell rebuilt from committed
        // staging df7390b62 (Y's Florida dark pair; Google keys 0; Apple SSO still development-only - John via O: "1) Yes -
        // finish that", vc242 without Apple). Branch release/1.1.3-vc242. Sweep control feature-voice 241, pickaxe 0 hits
        // for 242 (control: 241 found at 14c28b29); ledger 0 declarations of 242. Next free after this: 243.
        // 243 / 1.1.3 (A s199, 2026-09-15): THE STORE BUILD, superseding vc242 (never shipped). vc242 + the trial-expired
        // Sign Out fix on every flavor (44f70a43, O-cleared), included on John's word via O -64 ("Yes - agree to include
        // it and iwth the plan"). Kiosk assets unchanged (a0a8c4ef, re-proved at staging 8374b6019). Built as .staging
        // for the device proof AND as the three release artifacts from this same stamp. Sweep control feature-voice 242;
        // pickaxe 0 hits for 243 (control: 242 found at 1b720521); ledger 0 declarations of 243. Next free after this: 244.
        // 244 / 1.1.4a (I s13, 2026-09-16): internal letter build on John's word ("deploy both apk and to staging") - the
        // Sports page's Pro/College count + Adding Events hidden on read-only calendars (2be8b11b), Kids' teams summary
        // naming the players from calendar assignment (08c09b0c) and kiosk-shell from staging b9eb87888 (60134cef), on top
        // of vc243. Sweep: highest 243 (feature-voice + release/1.1.3-vc243); pickaxe 0 hits for 244 (control: 243 found).
        // Next free after this: 245.
        // 245 / 1.1.4b (I s14, 2026-09-17): internal letter build on John's word ("Build and install on the Samsung") -
        // the Game Day Teams screen, so a followed team can be de-selected from AUTOMATIC theming (b23e5a0a), on top of
        // vc244. ⚠️ THE PERSISTENCE HALF IS NOT PROVABLE ON THIS BUILD AGAINST STAGING: the flag lives inside
        // `sports.teams`, and the JS currently served from dev.dashieapp.com (origin/main) has no knowledge of `themes`
        // and whitelists the fields it keeps — measured, not assumed — so it STRIPS the opt-out and the tick reverts on
        // the next push-down. The screen, its rows and the write path are what this build proves; the flag sticking
        // waits on the staging deploy of dev 21873d0ca. Kiosk assets unchanged (no kiosk surface touched).
        // Sweep: highest 244 (feature-voice + origin/feature-voice); pickaxe 0 hits for 245 (control: 244 found, 1 hit).
        // Next free after this: 246.
        // 246 / 1.1.4c (I s14, 2026-09-17): the roster-version PROBE restored (f8303434). vc245's device proof found
        // that `probeSportsRosterVersion()` had lost its only reachable caller in the 09-16 writer retirement, so
        // `sportsJsUnderstandsRosterV2()` was permanently false and the old-JS pre-flight refused EVERY roster write on
        // a household with a kids' team — following and unfollowing included, shipped that way in vc244. Fails safe (a
        // Toast and a DROP before any write), which is why it read as "the tablet ignores my taps". Sweep: highest 245
        // (feature-voice); pickaxe 0 hits for 246 (control: 245 found, 1 hit). Next free after this: 247.
        // 247 / 1.1.4d (X s11, 2026-09-17): the D-017 kiosk-eviction legs, for John's Fire TV. Carries B
        // (a cloud apply may not clear kiosk on a device that is in it), C (the choice uploads before the
        // switch, 2.5 s ack) and D (the Display picker finally logs KIOSKMODE:), plus the REBUILT kiosk
        // shell bundle without which C's JS ack never reaches kiosk mode - the mode the bug is about.
        // Its own letter because vc246/1.1.4c is Thread I's and two artifacts answering to one version
        // string is D-019, the row X owns. Sweep: highest 246 (feature-voice), 244 (origin/feature-voice,
        // I's 245/246 are unpushed); pickaxe 0 hits for 247 (control: 246 found, 1 hit). Next free: 248.
        // 248 / 1.1.4e (X s11, 2026-09-17): Thread A's D-067 fix, for X to test on John's Fire TV -
        // in kiosk, LEFT now calls focusSidebar() instead of only revealing the strip. Webapp assets
        // only (A's e3f9869f); no Kotlin change and none needed. Two-halves bundle check done before
        // the cut: A's `focusSidebar` reads 2 in the asset vs 0 at vc247 (control CAN fail and did),
        // and X's own `onSettingsUploaded` still reads 1, so A's sync did not drop D-017 C's ack.
        // Tree clean at cut; also rides B's 9b7288fa (scope declare) and A's de147f9c (D-028 2/3),
        // both committed. Sweep: highest 247 (feature-voice), 244 (origin - 247 and I's 245/246 are
        // unpushed); pickaxe 0 hits for 248 (control: 247 found, 1 hit). Next free: 249.
        // 249 / 1.1.4f (A s200, 2026-09-18): Thread A's D-044/D-002 (8929d141), D-083 + returnButton
        // (53bd4909) and D-084 (c8e56a65), for A to device-test on John's Samsung SM-X200 (John's word,
        // 09-18). Kotlin only; no webapp asset change. Tree clean at cut. Sweep: highest 248
        // (feature-voice); pickaxe --all 0 hits for 249 and "1.1.4f" (control: 248 found, 1 hit); every
        // worktree's live build.gradle.kts checked — none above 248. Next free: 250.
        // 250 / 1.1.4g (A, 2026-09-18): adds A's D-044 display half (8b36ee4b) on top of 1.1.4f, for
        // the Samsung device test (John: "build the card fix for 1.1.4"). Kotlin only. Tree clean at
        // cut. Sweep: highest 249; `-G` --all 0 hits for 250 and "1.1.4g" (control: 249 found, 1 hit);
        // worktrees' live build.gradle.kts none above 249. Next free: 251.
        // 251 / 1.1.4 (A, 2026-09-18): THE SIDELOAD STORE BUILD (John: "yes - go ahead and build 1.1.4 tonight";
        // sideload only, Play/Amazon may skip 1.1.4). vc250 content (bd1920b4) + kiosk assets from committed staging
        // f2dfe9eb8 (cbdad15e). Stamped as the LAST commit so the .staging proof build and the release artifacts share one
        // dex GIT_SHA. Sweep: highest 250 on every ref (control: feature-voice 250); worktrees <= 250; ledger 243. Next free: 252.
        // 252 / 1.1.5a (A, 2026-09-20): INTERNAL device-test build for the camera-audio proof on John's
        // Samsung (John via O: "Yes, both" - A first, then Y). Carries A's 1b02f977 + 9f6ac48b + a1770cb1
        // AND Y's committed-but-unpushed 35ff283e (theme preview), because it is built from feature-voice
        // HEAD - disclosed rather than silently shipped in a test artifact. 1.1.5a opens the next line:
        // 1.1.4 is the SHIPPED sideload name and must not be re-used for a build that is not it.
        // Sweep: highest 251 on every ref (control: feature-voice 251); -S 0 hits for 252. Next free: 253.
        // 253 / 1.1.5b (A, 2026-09-20): the camera-audio device proof build - vc252 + the trigger-pop-up
        // fix (ddfcaff5) and the touch-only ruling (2c6de73b). Also carries Y's 35ff283e, as vc252 did.
        // Sweep: highest 252 on every ref (control: feature-voice 252); -S 0 hits for 253. Next free: 254.
        // 254 / 1.1.5c (A, 2026-09-20): re-cut after the camera-open CRASH found on the device at vc253
        // (c7ae4104: audio state moved above init). Sweep: highest 253; -S 0 hits for 254. Next free: 255.
        // 255 / 1.1.5d (A, 2026-09-20): X's test build, on John's direct word ("Yes - cut staging to
        // fire tv and Samsung"). Seven commits over vc254 (3879e622): X's three are the POINT of the
        // cut - 63390dc4 (D-003a fix + D-076 logging + the D-001 nav probe), 3e2271ed (the D-002
        // reply-audio probe now reads the attributes that configured the track), b1618f64 (contracts
        // citation) - plus 0a3a4584, the synced kiosk-shell half X's own commit left in the tree.
        // Riding along: CL's b6940719 + c4a08282 (Home Address / Arrive Early Kotlin halves - until
        // this lands John cannot set a home address on the Samsung and drive times read "from <zip>"),
        // and A's f423075d (tts.available; inert, nothing consumes the field yet). Tree CLEAN at cut.
        // Sweep: highest 254 on every ref (control: -S 254 finds 1, -S 255 finds 0); all 10 worktrees
        // <= 254. Next free: 256.
        // 256 / 1.1.5e (A, 2026-09-20): the Sports sidebar button (01db59b6), cut to PROVE the d-pad
        // legs on the Fire TV - failure modes 1-3 are invisible to a tablet and to Robolectric, so
        // this build exists to be driven by a remote. John: "Can we build and deploy to the FireTV
        // to test?" Also carries whatever landed on feature-voice since vc255.
        // Sweep: highest 255 on every ref (control: -S 255 finds 1, -S 256 finds 0); worktrees <= 255.
        // Next free: 257.
        // 269 / 1.1.5r (A, 2026-09-23): John's timer iteration build for his Samsung - sidebar
        // vertical centring (a WRAP_CONTENT sentinel was being read as a height), the header
        // beside the icon, side-by-side button icons, and no TIMER STARTED card.
        // \U0001f534 BUMPED PER INSTALL BUILD, not per cut (O's corrected standing rule, 2026-09-23).
        // vc268 already names TWO artifacts - T's RC at 2546bf63 and A's Samsung build at
        // d4d292e64 - because a hold on the bump was placed while a build still had to reach a
        // device. Every artifact that reaches a device gets its own identity; codes are consumed
        // by declaration, so spending one internally is normal and is not a collision.
        // Sweep: highest 268 on every ref (control: -S 268 finds 1, -S 269 finds 0, -S 270 finds
        // 0); all 10 worktrees <= 268. Next free: 270.
        // 270 / 1.1.5s (A, 2026-09-23): 391c3280 - the Pause icon was being set to TOP in code,
        // overriding the XML's drawableStart, so one control of three stayed stacked. A second
        // install on John's Samsung, so it takes its own code rather than re-wearing 269.
        // 271 / 1.1.5t (A, 2026-09-23): the brightness-wake REGRESSION fix (d4d292e6 gated
        // resetTimer entirely, and resetTimer is also what exits the screensaver), the card
        // centring measurement, and button icons back above their labels per John.
        // 272 / 1.1.5u (A, 2026-09-23): the card now RETURNS to centre when it leaves the
        // screensaver panel (both deactivate paths re-added it with the sidebar's leftMargin),
        // and the drag no longer jumps - currentX/currentY were a second copy of a position the
        // LayoutParams already own, and the panel coordinator desynchronised them.
        // 273 / 1.1.5v (A, 2026-09-23): the timer alarm's mute gate read STREAM_MUSIC while the
        // alarm plays on STREAM_ALARM, so muting media silenced the timer outright. John asked
        // for it directly. The gate now takes the stream as a parameter.
        // 274 / 1.1.5w (A, 2026-09-23): John's alert LEVEL - the sidebar bell cycles
        // Off/Quiet/Normal/Loud for video-feed chimes AND the timer alarm, with Off collapsing
        // to Quiet for a timer. Replaces the mute toggle and the 1-10 Settings slider.
        // 275 / 1.1.5x (O, 2026-09-23): T's D-094 follow-on (1d38a986) - the live mute button is
        // about CAPABILITY, not current state, so the audioOnOpen second gate inside volumeFor was
        // removed; the setting now decides only how a card OPENS. It landed six minutes AFTER the
        // vc274 bump, so it is in no artifact: vc274 on John's Samsung (installed 13:14:49) cannot
        // carry it. Built to put it on the Samsung for John's test.
        // Sweep: -S "versionCode = 275" finds 0 on every ref; 274 is spent by d13de924.
        // 276 / 1.1.5y (O, 2026-09-23): SAME CODE AS vc275, RE-CUT CLEAN. vc275 stamped
        // `c44e8c19e-dirty` because A had two uncommitted comment-only files in the shared tree
        // when I built. I had read that diff and hashed both files before and after, so *I* knew
        // what was in the artifact - but the artifact could not say so to anyone else, which is
        // precisely the identification loss CLAUDE.md's "a -dirty GIT_SHA cannot identify what is
        // on a device" is about. A committed them as fc637c79; this is the same bytes with a
        // nameable stamp. A caught it by reading the dex, not by inferring it.
        // \u26a0\ufe0f vc275 is SPENT - it reached John's Samsung at 13:24:34. A re-cut takes its own code.
        // Sweep: -S "versionCode = 276" finds 0 on every ref.
        // 277 / 1.1.5 (O, 2026-09-23): 🔴 THE STORE CUT. John's word: "Let's proceed to the cut."
        // Bare versionName, no letter suffix - per CLAUDE.md only the build that ships to a store
        // carries the bare number, and PUBLISH_RUNBOOK check 10b refuses anything matching
        // ^[0-9.]+[a-z]$. 276 was 1.1.5y and is spent on John's Samsung.
        // Channels: sideload + Play + Amazon, all SILENT (notify:false on both manifests).
        // Base d1077bf2 - carries T's D-094 mute-button fix (1d38a986) and A's alert LEVEL
        // (dd876f5a), both confirmed by John by hand on the Samsung today.
        // Sweep: -S "versionCode = 277" finds 0 on every ref; last SHIPPED store code is 243 (1.1.3).
        // 278 / 1.1.6a (A, 2026-09-24): FIRST INTERNAL AFTER THE 1.1.5 STORE CUT, so the letter
        // belongs to the NEXT version - the same way 1.1.5a..y followed the 1.1.4 cut at vc251.
        // Built for T to settle ONE question on the Fire tablet: that a brain-started timer is
        // delivered in FULL mode. T found f59ef638's predecessor posting only to #dashie-overlay,
        // which does not exist there; the fix tries window.dashieTimerCommand first and now logs
        // which limb actually ran instead of claiming delivery it could not observe.
        // Base f59ef638. Kotlin-only since vc277 on this thread's side - kiosk bundles were NOT
        // rebuilt, deliberately: the shared clone carries other threads' uncommitted JS and a
        // rebuild would put it in an artifact under my name.
        // Sweep: -S "versionCode = 278" finds 0 on every ref; control -S 277 finds 4a89bb2b.
        // 280 / 1.1.6c (A, 2026-09-25): the Home Address row on the Family page CRASHED the app
        // the instant it was tapped — `IllegalStateException: ScrollView can host only one direct
        // child`, read out of the Samsung's crash buffer at HomeAddressDialog.kt:54. The dialog
        // added the input AND the status line as separate children of dialog_confirm's ScrollView;
        // the Zip dialog it was modelled on adds one, which is why the pattern looked safe.
        // Built to verify the fix on John's Samsung, which reported it. 279 is spent (on that
        // device now). Sweep: -S "versionCode = 280" finds 0 on every ref; control -S 279 finds
        // 32649061.
        // 281 / 1.1.6 (O, 2026-09-25, John: "some fixes from X that I'd like to push out in a
        // sideload update today"). THE 1.1.6 SIDELOAD BUILD (beta channel, silent). 280 is spent
        // by 1.1.6c's declaration, so the release takes 281 -- codes are consumed by declaration,
        // per the 2026-09-09 policy. Letter suffix stripped here because a versionName matching
        // ^[0-9.]+[a-z]$ is never publishable (runbook 10b); 1.1.6c was never published.
        // Sweep: -S "versionCode = 281" finds 0 on every ref; control -S 280 finds 799b8807.
        // 282 / 1.1.7a (A, 2026-09-28): the D-168 OVERNIGHT INSTRUMENTATION BUILD for John's
        // Samsung R9JT10FWLQE. Cut from feature-voice HEAD 6bcede25. Carries aa4fa588 (the
        // gate-suppressed sidebar refusal becomes a durable PersistentLog DROP: instead of a
        // Log.d) and 6bcede25 (D-169: every gate UI-mode transition logged with prev, new AND
        // caller). Both are LOGGING ONLY — neither assigns a callback, so MainWebViewRecreation
        // still omits onKioskShellLoaded/onPageLoadStarted/inlineAuthCallbackHandler and the
        // build STILL REPRODUCES D-168. That is the point: instrument the failure without
        // perturbing it. Also carries 2e150715, which unblocks HC's D-162 ① correlation pass on
        // the same device, so one artifact serves both.
        //
        // ⚠️ versionName is 1.1.7a, NOT 1.1.6d, and the difference matters. 281/1.1.6 is a
        // SHIPPED sideload release (release-state.json: history + spentVersionCodes both carry
        // it as `store`, button_bumped 2026-09-25), not an internal. Per the rule vc278 states
        // in its own comment — "the letter belongs to the NEXT version, the same way 1.1.5a..y
        // followed the 1.1.4 cut at vc251" — the first internal after the 1.1.6 cut is 1.1.7a.
        // Naming it 1.1.6d would place a letter suffix AFTER the bare release it follows, which
        // sorts backwards and is exactly the 2026-09-09 hazard (three builds answering to one
        // version string). 281 is spent by declaration AND shipped.
        //
        // Sweep: -S "versionCode = 282" finds 0 on every ref; control -S "versionCode = 281"
        // finds 1 (O's 09-25 stamp). Kotlin-only since 281 on this thread's side — kiosk bundles
        // deliberately NOT rebuilt: the shared clone carries other threads' uncommitted JS and a
        // rebuild would put their work in an artifact under my name.
        // 283 / 1.1.7b (KS, 2026-09-28): declared so the NEXT staging build has its own identity.
        // 282 / 1.1.7a already names TWO artifacts: A's Samsung build (dex c4523cf34) and KS's Fire
        // build (dex 4f08aa11d, built from HEAD without a bump — the 09-09 hazard, reproduced). O is
        // holding I's game-day theme-prompt device build on this bump. Declared, not built here.
        // Sweep: -S "versionCode = 283" finds 0 on every ref; control -S "versionCode = 282" finds
        // c4523cf3.
        // 286 / 1.1.7e (A, 2026-09-29): John — "can we install these updates to check them?"
        // For John's Samsung R9JT10FWLQE. Carries, of mine:
        //   d2edff11  D-168 FIX — the three callbacks MainWebViewRecreation was dropping
        //   1dc68b2b  Forecast Card Style moved to Screensaver, working in all three modes
        //   ab76a2ba  D-109 console-marker forward + the two silent retries logged
        // 285 is spent by declaration on another thread's Fire staging build (Smart Home toggle
        // + mDNS); building this from 285 would put two artifacts under one code, which is the
        // confusion the allocation map exists to prevent.
        // ⚠️ Cut from a shared feature-voice HEAD, so it also carries other threads' committed
        // work — Smart Home discovery, the kiosk chrome61 bundles, D-185. That is expected on
        // this branch; it is not a clean isolate of my three commits.
        // Sweep: -S "versionCode = 286" finds 0 on every ref; control -S "versionCode = 285"
        // finds 1. Letter continues the 1.1.7 internal series; bare 1.1.7 stays reserved for a
        // store cut (runbook 10b refuses ^[0-9.]+[a-z]$).
        // 287 / 1.1.7f (A, 2026-09-29): John — "Can you fix the transparency issue?" Adds
        // 2aa23e64: in dim mode the dim now rides on the black backdrop child instead of the
        // whole dimOverlay, so the forecast card and clock (which are CHILDREN of it) paint at
        // their own opacity instead of being composited down to ~82%. 286 is spent — it is on
        // the Samsung now.
        // Sweep: -S "versionCode = 287" finds 0 on every ref; control -S "versionCode = 286"
        // finds 1 (4574a290).
        // 288 / 1.1.7g (A, 2026-09-29): John — "yes - build and install". Carries, of mine:
        //   690f5d89  Theme page reorder — family picker to the top, the preview row folded into
        //             Event themes under it, "Sports" section header retired.
        // 287 is spent — it is on the Samsung now (dex 96a8c0cf), which is what John is looking
        // at, so building this from 287 would put two different screens under one code: exactly
        // the 2026-09-09 hazard where the version string stopped being an identifier.
        // ⚠️ Cut from a shared feature-voice HEAD, so it also carries other threads' committed
        // work. Expected on this branch; not a clean isolate of my one commit.
        // Sweep: -S "versionCode = 288" finds 0 on every ref; control -S "versionCode = 287"
        // finds 1 (96a8c0cf). Letter continues the 1.1.7 internal series; bare 1.1.7 stays
        // reserved for a store cut.
        // 290 / 1.1.7i (KS, 2026-09-29): John — "yes - approved for phase 1 for ks" (relayed by O). Carries, of
        //   mine: 8a5f8240 — the kid tablet fast boot phase 1: the kid fast layer + the deferred-init
        //   postponement, two independent flags, BOTH OFF by default (dashie_kid_boot prefs), so this build
        //   boots exactly like 289 until a flag is set. For the Fire staging slot (CL measures the arms).
        // ⚠️ Cut from a shared feature-voice HEAD (includes 18ce43b6, D-185 option C). Sweep: -S "versionCode = 290"
        // finds 0 on every ref; control -S "versionCode = 289" finds 1 (0b39286a).
        // 291 / 1.1.7j (KS, 2026-09-29): 290 plus a23117d2 — kid-layer marks stamped at ARRIVAL, not when the main
        //   thread handles them (290's js-start included the main-thread stall; CL). Plus 2c362ef0 (dashie_kid_boot
        //   sign-out CLEAR). So the "both" arm, when a kid tablet exists for it, measures uncontaminated marks.
        //   Sweep: -S "versionCode = 291" finds 0 on every ref; control -S "versionCode = 290" finds 1 (59617bc4).
        // 292 / 1.1.7k (KS, 2026-09-29): 291 plus the kid-layer HANDOVER CRASH fix — on 290/291 every boot with
        //   layer_enabled crashed ~1.2 s after dashboard-visible (StackOverflowError, KidBootCoordinator.kt:60).
        //   Default-off flag, so no other device was affected. Sweep: -S "versionCode = 292" finds 0 on every ref.
        // 293 / 1.1.7l (KS, 2026-09-29): 292 (never installed) plus the postpone_release_on arm, so ONE artefact
        //   runs all three of the next kid-layer arms: postpone off / cap 1500 / release on chores. Sweep: -S
        //   "versionCode = 293" finds 0 on every ref.
        // ⚠️ MERGE RESOLUTION (A, 2026-10-02): origin declared `versionCode = 306 / 1.1.7y`
        //   (HC) with no comment block; this side declared 308. Took 308 because a versionCode
        //   only moves FORWARD and 306 is already spent — it is the build that was on the
        //   Samsung before 1.1.8b replaced it. HC loses nothing: 305 and 306 are described in
        //   the 307 note above, which is the only place either was ever written down.
        // 307 / 1.1.8a (A, 2026-10-01): the FIRST 1.1.8 line — John ruled tonight that the next
        //   internal build is 1.1.8a, 1.1.7 having shipped. Carries 9af79bc4: a sub-screen reached
        //   by TAPPING A ROW was built without its page's `ext:` handler, so every ext: row on one
        //   drew, took the tap and did nothing — Settings → Display → Theme → "Preview a sports
        //   team theme" was dead by that route while the header-chooser route to the same screen
        //   worked. Cut to device-verify that tap, which no unit test can reach.
        //   ⚠️ 305 and 306 are SPENT and this file never declared them: HC built both last night
        //   (Samsung .staging reads vc306 / 1.1.7y, read off the device 2026-10-01 23:5x) while
        //   this declaration still said 304. So the file's own number is NOT the high-water mark
        //   here — the refs and the devices are. Sweep across --all: -S "versionCode = 307" finds
        //   0; control -S "versionCode = 306" finds 1, and 306 is independently known spent
        //   because it is the build I read off the Samsung. The control fires, so the 0 is a
        //   measurement and not a blind zero.
        // 308 / 1.1.8b (A, 2026-10-02): 307 plus the Header Text setting's Kotlin half
        //   (abd330c26) — the row, the 3-choice picker, the Custom free-text field, the two
        //   prefs. Cut because John asked to try it on the Samsung before the Fire TV.
        //   ⚠️ A NEW LETTER, NOT A RE-CUT OF 1.1.8a. 307 is on the Samsung right now and is one
        //   commit BELOW abd330c26, so it has no Header Text row in it. Two artifacts answering
        //   to "1.1.8a" is exactly the hazard the letter rule was written for (three builds
        //   answering to 1.1.1 on one desk, 2026-09-09).
        //   Sweep across --all: -S "versionCode = 308" finds 0; control -S "versionCode = 307"
        //   finds 1 and is independently known spent — it is the build I read off the Samsung
        //   minutes ago. The control fires, so the 0 is a measurement.
        // 309 / 1.1.8c (A, 2026-10-02): 308 plus the four header-text bridge methods
        //   (f67db3590). 🔴 THE GETTERS ARE THE POINT — they are what makes the native→cloud
        //   leg EXIST. DISPLAY_READBACK_GETTERS calls bridge getters BY NAME; on vc308 those
        //   names were absent, so the pref held `family_name` across a restart while the cloud
        //   row carried neither key and the header drew the event-theme greeting. John chose
        //   this over a one-off cloud write ("let's wait for vc309").
        //   ⚠️ THE APK ALONE DOES NOT SHOW THE HEADER: CL's readback rows (staging d90ef006d)
        //   must also be DEPLOYED. Either order works; both are needed.
        //   Sweep across --all: -S "versionCode = 309" finds 0; control -S "versionCode = 308"
        //   finds 1 and is independently known spent — it is what I read off the Samsung.
        // vc327 / 1.1.8t (O, 2026-10-05 on John's word: "we need a new APK for the changes from A").
        // 326 was the highest code spent (HC's `pin/vc326-hc-spike` = b053a8160, 1.1.8s, never installed),
        // so 327 is the first free one. 🔴 NOT 313: that code already names FIVE different artifacts across
        // three devices (DEVICE-CHECKOUT register), which is exactly why the declared value here was stale.
        // Carries A's HA no-account dialog (bf2dfe860 + 45e512e97), CL's named-calendar editor (4ddac3058 —
        // the build that can finally prove John's condition 1), I's file-size gate (a53a11b08), and the
        // Bluetooth-page + Settings-link work (0dce54db5, 6753d3559).
        // vc344 / 1.1.8zk (O, 2026-10-07 on John's word: "do the build and install on the samsung
        // to test HV's wake proof"). 343 was the highest code spent (KS's `pin/vc343-ks-kidfont` =
        // a349522d3, 1.1.8zj), so 344 is the first free one — checked with `git log --all -S` per code,
        // which finds 0 commits declaring 344 and exactly 1 each for 340-343.
        // Carries HV's phantom-wake pair (76361cbaf marks the discontinuity synchronously in start();
        // 39ecc0971 stops a replaced HaAssistClient's callbacks tearing down its successor, and makes the
        // send failure name its cause) and H's rewards default parity (20daea929 Kotlin false -> true,
        // 0b684e369 kiosk-shell asset sync). The Samsung leg this is for: "Hey Dashie, string lights on"
        // x3 with wake ON, plus a wake-OFF control, which the :2323 rig cannot run because it skips
        // wake and STT.
        // vc358 / 1.1.8zx (HV, 2026-10-09; John via O: replace vc356, soak continues on this build).
        // 357 is SPENT by O's 1.1.8 sideload store cut (release-state.json; no ref here declares it,
        // so a -S sweep alone misses it). -S sweep finds 0 for 358-360; control: 356 finds 1
        // (pin/vc356-a-gemini-stream, whose only commit not in this tree is its own bump).
        // Carries HV's pump drain (4522acb0d) + persisted STT_END (d6f9687db). Any Gemini soak number
        // after this install belongs to d6f9687db, not vc356 — the two halves are not one population.
        // vc360 (A, 2026-10-10): 359 is SPENT by BW's 1.1.8zx-dbgkey-measure build (declared on no ref; a -S
        // sweep finds 0 for 359). Off feature-voice aaacdf741 for KS's B2 kid-lock legs (carries 804cf5a3d).
        // ⚠️ Also carries 46eda6e8f (BACKLOG 222: dashie_cloud always DEEPGRAM-led) and 27fa4cfa4 (221: the HA
        // Assist rung only when its pipeline has STT) — the first APK with either.
        // vc362 (A, 2026-10-10): off feature-voice 60f1fa91f for KS's Fire re-run — carries 60f1fa91f
        // (LockToAppMode.immersiveOnly: a locked Fire never screen-pins), 339e25c68 (sidebar stamp fix) and
        // d067067af (220: DevTools off on release builds). 361 SKIPPED: O believes it spent; A's sweep (-S over
        // all refs + release-state.json) finds no declaration, so it is skipped rather than risked.
        // 377 (KS, O granted 10-12): first 1.1.9-line dev cut (John 10-12: "move our Dev apk cuts to be 1.1.9a ... since
        // 1.1.8 is out"). 375/376 are RESERVED for the 1.1.8 store cut (off c3d616629, not this branch); 373 unused.
        // 380 (VH, O granted 10-12): Gemini voice on tablets (credits + household-key paths) + Voice key error pill.
        // 378 = the 1.1.8 store tree (dashie-release-1.1.8-store worktree); 379 RESERVED by O for a Play re-cut.
        // 382 (VH, O granted 10-12): the proof flag is TIME-BOXED (skipGeminiKeyPathFor), not one-shot. 381 = SPENT, UNUSED
        // (its one-shot flag was unsafe: a second spoken reply would have reached John's real HA).
        // 383 (VH 10-12): 382 + the Voice key error detail on the app's standard dialog (John: "not our normal UI design").
        // 386 (KS, O granted 10-12): N9 kid calendar Show/Hide (KidPermissionsClient + Calendar on kid tablets screen) Fire proof.
        // 389 (KS, O granted 10-13): kid sidebar weather - temperature 20sp + emoji on its own 32sp line (d8f03b941).
        // 394 (VH, O granted 10-14 on John's word "I think VH needs a new build on the samsung to test its
        // photo fetch fix"): 9af0d8019 ALONE (VoiceImageCardRenderer sends an app User-Agent so Wikimedia
        // serves the photo; both load failures now log DROP: image-card). HEAD..origin/feature-voice was
        // exactly that one commit. 393 is SPENT by HC's Smart Home device-proof build. -S sweep for 394: 0 hits.
        // 395 (HC, O granted 10-14): own_button + replace_ha in ONE artifact, so HC's Smart Home device
        // window needs one install rather than two. Off origin/feature-voice 289655fcc, which carries
        // 394's content (VH's Wikimedia UA fix 9af0d8019) PLUS the sidebar Smart Home button in all eight
        // view-button sites. HC measured both full suites at this ref: Android 2038/0, deploy tests 318/318.
        // -S sweep for 395: 0 hits. 394 is SPENT by the Samsung .staging re-test build.
        // 396 (HC, O granted 10-14): HC's Smart Home device-proof window, round 2 - carries 5a0b71268
        // (the widget can switch on a tablet that never opened Smart Home settings; the household pull on
        // the widget path + Refusal.NOT_HOUSEHOLD), on top of 395's own_button + replace_ha + VH's Wikimedia
        // UA fix. The defect 5a0b71268 fixes was FOUND by the vc395 window: performEntity gated on an
        // un-pulled household cache, so a tap was refused and the tile said "On another Home Assistant".
        // HC measured the full Android suite 2042/0 at this ref. -S sweep for 396: 0 hits.
        // ⚠️ The refusal WORDS need staging >= bad649e05 deployed, or the old text renders.
        // 397 (KS, O granted 10-14): the kid tablet's native Parents page - 714e2a600 (navy tile page, John's
        // 10-14 mock-ups; KidTabletParentSchema model + KidTabletParentFragment) and dd75d745d (comment), plus
        // KS's kid lock bottom bar (LockedNoticeBar). Built off origin/feature-voice ffa7a8503, so it also carries
        // 396's Smart Home round 2 and 5aff6af44 (Gemini as the default cloud voice). Archive only: no device.
        // KS measured the full Android suite 2035/0 at 714e2a600. -S sweep for 397 / 1.1.9r: 0 hits (O).
        // 398 (HC, O granted 10-14): the tablet sidebar's Smart Home icon = the iOS house-with-signal (John 10-14:
        // "use the same icon that we have on iOS instead of the HA logo") - dc0c00f12: ic_sidebar_smart_home redrawn
        // from artwork/icon-smart-home.svg, and the "home" button wears it in replace_ha. Device read = one screenshot
        // per mode on the Fire. HC measured the full Android suite 2055/0 at dc0c00f12. -S sweep for 398 / 1.1.9s:
        // 0 hits (HC and O).
        // 400 (KS, O granted 10-15): the kid tablet's Parents page v3 + kid lock changes (John 10-15; mock-ups V3* in
        // dashieapp_staging .reference/mockups/20261014_kid-tablet-parents-page/): the lock for beta/alpha accounts only
        // (AlphaSurfaces.kidLock, verdict no-access), the lock sheet (Off / Always, "Unlock for now", the durations),
        // Household PIN · Change, the version on the Update tile, Screen & sleep removed, the kid Brightness & volume
        // screen (DashieNative.openKidControls), the kid sidebar's avatar + Menu centred on the whole bar. KS measured
        // the full Android suite 2156/0 at ffd23a67c. -S sweep for 400 (O) and 1.1.9u (KS): 0 hits.
        // 401 (KS, O granted 10-15): the kid lock as a TOGGLE + an unlock screen (John 10-15, on the Fire with vc400: "it
        // should just work as a lock toggle rather than having an always/never"), 9cae4c692; a duration's end taken at the
        // tap (vc400 measured a 5 min unlock ending 24 s early). KS measured the full Android suite 2158/0 at 9cae4c692.
        // -S sweep for 401 (O, 86 refs, max 400) and 1.1.9v (KS): 0 hits.
        // 404 (HC, O granted 10-16 01:45Z, max across refs + worktrees = 403): the relay leg build with the tablet key
        // registered on the boot-time LoginShareListener.sync (14da61569, D-277). -S sweep for 404 and 1.1.9y: 0 hits (HC).
        // 405 (A, O granted 10-16; max declared across 181 refs = 404, worktrees 404/402/379; -S sweep
        // for `versionCode = 405` and `1.1.9z`: 0 hits each, with `1.1.9y` at 1 hit as the control that
        // the sweep can find a code that IS spent). The 1.1.9 bugfix-integration cut: eight items, and
        // the kiosk shell bundle rebuilt so D-274's wake-beep key reaches kiosk mode at all.
        // 🔴 The sweep that mattered read ZERO across all 181 refs on its first run and the zero was an
        // INSTRUMENT BUG, not an answer: zsh mangles `"$ref:path"`, so every `git show` silently failed.
        // Braced (`"${ref}:path"`) it reads 181/181. A collision check that cannot see any code reports
        // the same thing as one that sees no conflict. Brace the ref.
        // 406 (A, O granted 10-16, ledger d676b0a02; max ever declared = 405, verified by O with a
        // control that the sweep finds the known-spent 404 AND 405). Carries K5 (8abca7d5b) and the
        // #21 item 3 zoom half (94b17bf25) onto a device, and gives X's AccountSwitchGuard legs the
        // one thing they lacked: a `.staging` artifact at or past 37552f166, which holds HC's
        // ACCOUNT_ADOPT line.
        // 🔴 WHY NOT ANOTHER 405, since two artifacts already answer to it: vc405's two artifacts are
        // survivable ONLY because they are different PACKAGES (.staging@a610f435f, .local@37552f166)
        // and `dumpsys package <pkg>` separates them. A second .staging at 405 would collide INSIDE
        // one package, where nothing on the device distinguishes them but a dex read or an md5.
        // ⇒ a new artifact for an EXISTING package always takes a new code.
        // 409 = KS, dashieKidsStaging proof build for the Kids-only Layout filter (b2d780b8a); O allocated 10-17 on a
        // fresh sweep (max declared 408 across 181 refs).
        // 410 = HC, .staging for the Kingtop relay leg 2 (duplicate-offer fix 5241d7b2a); O allocated 10-17.
        // 412 = KS, Dashie Kids item 3 proof (the web app shipped in the APK); O allocated 10-18. 411 is HC's
        // (allocated, not declared here), so the jump 410 -> 412 is a legal gap, not a collision.
        // 413 = KS, Dashie Kids item 3 RE-PROOF after the manifest-keys fix (412 refused its set); O reserved 10-18.
        // 414 = KS, Dashie Kids item 3 re-proof after the direct-load fix (67a928b23); O allocated 10-18.
        // 415 = KS, Dashie Kids item 3 FINAL re-proof (walker CSS fix + data: favicon); O allocated 10-18.
        // 416 = KS, Dashie Kids celebration GIFs bundled + asset-miss WARN (8aa4f7830, 8b2ccfb99); O allocated 10-18.
        // 419 = KS, Dashie Kids MVP proof: D-293 (A beb22ecc6) + false-DROP fix + picker children-only, set b5b35ed49
        // from web fccca764c; O allocated 10-18 (00ef2dbff). 417 (1.1.9al) and 418 (1.1.9am) are declared on other
        // branches (cdca327d0, ae0782020), so this tree jumps 416 -> 419 legally.
        // 420 = HC, .staging D-301 device legs (stall + :go2rtc kill; John 10-18 "Go ahead and do that"); feature-voice incl. D-294 fix a2a83d9f0; O allocated 10-18.
        // 421 = KS, Dashie Kids: My stuff sticker tile art (incl. Cameras + AI Helper Butler) + upright 2-across, set 629420f3c
        // from web 7ccd545da; also the D-302 portrait-bar read window; O allocated 10-18 (420 held by HC, undeclared then).
        // 422 = HC, .staging D-301 fix device legs (stall out of cap; unknown-after-PLAYING -> media_lost); feature-voice 4cc0f696c; O allocated 10-18.
        // 423 = KS, Dashie Kids: sticker tile art (Cameras + AI Helper Butler) + upright 3 across (John 10-18), set from web
        // b1c8c85b8; D-302 portrait-bar read window. O allocated 10-18. (421 = KS 2-across build, spent + orphaned, never installed.)
        // 424 = KS, Dashie Kids: D-302 orientation trigger (web 47dcc3b5d) on top of 423's art + 3 across; set from web
        // 7bf08c472. O allocated 10-18 (423 already installed on the Samsung).
        // 429 = A, .staging for John to see the hamburger Theme row (a77d6703e) on the Samsung; O allocated 10-20 (427 is
        // KS's Kids declaration, so not reused). 428 = the shipped 1.1.9 store cut, on release/1.1.9-rc only.
        // 435 = A, .staging with the sidebar flyout (46e3c685b) for John's look; O allocated 10-20. (430-434 and ba-bd
        // are spent elsewhere - read the per-code probe, not this file.)
        // 436 = KS, Dashie Kids staging: Kids HOME pass 1 (Home above Menu) + S2/U7 bottom bar + splash v2 + Parents
        // 'Add/Edit Tasks & Rewards' + the BLE location disclosure; web set >= 2f7679580. O allocated 10-20.
        // 437 = A, .staging with the flyout FIX (58b379b3d) - vc435 never opened the flyout on the Samsung; O
        // allocated 10-20 (436 = KS, ks/vc436-kids-cut).
        // 438 = A, .staging with the flyout drawn-pixel placement fix (79a8a3ef1); O allocated 10-20.
        // 468 = U, .staging on the Kingtop for the camera B1 device leg (iPhone sim -> /camera-login); O allocated 10-24.
        // 470 = I, dashieKidsStaging for the sports screens' device check (91ff37f3d: the dead "My teams" tile, the
        // stretched landing cards, and Celtic's still-grey bar). 🔴 THIS BUMPS 468 -> 470, NOT 469, AND BOTH SKIPS ARE
        // DELIBERATE: 469 is spent (one archived artifact) and 468 is spent THREE times - O's 10-24 ledger
        // reconciliation, DEVICE-CHECKOUT.md. Allocated the way that file now requires: a read of the ARCHIVE
        // (`ls apk-archive | grep -oE 'vc[0-9]+' | grep -oE '[0-9]+' | sort -n | tail -1` = 469; the numeric sort is
        // the point, a lexicographic one puts vc99 above vc469) PLUS the installed set (Fire kids.staging = vc468),
        // never a read of the line below. The gradle value answers "what will the next build call itself", which is a
        // different question from "what has been spent" - that is exactly how 468 went out three times.
        // 471 = I, dashieKidsStaging re-cut: vc470 was the artifact that FOUND the next three. Carries the
        // dead "My teams" cards (a constructor that never destructured `onTeam`), the hidden-but-25px-tall
        // rail (`.sx-leagues` had no `[hidden]` rule against its own `display: flex`), and College Football's
        // conference picker, which was built, mounted and invisible. Allocated from the ARCHIVE (max 470,
        // numeric sort) + the installed set (Fire kids.staging = vc470), per DEVICE-CHECKOUT.md.
        // 472 = I, dashieKidsStaging: the league board names its league (John 10-24, reversing his own
        // earlier "remove the ... heading" for the Kids tablet, where the rail is hidden off the landing)
        // and the NFL gets its 8 division chips. Archive max 471 + installed set, per DEVICE-CHECKOUT.md.
        // 473 = I, dashieKidsStaging: the head row centres its children and the title orders before the
        // week/division strip (John 10-24: "the NFL is too high", "heading text adjacent to the back
        // button"). Archive max 472 + installed set, per DEVICE-CHECKOUT.md.
        // 488 = VH, staging: Simple Cloud (HA-on per-tablet simple voice profile, John 11-16) + D-625 dialog
        // label reset. O allocated 488 (11-16; 489 spent by A, 490 reserved for KS).
        // 491 = VH, staging: Simple Cloud moved into the Voice & AI Setup picker as its top preset, main-page toggle
        // removed (John 11-16 correction). O allocated 491 (488 VH, 489 A spent; 490 reserved KS).
        // 492 = VH, staging: Simple Cloud description "Google Gemini with web search & pictures" (John 11-16).
        // O allocated 492 (491 VH spent; 490 reserved KS).
        // 493 = Y, staging: D-626 Control Center "Purchase Now" readable in dark mode on touch (cc5f4052c). O allocated
        // 493 (11-16; 492 VH spent; 490 reserved KS).
        // 494 = A, staging: the portrait bottom bar builds its page buttons from the strip's list (a/bottom-bar-views,
        // John 11-16). O allocated 494 (492 VH spent; 493 Y for D-626; 490 reserved KS).
        // 495 = A, staging: D-633 re-proof - the bar re-syncs when the shown pages change (8ffc45e4c). O allocated 495.
        // Merge of feature-voice (493) keeps 495: the declared code must be >= the highest SPENT (494, 495 both built).
        // The versionName LETTER is spent by a build too and must advance, never be reused (O, trap 509): de = vc492,
        // vc494 AND vc495 (a recorded collision; identify those by dex GIT_SHA), df = vc493. So this line takes dg.
        // 496 = Y, staging: D-627 Settings re-themed on a live dark flip (71a3fed4b). O allocated 496/dh (11-16).
        // 497 = Y, staging: D-627 v2, re-theme on the dark-mode PREF (2a7f8cd6d); 496 was v1 and failed on device. O allocated 497/di.
        // 498 = I, staging: phase 3 + favorite-levels Unit A/B device proof (O allocated 498/dj, 11-18).
        //       ALSO carries the a/theme-schedule merge (59fb549b6) — automatic holiday themes + timed
        //       Light/Dark — which NO built APK had before this one (checked: every archived apk sha
        //       fails `merge-base --is-ancestor 59fb549b6`). John asked to test both on 11-18.
        // 499 = A, staging/local: "Change today's theme" device proof (a/theme-today). O allocated 499/dk, 11-18.
        //       Spent by TWO builds at two shas — 49a137566 (proof) and 92e6a4340 (fixes); identify by dex GIT_SHA.
        // 500 = O, staging: the SELF-UPDATE cut for John's Mio tablets — the first staging sideload publish
        //       since the channel was retired 2026-09-14. O allocated 500/dl, 11-18.
        //       🔴 THE CODE MUST RISE FOR THE UPDATE TO FIRE AT ALL: the staging flavor polls
        //       sideload-latest-staging.json and installs only when the manifest's versionCode is HIGHER
        //       than the installed one (publish-sideload.sh header). vc498/vc499 are both spent by built
        //       APKs, so a republish at 498 would be a no-op on any tablet already holding one.
        // 501 = KS, Kids first release cut (1.0.1a, its own flavor line; 8a659cf69). Spent.
        // 502 = A, staging: family-tablet test build of Change today's theme + Light/Dark sync + the schedule
        //       following the CURRENT MainActivity (882556a4d, the kitchen-Kingtop timer bug). O allocated 502, 11-19.
        // ── merged from ks/kids-store-hardening (Kids line, 456-508) ──
        // 456 = KS, ks/kids-store-hardening: Dashie Kids STAGING cut at web 4cbfdbc8c - Today's red Now line + the Menu's lock
        // chip on Home (4cbfdbc8c), plus I's #10 rank half (3778a15c2, safe undeployed) and WE's family weather (0a6540ac0,
        // absent on a kid host), both vouched. Staging only (D-391 gate). O allocated 10-21 (sweep max 455; 1.1.9bz on no ref).
        // 457 = O, a Kids staging cut from ks/kids-store-hardening 776eb1549 (detached worktree) for John's own Fire review.
        // 458 = KS, ks/kids-store-hardening: Dashie Kids STAGING WALK cut at web f43991dea (dev head, O ruled 10-23: a walk
        // cut takes dev as-is; vouches are for SUBMISSION cuts). Carries W1 Back origin, W2 Sports out of store, W4 sign-in
        // card, D-434 report profile, D-441 outbound gate + openExternal, B10 delete account, the pro-facts stub, the
        // calendar game-card guard, U's 2 upload exclusions, and CL's Kids calendar (86cee2aa0, 7b7b70ae8). O allocated
        // 10-23 (sweep max 457; 459 reserved for W5).
        // 459 = reserved for W5 (O). 460 = KS: the R8 probe - dashieKidsStagingRELEASE (minified + shrunk, as the store
        // artifact is) at the SAME web set as vc458 (f43991dea), so the 18-leg walk runs under R8 on the staging backend.
        // 461 = KS: dashieKidsProdRelease flavor-identity probe. O allocated both 10-23. Neither is ever uploaded.
        // 462 = W5 (459 RELEASED UNUSED - O 10-23: installing 459 after 460 on the same package is a downgrade).
        // 462 = KS (O allocated 10-23): W5 one-kid skip + the Kids store privacy pass (Android 8fb56c813..772d66238) + web
        // 34732a39d (sign-in restyle, travel prefetch stub, calendar-write refusal, KIDBRIDGE census, CL's calendar).
        // 469 = KS (O allocated 10-23): Dashie Kids staging RELEASE (R8), web b76817f3f = vc468 + hardware Back via
        // handleRemoteInput (5d804851f; vc468's dashieHandleBack was never called), the one Kids event sheet, the weather
        // High/Low + lone-tile fixes and the header band. Debug-key forced. vc468 installed + re-checked, archived.
        // 474 = KS (O allocated 10-25): the Kids STORE cut, both Kids flavors. D-492 Privacy policy + Terms on the Parents
        // page (4aac98373) + D-476 HA login log fix (36f694a27), web 967c5248d (D-492 listener, D-494, D-488, D-461 pairing,
        // Tasks/Rewards toggles, Leave by/Drive tiles, WE weather, LO location fix). Debug-key forced for the probe.
        // 475 = KS (O allocated 10-25, c25060f1d): D-512 Kids is not a browser - both Kids manifests drop the inherited
        // http/https + dashie:// filters, openExternal opens a browser never ours, DashieWebView refuses foreign native
        // loads, incoming URL intents DROP, Kids Back off-origin -> kid entry. Web assets unchanged (967c5248d). Proving cut.
        // 476 = KS (O allocated 10-27, sweep 223/223 refs, control e815193c8 read 475): the Dashie Kids Play STORE DEBUT
        // (submit 11-06). versionName 1.0.0 is John's choice (O 10-27): Kids is its own app and listing, so its line starts
        // at 1.0.0 - it reads backwards next to 1.1.9cn, which is why a build is named by package + dex sha, never this.
        // Carries D-530 entry PIN (2113bef39), the Parents/Settings regroup (76c07b5b7), D-535 (c5dd71d0a) and D-545
        // PIN change asks the current PIN (e815193c8). Declared before the freeze; the comment is re-read at the 11-04 cut.
        // 501 = KS (O allocated 11-19; high-water 500 = O's 4ec69db93): the Kids FIRST RELEASE strip-down (John 11-19:
        // no Home, menu = My tasks / My rewards / Calendar / Parents, no kid lock, Settings without Bedtime + Screen, Exit
        // with no subtext; 43399d46d + web 2bc1716bd, both sets e2b1222ed). Pre-release letter per John 09-09.
        // 502 = KS (O allocated 11-19 after 501 spent): John 11-19 on vc501 - menu tiles centred vertically, and the
        // calendar summary says what the kid sees (web f5892a78d, Kotlin 8007fd201, sets 71527e39a).
        // 503 = KS (O allocated 11-19, verified unspent on all branches; 502 was double-allocated by O, also on
        // feature-voice): John 11-19 on vc502 - My stuff redraws when a kid's permissions reload (the Calendar tile), a
        // short tile row is centred, and the menu logo is 20% larger. Web 34ac2bdbf on ks/kids-503-web.
        // 506 = KS (O allocated 11-20, measured free): C - Parents closes when the app leaves the screen and one PIN at the
        // door (John 11-20: "we don't need a second PIN"; KidsParentsCloseOnLeave + KidsParentsLinkPass), plus the iPad's
        // Parents copy/order half A in the shared web. Web ks/kids-503-web f971cb297 (19517c2f6 + 268ae3373 + 3554d2215 +
        // 00eecea6b). Fire legs owed; NOT a store cut (O: John's word separately).
        // 508 = KS (O allocated 11-20, measured free: -S"versionCode = 508" 0; 507 = O's family staging build): PIN at
        // sign-in (John 11-20: "a PIN should be set when the kid app is logged into" - kid-pin-setup.js, asks only on a
        // confirmed absence), the queued-cloud-write answer (O ruling (c): Change PIN says "Saved on this tablet..."), and
        // U's shared web PIN pad. Web ks/kids-508-web fb810e99d. Fire legs owed; NOT a store cut.
        // 🔑 TWO VERSION LINES (O ruling 11-21, KS merge ks/merge-kids-into-fv): defaultConfig below is the FAMILY line.
        // Dashie Kids (dashieKidsStaging / dashieKidsProd) declares its OWN versionCode/versionName in its flavor blocks
        // (KIDS_VERSION_CODE / KIDS_VERSION_NAME, below). The Kids entries in the ledger above (456-508) are THAT
        // counter, not this one. Two counters, BOTH allocated by O; uniqueness is per applicationId (.kids / .kids.staging
        // vs the family ids), so Kids 508 and a family 508 cannot collide on any store. 🔴 A future reader: do NOT read
        // the Kids numbers above as spent on THIS counter, or this one as spent on Kids.
        // ✅ VERIFIED 11-21 (KS), merged manifests from processXxxManifest at 76814d6e9: dashieKidsStagingDebug
        // .kids.staging 508 "1.0.1f-kids-staging" · dashieKidsProdRelease .kids 508 "1.0.1f-kids" · CONTROL stagingDebug
        // .staging 502 "1.1.9dm-staging". Re-read it if this block moves: a silently-ignored override reads as done.
        // 509 = KS (O allocated 11-21, measured: -S"versionCode = N" over 509..520 = 0 hits on --all; versionName 1.1.9do =
        //       0 hits, 1.1.9dn = 507): family stagingDebug from ks/merge-kids-into-fv, for the B2 device leg of the
        //       checkFileSizes extraction (SettingsActivityChrome: immersive + slide in/out); device per O + John's word (the Kingtop
        //       ...116 grant was RETRACTED 11-21: John's own unit). Supersedes O's 507 / 1.1.9dn on this line.
        //       NOT a release. NEXT FREE on the FAMILY line: 510. (The Kids line is separate: KIDS_VERSION_CODE.)
        // 510 = I, staging: the SPORTS WIDGET TOGGLE device proof — the native row (SportsPageSchema
        //       widgetSection), the interceptor snap-back, and the layout removal. O allocated 510/do, 11-21;
        //       509 is KS's and 508 is the last archived Kids cut, so 510 was unspent (`git log --all -S`
        //       finds no declaration) and 511 is next free.
        //       ⚠️ THE SUITE WAS NOT GREEN AT THIS CUT, and O waived the literal condition knowingly:
        //       2 PRE-EXISTING failures, named and attributed, neither movable by this change —
        //       HolidayThemesStateTest (a positional cast into DisplayPageSchema, which this change never
        //       touches; already fixed on ks/merge-kids-into-fv by A's d911ad198 and simply not yet on
        //       feature-voice) and HouseholdPinChangeTest (the row 216 gate over BridgeHaliteSurface.kt +
        //       kid-tablet-boot.js). NOT "suite passed". The leg that covers this surface,
        //       AlphaSurfacesWiringPinTest, is 7/0 on BOTH flavors after the retarget in e4783fd46.
        // 523 = KS, 1.1.10 — the Phase 5 FAMILY STORE CUT (play / amazon / sideload, one code across all three, like
        //       vc428 for 1.1.9). O allocated 523 on 11-30; John chose the name 1.1.10 over 1.2.0 (via O, 11-30).
        //       521 / 522 are RESERVED for Dashie Kids Play / Amazon (KIDS_PLAY/AMAZON_VERSION_CODE), so the family line skips
        //       them. Verified free at stamp time: scripts/version-code-sweep.sh tops out at 520 (control: it finds
        //       ks/kids-store-hardening's known 520), and `git log --all -S"versionCode = 52N"` is 0 for 521-523 (control: 520 → 1).
        //       Built from feature-voice after e3d564bbb (kiosk bundles synced to web 1.1.5).
        // 525 = KS, 1.1.11 — SIDELOAD-ONLY quick cut carrying D-733 (017bac20b: update notification keyed on versionCode,
        //       not a one-way latch). O allocated 525 on 12-01 (`git log --all -S"versionCode = 525"` = 0; control 523 -> 2,
        //       524 -> 1). 524 is A's 1.1.9dq. Play and Amazon stay on 523 / 1.1.10.
        // 535 = X, 1.1.12a - INTERNAL device-proof build on x/release-1.1.12 (#27, #26, int #13 battery temp, D-720(d)
        //       kiosk mic). O allocated 535 on 12-10 after a version-code sweep (highest family code on any ref = 534).
        //       The sideload cut is built off feature-voice after O routes the mainline bump; a bare 1.1.12 takes a new code.
        // 536 = X, 1.1.12 - the RELEASE cut (#27, #26, #23, #24, int #13 battery temp, camera LAN address). O allocated
        //       536 on 12-10 (sweep max 535; -S"versionCode = 536" = 0, control 535 -> 2). John 12-10: "let's cut it".
        versionCode = 536
        // (merge of origin/feature-voice c4da4bf95 into ks/merge-kids-into-fv, KS 11-22: both ledgers kept; the value is
        //  fv's 510 because it is the higher spent code. ANY build off this merge takes >=512 from O: 510 is I's, and 511 was
        //  declared by A at 02d4a8e4b on a/d677-dark-precedence - a code is spent by DECLARATION, shipped or not.)
        versionName = "1.1.12"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // See gitStamp() above. `-dirty` means the tree had uncommitted changes at build time —
        // for a test build that is the common case, and it is exactly what you want to know when
        // a device behaves unlike the commit you believe is on it.
        buildConfigField("String", "GIT_SHA", "\"$buildGitSha\"")


        // Which EDITION this build is: "dashie" (paid, account, credits) or
        // "chickadee" (free HA edition — no account, no metered service).
        // Defined here so BuildConfig.EDITION exists for ALL flavors; the four
        // chickadee* flavors override it. NOTE this is NOT how implementations
        // are selected — source sets do that at compile time (see sourceSets
        // below). EDITION is for DROP: logging, diagnostics, and the rare
        // branch that legitimately needs to know at runtime.
        buildConfigField("String", "EDITION", "\"dashie\"")

        // Speaker ID (voice enrollment / "learn my voice") — dev-only for
        // now. false here so prod/firetv/amazon/sideload/release compile the
        // stub source set and ship NEITHER the 25 MB ResNet34 asset NOR the
        // ONNX Runtime dependency. Overridden true in local/staging, which
        // also add src/speakeridImpl + src/speakeridAssets (see sourceSets
        // below). Model fetched by scripts/fetch-speakerid-model.sh (not in git).
        buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "false")

        // 🧒 The kid tablet fast boot (the kid layer, the deferred-init postponement and the downloaded kid page).
        // John, 2026-09-30: "can we limit it to dev for now programmatically so we can continue to push prod APK
        // updates out without issue?" COMPILE-TIME on purpose: a pref can be flipped on a prod device (run-as, a
        // future settings row); a false constant cannot be turned on at all. false here, so every flavor, and any
        // flavor added later, is OFF; true only in local and staging below. Read in KidBootPreferences' accessors.
        buildConfigField("Boolean", "KID_FAST_BOOT_ALLOWED", "false")
        // 🧒 DASHIE KIDS (BW-STRUCTURE-dashie-kids-boot.md A1/A2, John 10-16: "additional builds. Should have dashie in the
        // name"). true ONLY in the dashieKids* flavors below. It turns on the APK-shipped kid bundle on the MAIN WebView
        // (KidAppBundleHolder, hooked above DashieWebViewClient's ALLOW_URL_CONFIG return, so it runs on every flavor and
        // this false is what keeps it inert) and makes the kid-tablet bit a build constant (KidBootPreferences).
        // Never together with KID_FAST_BOOT_ALLOWED: the fast layer has no dashboard to hand over to in Dashie Kids
        // (KidBootTest pins KIDS_APP ⇒ !KID_FAST_BOOT_ALLOWED per variant).
        buildConfigField("Boolean", "KIDS_APP", "false")
        // KIDS_STORE_BUILD (KS, O approved 10-18, KS-STRUCTURE-kids-v1-friends-exclusion-and-hosts-20261018.md §⑨ S5): the
        // ONE source for "is this the Dashie Kids STORE build". John 10-18: Talk to a Friend + mic/camera "Keep in staging
        // and remove from AppStore build". Readers: sync-kid-app (builds the store or staging web entry; THROWS if a kids
        // flavor lacks this field), KidsSurfaceGate's refusal, and KidAppAssetBundle.refuse()'s staging clause.
        // Not BUILD_CHANNEL: that names the update backend, a different question. true ONLY in dashieKidsProd.
        buildConfigField("Boolean", "KIDS_STORE_BUILD", "false")
        // S2 (VH 2026-10-12): a stored `dashie_cloud` STT runs the Gemini chain (key first, then credits). OFF by
        // default: it points at gemini-stt-stream, which prod does not have (SttProviderFactory "dead endpoint" trap).
        // ON only in flavors whose backend is staging. Keep the flag even after prod gets the function (O).
        buildConfigField("Boolean", "GEMINI_STT_ALIAS", "false")

        // 📡 Bluetooth for HA (the BLE scanner that feeds the Dashie HA integration).
        // ⚠️ NOTE THE INVERTED DEFAULT: every other flag in this block defaults FALSE and is
        // switched on per flavor. This one defaults TRUE, because the feature ships on local,
        // staging, amazon, sideload and firetv — Play is the ONE exception. Written this way so
        // adding a flavor later keeps the feature rather than silently losing it.
        // John, 2026-10-12: "our plan was to keep those permissions out of the playstore build
        // because i need time to make the video and we think it might be rejected this time".
        // COMPILE-TIME, matching KID_FAST_BOOT_ALLOWED's reasoning: a pref can be flipped on a
        // shipped device; a false constant cannot be turned on at all. That matters more here than
        // usual, because the prod manifest REMOVES the FGS permissions this service needs — so if
        // it could ever start on Play it would hit a SecurityException, not a degraded feature.
        buildConfigField("Boolean", "BLUETOOTH_HA_ENABLED", "true")

        // v3.0: Removed native SDK - now using pure Kotlin MFE + TFLite
        // No more CMake/NDK configuration needed!
        ndk {
            // Now supports both ARM32 and ARM64 since we removed native SDK dependency
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    // Release channel for the `sideload` flavor — picks which self-update
    // manifest a build follows. Pass -PreleaseChannel=beta to build a beta
    // sideload APK; defaults to the stable channel. (Play/Amazon use their
    // own store tracks for beta vs stable, so this only affects `sideload`.)
    val releaseChannel = (project.findProperty("releaseChannel") as String?) ?: "stable"

    // Product flavors for different environments
    flavorDimensions += "environment"
    productFlavors {
        create("local") {
            dimension = "environment"
            applicationIdSuffix = ".local"
            versionNameSuffix = "-local"
            resValue("string", "app_name", "Dashie (Local)")
            // Same as halite - user configures their own HA instance on first run
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            // Mirror halite: enable URL configuration + kiosk features
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Local dev proxy - local.dashieapp.com proxies to the local dev machine
            buildConfigField("String", "DASHIE_URL", "\"https://local.dashieapp.com\"")
            // Update backend: "play" (store In-App Updates), "sideload"
            // (self APK install), or "amazon" (Appstore deep-link).
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            // Distribution channel exposed to JS via DashieNative.getBuildChannel().
            // Only "sideload" hides the App Reviewer Access link on the login page.
            buildConfigField("String", "BUILD_CHANNEL", "\"local\"")
            // Supabase config - staging database for testing
            buildConfigField("String", "SUPABASE_URL", "\"https://cwglbtosingboqepsmjk.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImN3Z2xidG9zaW5nYm9xZXBzbWprIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2NDY4NjYsImV4cCI6MjA3MzIyMjg2Nn0.VCP5DSfAwwZMjtPl33bhsixSiu_lHsM6n42FMJRP3YA\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "true")
            buildConfigField("Boolean", "KID_FAST_BOOT_ALLOWED", "true") // kid fast boot: dev only (John, 2026-09-30)
            buildConfigField("Boolean", "GEMINI_STT_ALIAS", "true")   // staging backend has gemini-stt-stream (S2)
        }
        create("staging") {
            dimension = "environment"
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
            resValue("string", "app_name", "Dashie (Staging)")
            // Same as halite - user configures their own HA instance on first run
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            // Mirror halite: enable URL configuration + kiosk features
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://dev.dashieapp.com\"")
            // Update backend — staging is the sideload (self-install) testbed.
            buildConfigField("String", "UPDATE_BACKEND", "\"sideload\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"https://dashieapp.com/downloads/sideload-latest-staging.json\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"staging\"")
            // Supabase config - staging uses staging database
            buildConfigField("String", "SUPABASE_URL", "\"https://cwglbtosingboqepsmjk.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImN3Z2xidG9zaW5nYm9xZXBzbWprIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2NDY4NjYsImV4cCI6MjA3MzIyMjg2Nn0.VCP5DSfAwwZMjtPl33bhsixSiu_lHsM6n42FMJRP3YA\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "true")
            buildConfigField("Boolean", "KID_FAST_BOOT_ALLOWED", "true") // kid fast boot: dev only (John, 2026-09-30)
            buildConfigField("Boolean", "GEMINI_STT_ALIAS", "true")   // staging backend has gemini-stt-stream (S2)
        }
        create("prod") {
            dimension = "environment"
            // 🔴 PLAY ONLY: minSdk 24, while every other flavor inherits 23 from defaultConfig.
            // John, 2026-10-12: "that minimum is fine for playstore build as long as sideload
            // doesn't have that constraint" — and "I didn't change anything on play", so Play
            // enabled automatic protection on the account, we did not.
            // Play rejected 1.1.8 vc375 with "Play automatic protection requires a minimum SDK
            // version of 24 or higher. The uploaded App Bundle has a minimum SDK version of 23."
            // MEASURED: minSdk has been 23 since db2baf971 (initial project) and was 23 in the
            // SHIPPED 1.1.7 (e0c9fc88c), which reached Play PRODUCTION on 2026-10-01 — so nothing
            // on our side changed. ⚠️ Do NOT raise defaultConfig: sideload and amazon must stay at
            // 23, which is John's explicit condition. Amazon already ACCEPTED vc376 at minSdk 23.
            minSdk = 24
            // 🔴 PLAY ONLY: Bluetooth for HA is OFF, and src/prod/AndroidManifest.xml removes the
            // three permissions + the service node to match. Both halves are required: the manifest
            // keeps Play from seeing a Foreground Service permission set it has not been told about
            // (the 403 that blocked vc378), and this flag keeps the Settings row and the service
            // start out of reach so nothing can try to run a service the manifest no longer declares.
            // Gate: scripts/check-play-fgs-surface.py reads the BUILT artifact.
            buildConfigField("Boolean", "BLUETOOTH_HA_ENABLED", "false")
            // No suffix for prod - uses base applicationId
            resValue("string", "app_name", "Dashie")
            // Same as halite - user configures their own HA instance on first run
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            // Mirror halite: enable URL configuration + kiosk features
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://app.dashieapp.com\"")
            // Update backend — prod ships via Play (In-App Updates). The
            // manifest URL is reused for release-notes metadata only (vc
            // detection comes from Play's API). Same file the amazon
            // flavor uses since both ship the same release line.
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"https://dashieapp.com/downloads/amazon-latest.json\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"play\"")
            // Supabase config - production database
            buildConfigField("String", "SUPABASE_URL", "\"https://cseaywxcvnxcsypaqaid.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNzZWF5d3hjdm54Y3N5cGFxYWlkIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2MDIxOTEsImV4cCI6MjA3MzE3ODE5MX0.Wnd7XELrtPIDKeTcHVw7dl3awn3BlI0z9ADKPgSfHhA\"")
        }
        create("firetv") {
            dimension = "environment"
            applicationIdSuffix = ".firetv"
            versionNameSuffix = "-firetv"
            resValue("string", "app_name", "Dashie (Fire TV)")
            buildConfigField("String", "BASE_URL", "\"https://dashieapp.com/login\"")
            buildConfigField("String", "ENVIRONMENT", "\"firetv\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "false")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://dashieapp.com\"")
            // Update backend — firetv uses Play (no-op on non-Play devices).
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"play\"")
            // Empty Supabase config - not used in firetv (only Halite uses VoiceLicenseManager)
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
        }
        create("amazon") {
            dimension = "environment"
            // No suffix — same package as the Amazon Appstore listing so the
            // amzn:// update deep link targets the real Dashie listing.
            resValue("string", "app_name", "Dashie")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Update backend — Amazon Appstore distribution: detect via the
            // Dashie-hosted manifest, prompt, deep-link to the Appstore.
            buildConfigField("String", "UPDATE_BACKEND", "\"amazon\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"https://dashieapp.com/downloads/amazon-latest.json\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"amazon\"")

            // ── BACKEND: PROD by default, staging ONLY behind an opt-in flag ────────
            // 🔴 Row 124 (John: "staging test build for N is approved"), 2026-09-03.
            //
            // WHY THIS EXISTS: the amazon flavor is prod-pinned because it IS the store
            // build — but that makes the IAP server path untestable, because the IAP edge
            // functions live on staging and 404 on prod. Testing the purchase chain against
            // prod would instead require AMAZON_RVS_SANDBOX=true on PROD, which disarms the
            // very testTransaction guard that stops a sandbox receipt granting a real
            // subscription. So the backend moves, not the guard.
            //
            // 🔴 OPT-IN, AND THAT IS THE WHOLE SAFETY PROPERTY: an unflagged
            // `assembleAmazonRelease` — which is what the submission is cut from — is
            // byte-for-byte unchanged and still points at prod. Only an explicit
            // `-PdashieAmazonStagingBackend` moves it. There is no default, no env var and
            // no CI toggle that can drift.
            //
            // ⚠️ THE RISK THIS CREATES, stated where the next reader will see it: the
            // resulting artifact has the SAME package, signer and version as the store
            // build and is indistinguishable by eye. Submitting it would ship an app
            // talking to staging. Do not rely on the filename: `check-amazon-artifact.py`
            // asserts a submission artifact carries the PROD url and NOT the staging one.
            val amazonStagingBackend = project.hasProperty("dashieAmazonStagingBackend")
            if (amazonStagingBackend) {
                logger.lifecycle("⚠️  amazon flavor: STAGING BACKEND (-PdashieAmazonStagingBackend) — TEST BUILD, DO NOT SUBMIT")
                buildConfigField("String", "DASHIE_URL", "\"https://dev.dashieapp.com\"")
                buildConfigField("String", "SUPABASE_URL", "\"https://cwglbtosingboqepsmjk.supabase.co\"")
                buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImN3Z2xidG9zaW5nYm9xZXBzbWprIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2NDY4NjYsImV4cCI6MjA3MzIyMjg2Nn0.VCP5DSfAwwZMjtPl33bhsixSiu_lHsM6n42FMJRP3YA\"")
            } else {
                buildConfigField("String", "DASHIE_URL", "\"https://app.dashieapp.com\"")
                // Supabase config - production database
                buildConfigField("String", "SUPABASE_URL", "\"https://cseaywxcvnxcsypaqaid.supabase.co\"")
                buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNzZWF5d3hjdm54Y3N5cGFxYWlkIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2MDIxOTEsImV4cCI6MjA3MzE3ODE5MX0.Wnd7XELrtPIDKeTcHVw7dl3awn3BlI0z9ADKPgSfHhA\"")
            }
        }
        // 🔴 `sideload` IS A PRODUCTION BUILD. The name describes the DELIVERY channel, not the
        // backend: this flavor points at the production Supabase project (cseaywxcvnxcsypaqaid) and
        // `https://app.dashieapp.com`, so it reads and writes REAL customer households. It is not a
        // test build, and "I only installed the sideload" is not a reason it cannot have touched prod
        // data. Use `staging` for testing. (Owed note from the 1.1.9 cut record, added with vc405.)
        create("sideload") {
            dimension = "environment"
            applicationIdSuffix = ".sideload"
            versionNameSuffix = "-sideload"
            // Prod server + sideload self-update — a prod build that updates
            // itself via APK (Fire devices, pre-Amazon testing). The release
            // channel (-PreleaseChannel=beta|stable) picks which self-update
            // manifest it follows; beta and stable share the same package so
            // a device moves between them just by installing the other APK.
            val isBeta = releaseChannel == "beta"
            resValue("string", "app_name", "Dashie")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://app.dashieapp.com\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"sideload\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL",
                if (isBeta) "\"https://dashieapp.com/downloads/sideload-beta.json\""
                else "\"https://dashieapp.com/downloads/sideload-latest.json\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"sideload\"")
            // Supabase config - production database
            buildConfigField("String", "SUPABASE_URL", "\"https://cseaywxcvnxcsypaqaid.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNzZWF5d3hjdm54Y3N5cGFxYWlkIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2MDIxOTEsImV4cCI6MjA3MzE3ODE5MX0.Wnd7XELrtPIDKeTcHVw7dl3awn3BlI0z9ADKPgSfHhA\"")
        }

        // ── Chickadee edition ────────────────────────────────────────────────
        // Chickadee is the free, source-published HA edition: no account, no
        // credits, no metered service (BYOK or HA's own engines). Same codebase,
        // different edition — see dashieapp_staging/.reference/build-plans/
        // 20260731_CHICKADEE_INDEPENDENT_EDITION.md and 20260801_PHASE2B_*.md.
        //
        // PHASE 2b = SCAFFOLDING ONLY. These build and behave IDENTICALLY to the
        // Dashie flavors today: every file is still in main/ and src/chickadeeStub/
        // is empty. The commercial code moves out in 2c–2e.
        //
        // ⚠️ applicationId (a different BASE), not applicationIdSuffix — Chickadee
        // is a separate listing under its own id base. It is
        // IMMUTABLE once a store listing exists. (Product decision 2026-08-21: the
        // chickadee domain registration is being dropped; the reversed-domain
        // applicationIds deliberately stay — inert strings with no dependency on
        // any registration, and renaming would churn the frozen branch.) `namespace` deliberately stays
        // com.dashieapp.Dashie: it is module-level, not per-flavor, and all 712
        // Kotlin files declare packages under it. Disclosed in PROVENANCE rather
        // than "fixed" with a 712-file rename.
        //
        // Broadcast actions keep the com.dashieapp.Dashie.* literals. They are
        // identifiers, not addresses: every custom receiver is exported=false and
        // all 128 setPackage() calls use context.packageName, so a co-installed
        // Dashie + Chickadee stay isolated. (Verified 2026-08-01.)
        //
        // NOT here yet, deliberately: sttEngineFlavors membership (a behaviour
        // change + 242 MB of gitignored assets — rides the model-choice decision)
        // and a Chickadee release signing config (needed before the first release,
        // since a different applicationId means its own Play app-signing key).
        create("chickadeeDev") {
            dimension = "environment"
            applicationId = "org.getchickadee.chickadee.dev"
            versionNameSuffix = "-chickadee-dev"
            resValue("string", "app_name", "Chickadee (Dev)")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Account-free edition: no Dashie web root (O, extending John's 2026-08-03 credential
            // ruling to this field). Blank rather than omitted so BuildConfig still compiles for
            // shared main/ code. The main/ consumers are either gated on `showsDashboard` (never
            // true here) or made blank-SAFE — see MainBroadcastManager.dashieWebRootOrDrop, which
            // logs a loud DROP instead of building "/login" out of an empty root.
            buildConfigField("String", "DASHIE_URL", "\"\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"sideload\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"chickadee-dev\"")
            buildConfigField("String", "EDITION", "\"chickadee\"")
            // Account-free edition: no Supabase project, no anon key (John, 2026-08-02).
            // Blank rather than omitted so BuildConfig still compiles for shared main/ code;
            // the two main/ bridge readers are ALSO gated on EditionSeams.hasAccounts, because
            // blanking removes the value while the gate removes the counter that hands it out.
            // Same pattern the firetv flavor already uses.
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "false")
        }
        create("chickadeeProd") {
            dimension = "environment"
            applicationId = "org.getchickadee.chickadee"
            versionNameSuffix = "-chickadee"
            resValue("string", "app_name", "Chickadee")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Account-free edition — blank, same rationale as chickadeeDev above.
            buildConfigField("String", "DASHIE_URL", "\"\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"play\"")
            buildConfigField("String", "EDITION", "\"chickadee\"")
            // Account-free edition: no Supabase project, no anon key (John, 2026-08-02).
            // Blank rather than omitted so BuildConfig still compiles for shared main/ code;
            // the two main/ bridge readers are ALSO gated on EditionSeams.hasAccounts, because
            // blanking removes the value while the gate removes the counter that hands it out.
            // Same pattern the firetv flavor already uses.
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "false")
        }
        create("chickadeeAmazon") {
            dimension = "environment"
            // Same applicationId as chickadeeProd on purpose — different store,
            // same app identity. Mirrors Dashie's prod/amazon pair. One flavor
            // per device still applies (memory: sendspin_flavor_collision).
            applicationId = "org.getchickadee.chickadee"
            versionNameSuffix = "-chickadee-amazon"
            resValue("string", "app_name", "Chickadee")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Account-free edition — blank, same rationale as chickadeeDev above.
            buildConfigField("String", "DASHIE_URL", "\"\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"amazon\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"amazon\"")
            buildConfigField("String", "EDITION", "\"chickadee\"")
            // Account-free edition: no Supabase project, no anon key (John, 2026-08-02).
            // Blank rather than omitted so BuildConfig still compiles for shared main/ code;
            // the two main/ bridge readers are ALSO gated on EditionSeams.hasAccounts, because
            // blanking removes the value while the gate removes the counter that hands it out.
            // Same pattern the firetv flavor already uses.
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "false")
        }
        create("chickadeeSideload") {
            dimension = "environment"
            applicationId = "org.getchickadee.chickadee.sideload"
            versionNameSuffix = "-chickadee-sideload"
            resValue("string", "app_name", "Chickadee")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            // Account-free edition — blank, same rationale as chickadeeDev above.
            buildConfigField("String", "DASHIE_URL", "\"\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"sideload\"")
            // Chickadee's own self-update manifest — NOT dashieapp.com's. Empty:
            // no site serves one (2b ships no release channel, and the brand's
            // domain registration was dropped 2026-08-21); an empty URL disables
            // the self-updater.
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"sideload\"")
            buildConfigField("String", "EDITION", "\"chickadee\"")
            // Account-free edition: no Supabase project, no anon key (John, 2026-08-02).
            // Blank rather than omitted so BuildConfig still compiles for shared main/ code;
            // the two main/ bridge readers are ALSO gated on EditionSeams.hasAccounts, because
            // blanking removes the value while the gate removes the counter that hands it out.
            // Same pattern the firetv flavor already uses.
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"\"")
            buildConfigField("Boolean", "SPEAKER_ID_ENABLED", "false")
        }

        // ══ DASHIE KIDS ═══════════════════════════════════════════════════════════════════════════════════════
        // ADDED in this dimension, like chickadee* (John 10-16: no second dimension; "dashie" in the name). A separate
        // app: its own applicationId, so it installs beside Dashie. Kid-only page `kid/app.html` served from APK assets
        // on the real origin. NOT yet in this change (KS, staged): start URL (A2/A4), kid-bit seed before /login/, asset
        // copy of BW's dist/kid-app/apk/kid-app/, icon + white/orange splash, native trim, the 49 FLAVOR checks (A5).
        // 🔴 Updates: "play" + EMPTY manifest, so the in-app updater finds nothing. Inheriting staging/prod's manifests
        // would offer DASHIE's APK to a Dashie Kids install. Distribution is John's call, not decided here.
        create("dashieKidsStaging") {
            dimension = "environment"
            applicationId = "com.dashieapp.Dashie.kids.staging"
            versionCode = KIDS_VERSION_CODE      // the Kids line (O 11-21), not defaultConfig's family line
            versionName = KIDS_VERSION_NAME
            versionNameSuffix = "-kids-staging"
            resValue("string", "app_name", "Dashie Kids (Staging)")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://dev.dashieapp.com\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"staging\"")
            buildConfigField("String", "SUPABASE_URL", "\"https://cwglbtosingboqepsmjk.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImN3Z2xidG9zaW5nYm9xZXBzbWprIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2NDY4NjYsImV4cCI6MjA3MzIyMjg2Nn0.VCP5DSfAwwZMjtPl33bhsixSiu_lHsM6n42FMJRP3YA\"")
            buildConfigField("Boolean", "GEMINI_STT_ALIAS", "true")   // staging backend has gemini-stt-stream (S2)
            buildConfigField("Boolean", "KIDS_APP", "true")
            buildConfigField("Boolean", "KIDS_STORE_BUILD", "false")   // §⑨ S5: the store/staging web entry + refusals
        }
        create("dashieKidsProd") {
            dimension = "environment"
            applicationId = "com.dashieapp.Dashie.kids"
            versionCode = KIDS_VERSION_CODE
            versionName = KIDS_VERSION_NAME
            versionNameSuffix = "-kids"
            resValue("string", "app_name", "Dashie Kids")
            buildConfigField("String", "BASE_URL", "\"http://homeassistant.local:8123\"")
            buildConfigField("String", "ENVIRONMENT", "\"halite\"")
            buildConfigField("Boolean", "ALLOW_URL_CONFIG", "true")
            buildConfigField("int", "API_PORT", "2323")
            buildConfigField("String", "DASHIE_URL", "\"https://app.dashieapp.com\"")
            buildConfigField("String", "UPDATE_BACKEND", "\"play\"")
            buildConfigField("String", "UPDATE_MANIFEST_URL", "\"\"")
            buildConfigField("String", "BUILD_CHANNEL", "\"play\"")
            buildConfigField("String", "SUPABASE_URL", "\"https://cseaywxcvnxcsypaqaid.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNzZWF5d3hjdm54Y3N5cGFxYWlkIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTc2MDIxOTEsImV4cCI6MjA3MzE3ODE5MX0.Wnd7XELrtPIDKeTcHVw7dl3awn3BlI0z9ADKPgSfHhA\"")
            buildConfigField("Boolean", "KIDS_APP", "true")
            buildConfigField("Boolean", "KIDS_STORE_BUILD", "true")   // §⑨ S5: the store/staging web entry + refusals
        }
    }

    signingConfigs {
        // Play Store upload key — credentials live in ~/.gradle/gradle.properties (never committed).
        // Falls back to the debug keystore so contributors without the upload key can still produce
        // (non-publishable) release builds locally.
        create("release") {
            val uploadKeystorePath = (project.findProperty("DASHIE_UPLOAD_KEYSTORE_PATH") as String?)
            val uploadKeystoreFile = uploadKeystorePath?.let { file(it) }
            if (uploadKeystoreFile != null && uploadKeystoreFile.exists()) {
                storeFile = uploadKeystoreFile
                storePassword = project.findProperty("DASHIE_UPLOAD_KEYSTORE_PASSWORD") as String?
                keyAlias = project.findProperty("DASHIE_UPLOAD_KEY_ALIAS") as String?
                keyPassword = project.findProperty("DASHIE_UPLOAD_KEY_PASSWORD") as String?
            } else {
                storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    // Speaker-ID flavor split: local/staging compile the real ONNX-backed
    // implementation and bundle the model asset; every other flavor compiles
    // a same-API stub, so prod APKs carry no model, no ONNX natives, no code
    // path. The .onnx asset is NOT in git — run scripts/fetch-speakerid-model.sh
    // (build-install.sh preflights it); builds succeed without it (runtime
    // feature-detects the asset).
    sourceSets {
        val speakerIdFlavors = setOf("local", "staging")
        // DERIVED from the declared flavors, never restated. This was a
        // hardcoded list; a flavor added to productFlavors but forgotten here
        // got NEITHER speakeridImpl nor speakeridStub and failed with a
        // missing-symbol error pointing nowhere near the cause. Deriving it
        // makes that class of mistake impossible (CLAUDE.md seam rule: share
        // the first copy rather than hand-mirroring it).
        val allFlavors = productFlavors.map { it.name }
        for (flavor in allFlavors) {
            getByName(flavor).java.srcDir(
                if (flavor in speakerIdFlavors) "src/speakeridImpl/java"
                else "src/speakeridStub/java"
            )
        }
        for (flavor in speakerIdFlavors) {
            getByName(flavor).assets.srcDir("src/speakeridAssets/assets")
        }

        // Face wake / Google ML Kit (KS-STRUCTURE-kids-store-privacy-pass §5, D-D; IR-W7): every flavor EXCEPT the Dashie
        // Kids store build compiles the real detector; dashieKidsProd compiles a same-API stub, and the ML Kit dependency
        // below is added per flavor from the same set, so the store APK carries no face model or native lib. DERIVED, like
        // speaker-ID above: a new flavor gets the impl unless it is named here.
        val faceWakeStubFlavors = setOf("dashieKidsProd")
        for (flavor in allFlavors) {
            getByName(flavor).java.srcDir(
                if (flavor in faceWakeStubFlavors) "src/faceWakeStub/java" else "src/faceWakeImpl/java"
            )
        }

        // Edition split (Chickadee, phase 2b). Same impl/stub shape as
        // speaker-ID above: dashie flavors compile the commercial edition
        // sources, chickadee flavors compile same-API no-ops.
        //
        // BOTH DIRECTORIES ARE EMPTY IN 2b — this only establishes the seam so
        // 2c can move code into it one interface at a time with every commit
        // still compiling both editions.
        val chickadeeFlavors = allFlavors.filter { it.startsWith("chickadee") }.toSet()
        // D-516 (O 10-25): the Dashie Kids flavors take amazon's payment STUBS (credits + web subscribe below). Play Families
        // and Apple's Kids Category judge the ARTIFACT, and check-amazon-artifact.py found the subscribe QR, subscribe.html,
        // the plan prices and the credits QR in the vc475 Kids store APK while every Kids door to them was already refused.
        val kidsFlavors = allFlavors.filter { it.startsWith("dashieKids") }.toSet()
        for (flavor in allFlavors) {
            getByName(flavor).java.srcDir(
                if (flavor in chickadeeFlavors) "src/chickadeeStub/java"
                else "src/dashie/java"
            )
            // Edition RESOURCES, same axis. Commercial LAYOUTS were left in main/res when 2e/2f
            // moved their Kotlin to src/dashie/java — so the paywall dialogs still shipped
            // inside the Chickadee APK, inert but present, with copy like "Subscribe to Dashie"
            // sitting in resources.arsc. "No Dashie surface in the published tree" is a claim
            // about the ARTIFACT, and a layout is surface.
            //
            // Dashie-only: there is no chickadee/res stub counterpart and there must not be —
            // the point is that these layouts do not EXIST in that edition, not that they exist
            // and render blank. Nothing in chickadeeStub inflates them.
            if (flavor !in chickadeeFlavors) {
                getByName(flavor).res.srcDir("src/dashie/res")
            }

            // ── AMAZON IAP SEAM (2026-09-01, N) — impl on `amazon`, no-op everywhere else ──
        // Same shape as the speaker-ID impl/stub pair above, for the same reason: the
        // Appstore SDK is an `amazonImplementation` dependency, so it does not EXIST on
        // the other flavors, and a class cannot be overridden by source set. Code in
        // src/dashie (SubscribeUi, TrialExpiredOverlayManager — compiled by every
        // non-chickadee flavor) calls AmazonIapSeam without importing anything Amazon.
        //
        // 🔴 The stub is the side that must keep compiling for FIVE flavors; the impl is
        // the side that is easy to test by hand. So the risk is inverted from the usual:
        // build a NON-amazon flavor after touching this seam, not just the amazon one.
        for (flavor in allFlavors) {
            getByName(flavor).java.srcDir(
                if (flavor == "amazon") "src/amazonIapImpl/java"
                else "src/amazonIapStub/java"
            )
        }

        // ── CREDITS PURCHASE SURFACE (2026-09-04, N — John's call) ──────────────────
        // impl on every dashie-brand flavor EXCEPT amazon; a loud no-op stub on amazon.
        //
        // 🔴 WHY A SOURCE-SET SPLIT AND NOT (another) RUNTIME GATE. These surfaces were
        // ALREADY gated off on amazon, and the payment URLs were ALREADY stripped so R8
        // folds them out of the dex. The rejected artifacts still shipped
        // `dialog_credit_prompt` carrying the literal strings "Add Credits QR Code" and
        // "Scan with your phone to add credits." Amazon's Monetization policy forbids
        // directing customers to another payment method "including hyperlinks or QR code"
        // — and check-amazon-artifact.py's own header already says the sentence that
        // matters: a reachability argument is TRUE of the UI and FALSE of the artifact,
        // because the policy names the artifact. Gating describes doors; a scanner walks
        // the building. So the room comes out of the building on amazon.
        //
        // ⚠️ COMPLIANCE STRIP, NOT A BEHAVIOUR CHANGE: every entry point here was already
        // unreachable on amazon, so no amazon user loses anything.
        //
        // 🔴 AND SINCE 2026-09-10 IT IS ALSO PERMANENT BUSINESS POLICY, WHICH IS A STRONGER
        // AND LONGER-LIVED REASON THAN THE COMPLIANCE ONE ABOVE — read this before "restoring"
        // any of it. John, verbatim: "we should hide credit purchasing on Amazon. There isn't
        // enough margin for it to make sense to pay them."
        //
        // ⇒ **WE DO NOT SELL CREDITS ON AMAZON.** Amazon's cut makes credit packs uneconomic.
        // This is NOT "hidden until IAP is wired" and NOT "hidden until the policy is
        // re-read" — wiring Amazon IAP for credits would satisfy the compliance reason above
        // and STILL leave this one standing. If you are here because IAP now exists and you
        // are about to re-enable the credits surfaces on amazon: don't. It needs John's word,
        // not a compliance argument.
        //
        // 📌 SCOPE, ruled the same day: PURCHASE SURFACES AND PURCHASE INSTRUCTIONS ONLY.
        // The credit BALANCE, the "Dashie Cloud" section header and the auto-refill KILL
        // SWITCH stay on amazon (AccountPageSchema.creditsSection). A revocation control is
        // not a sale, and stripping the only device-side way to stop a recurring charge would
        // trade a margin win for a compliance regression. The alternative — removing the whole
        // credits concept from the amazon build — was costed (~60 lines) and rejected.
        //
        // 🔴 The stub is the side ONE flavor compiles and the impl is the side FIVE do, so
        // the usual risk is inverted twice over: build `amazon` after touching the stub,
        // and build a non-amazon dashie flavor after touching the impl.
        //
        // chickadee* flavors get NEITHER — they compile src/chickadeeStub instead of
        // src/dashie and have never had these classes.
        for (flavor in allFlavors) {
            if (flavor in chickadeeFlavors) continue
            if (flavor == "amazon" || flavor in kidsFlavors) {
                getByName(flavor).java.srcDir("src/creditsStub/java")
            } else {
                getByName(flavor).java.srcDir("src/creditsImpl/java")
                getByName(flavor).res.srcDir("src/creditsImpl/res")
            }
        }

        // ── WEB/STRIPE SUBSCRIBE QR SURFACE (2026-09-04, N — row 151, John's word "1 - yes") ──
        // impl on every dashie-brand flavor EXCEPT amazon; a loud DROP: stub on amazon.
        //
        // 🔴 WHY A THIRD SOURCE-SET SPLIT AND NOT A GATE. This surface was ALREADY
        // unreachable on amazon — SubscribeUi routes that flavor to the Amazon IAP dialog
        // and returns before touching it — and the artifact Amazon actually REJECTED for
        // monetization still shipped, verbatim:
        //
        //     dialog_subscribe_dashie.xml  "Scan with your phone to subscribe"
        //                                  "After completing purchase on your phone, tap
        //                                   Check Subscription below."
        //     SubscribeUi.kt:305           "No active subscription found. Complete
        //                                   checkout on your phone first."
        //
        // Amazon's Monetization policy forbids directing customers to another payment
        // method "including hyperlinks or QR code" and it names the ARTIFACT. A
        // reachability argument is true of the UI and false of the binary.
        //
        // ⚠️ THE MECHANICAL POINT worth keeping, because it is why the credits strip needed
        // a source set while AccountSettings.kt:218 did not: R8 folds
        // `BuildConfig.FLAVOR == "amazon"` (compile-time constant) and DROPS the dead
        // branch's literals — measured in the vc201 dex, both directions. It CANNOT fold
        // `PurchaseRouting.current()`, a runtime call. Guards that read the same in source
        // have opposite artifact outcomes; only the scanner can tell you which you have.
        //
        // ⚠️ COMPLIANCE STRIP, NOT A BEHAVIOUR CHANGE: no amazon user loses anything, and
        // src/amazon/res/layout/dialog_amazon_subscribe.xml — the COMPLIANT IAP path — is
        // deliberately untouched. Removing that would remove the way to pay.
        //
        // 🔴 Risk inverted exactly as for credits/speaker-ID: ONE flavor compiles the stub,
        // FIVE compile the impl. Build a non-amazon dashie flavor after touching the impl,
        // and `amazon` after touching the stub.
        //
        // chickadee* flavors get NEITHER — they compile src/chickadeeStub instead of
        // src/dashie, so SubscribeUi (the only caller) does not exist there.
        for (flavor in allFlavors) {
            if (flavor in chickadeeFlavors) continue
            if (flavor == "amazon" || flavor in kidsFlavors) {
                getByName(flavor).java.srcDir("src/subscribeWebStub/java")
            } else {
                getByName(flavor).java.srcDir("src/subscribeWebImpl/java")
                getByName(flavor).res.srcDir("src/subscribeWebImpl/res")
            }
        }

        // ── TRIAL UI: the trial-expired modal + the trial chip, with their two layouts (D-516, 2026-10-26, O ruling (d)) ──
        // impl on every dashie-brand flavor EXCEPT the Dashie Kids ones. amazon KEEPS it: there it sells through the
        // compliant IAP path (the same narrowing as R-6). Kids sells nothing (John 10-16), and three scans showed nothing
        // short of NOT COMPILING it gets it out of the Kids artifact:
        //   #5  a folded caller in EditionSeams: proguard-rules.pro:72 keeps halite.** WHOLE, the class stayed;
        //   #6  first-statement returns in every method: the bodies emptied, the listener lambdas (their own kept
        //       callables) and the layout stayed;
        //   #7  returns in every lambda + a Kids keep.xml tools:discard: the dex cleared, but the shrinker runs in SAFE
        //       mode here (getIdentifier + web content) and kept view_trial_expired "because it matches string pool
        //       constant view" - the discard lost, and the keep.xml itself shipped as a raw resource.
        // The stub's API is identical to the impl's; EditionSeams is shared, so a mismatch fails the Kids compile. The
        // layout's own test (TrialExpiredPromoButtonTest inflates it) moves with it to the impl-only test set below.
        for (flavor in allFlavors) {
            if (flavor in chickadeeFlavors) continue
            if (flavor in kidsFlavors) {
                getByName(flavor).java.srcDir("src/trialUiStub/java")
            } else {
                getByName(flavor).java.srcDir("src/trialUiImpl/java")
                getByName(flavor).res.srcDir("src/trialUiImpl/res")
                findByName("test" + flavor.replaceFirstChar { it.uppercase() })?.java?.srcDir("src/testTrialUiImpl/java")
            }
        }

        // UNIT TESTS, same edition axis — established 2026-08-06 (C3's rider).
            //
            // Why this is needed the moment any TESTED class moves into src/dashie: `src/test/`
            // is shared by every variant, but the edition dirs above are attached to each
            // flavor's MAIN source set. So a test that names a Dashie-only class compiles fine
            // on Dashie variants and fails to compile on chickadee* ones — the whole
            // chickadeeDev unit-test variant goes red, which is how a mechanical extraction
            // turns into "delete the test to get green".
            //
            // 🔴 That deletion is the failure mode this exists to prevent: the first class up
            // (`SupabasePhotoSource`) is covered by a REGRESSION test for a shipped crash fix
            // (SocketTimeoutException escaping getNextPhoto, 2026-05-28). Dropping it to satisfy
            // the compiler would silently un-cover a real crash.
            //
            // Derived from the declared flavors for the same reason as the loop above — a new
            // flavor must not silently miss its test source set.
            val testSourceSet = "test" + flavor.replaceFirstChar { it.uppercase() }
            findByName(testSourceSet)?.java?.srcDir(
                if (flavor in chickadeeFlavors) "src/testChickadeeStub/java"
                else "src/testDashie/java"
            )
        }

        // Dashie Kids BRAND resources (John 10-16: white splash with the orange logo). ONE shared dir for both kids flavors,
        // same reason as chickadeeBrand below: brand art is per BRAND, not per channel. Generated by
        // scripts/gen-dashie-kids-brand.py from main's art, plus one colour override (splash_background_color).
        // ⚠️ AMENDED 2026-11-10 (icon parity with iOS, John's rulings): the LAUNCHER ICON is NOT brand art - it is per
        // brand x CHANNEL (polarity = brand, a DEV/LOC band = channel), so it lives in each flavor's own default source
        // set (src/dashieKidsStaging/res, src/dashieKidsProd/res, src/staging/res, src/local/res, main) and NOT here.
        // That is still seam-safe: no mipmap set is hand-placed - all five are generated from the iOS icons by
        // dashieapp_staging scripts/gen-android-launcher-icons.py and gated by `npm run lint:launcher-icons`. Do not
        // move them back: a mipmap in this dir AND in a kids flavor dir is a merge duplicate, and this dir is shared.
        for (flavor in allFlavors.filter { it.startsWith("dashieKids") }) {
            getByName(flavor).res.srcDir("src/dashieKidsBrand/res")
        }

        // Chickadee BRAND resources — launcher icon, splash, brand colour.
        // ONE shared dir for all four Chickadee flavors rather than src/chickadeeDev/res +
        // three siblings: the branding is per-BRAND, not per-channel, and four copies of the
        // same mipmap set is the mirror shape standing rule 1 exists to stop.
        // Dashie flavors get nothing here and keep main/'s resources untouched.
        for (flavor in chickadeeFlavors) {
            getByName(flavor).res.srcDir("src/chickadeeBrand/res")
            // Chickadee ASSETS, same per-brand axis. Currently one file: the shell bundle built
            // with the account/session bridge stubbed out (John, 2026-08-02 — "no shell bridge in
            // chickadee"). It sits at the SAME asset path as main's, and a flavor source set wins
            // over main, so each artifact carries exactly one kiosk-shell.bundle.js.
            //
            // 🔴 This is an OVERRIDE mechanism, not a removal one — asset merging adds and
            // replaces, it cannot subtract. It works here because the file exists in both
            // editions and we are substituting it. It cannot remove the Dashie mark files that
            // live in main/assets; those would have to MOVE out of main/, which is a separate
            // change and deliberately not folded in here.
            getByName(flavor).assets.srcDir("src/chickadeeBrand/assets")
        }

        // sherpa-onnx on-device STT (dashieapp_staging build-plan
        // 20260728_SHERPA_STT_INTEGRATION_PLAN.md): JNI lib + dev models are
        // flavor-gated assets, NOT in git — run scripts/fetch-stt-models.sh.
        // No impl/stub java split needed: the providers feature-detect the
        // lib+assets at runtime, so all flavors compile the same code and
        // prod APKs simply carry no engine, no models.
        // 🔴 SPLIT 2026-08-04 (John's Shape A ruling): the ENGINE ships everywhere, the MODELS do
        // not. Previously both were gated to local+staging, which is why on-device STT was not
        // merely heavy in shipping builds — it was ABSENT from them, with no way to obtain it.
        //
        // Models stay dev-only because they are the ~219 MB; a user now downloads the one family
        // they want on demand (SttModelInstaller). John: "+51 MB is fine, just not +200."
        //
        // ⭐ MEASURED, and it is cheaper than the ruling assumed: this costs **22.5 MB**, not 51.
        // `libsherpa-onnx-jni.so` is the static-link build (see scripts/fetch-stt-models.sh) with
        // ONNX Runtime linked IN — verified: the binary has no `libonnxruntime.so` DT_NEEDED. The
        // separate 30 MB of `libonnxruntime.so` in dev APKs belongs to the Microsoft ORT AAR that
        // SPEAKER-ID uses, and speaker-ID is already dev-gated, so none of it ships here.
        //
        // ✅ BOTH arm64-v8a AND armeabi-v7a, since 2026-08-25 (a7c21608).
        //
        // 🔴 This comment previously read "arm64-v8a ONLY — upstream's static build has no
        // armeabi-v7a slice." That was FALSE and it was load-bearing: the tarball carries four
        // slices, and `scripts/fetch-stt-models.sh` was simply extracting one of them. The
        // 32-bit slice is a genuine peer (ELF 32-bit ARM EABI5, 16,110,348 B, ORT statically
        // linked — no libonnxruntime.so DT_NEEDED, same as arm64).
        //
        // Why the wrong note cost real money: EVERY device the "cheap HA dashboard" market
        // converts is 32-bit. Measured 2026-08-25 — Echo Show 5 (LineageOS) and the onn Full HD
        // stick both report `armeabi-v7a,armeabi` with NO 64-bit slice, so on-device STT could
        // not load on either, while the 48 MB model downloaded happily and reported "installed".
        // The failure mode was NOT the honest absence this note claimed: SherpaEngineLoader
        // caught the UnsatisfiedLinkError, but the model UI upstream of it still said installed.
        //
        // 📌 The durable lesson: `abiFilters` (line ~181) has listed both ABIs all along. The
        // gap was in the FETCH script, one file away — so a comment describing "what ships" was
        // written from the wrong artifact. Check what the extractor produces, not what the
        // build config permits.
        for (flavor in productFlavors.names) {
            getByName(flavor).jniLibs.srcDir("src/sttEngine/jniLibs")
            // Dashie's go2rtc fork (camera relay media), built by scripts/build-go2rtc.sh and gitignored like the STT engine.
            // Absent ⇒ the APK builds without it and the relay answers no_media (Go2rtcMedia.availableIn reads the zip).
            getByName(flavor).jniLibs.srcDir("src/go2rtcEngine/jniLibs")
            // 🔴 The silero VAD ships WITH THE ENGINE, not with the models (2026-08-04, after the
            // download lane was driven end to end on the Fire). It is 629 KB — 3% of the engine's
            // 22.5 MB — and without it sherpa falls back to the ENERGY endpointer, which needs
            // ~1200 ms of silence to close a turn where the neural one needs ~500 ms.
            //
            // That fallback is graceful and therefore invisible: a user who downloads a model gets
            // working speech that just feels sluggish, with nothing saying why. Leaving it in the
            // model source set would have degraded EXACTLY the lane the on-demand feature creates,
            // on every shipping flavor, for 0.6 MB. By John's own framing ("the engine ships
            // everywhere, the ~219 MB of models do not") the VAD is engine.
            getByName(flavor).assets.srcDir("src/sttVad/assets")
        }
        // 🔴 STAGING DROPPED 2026-08-04 (John: "delete & drop, with the check"). `local` is now the
        // ONLY flavor with bundled models; every other flavor — staging included — downloads on
        // demand.
        //
        // Why staging was wrong to bundle: the gating dates from the original sherpa scaffolding
        // (37c92462) and its recorded reason was "dev-only". Staging is NOT dev-only —
        // publish-sideload.sh runs assembleStagingDebug and publishes it to
        // dashieapp.com/downloads as the beta self-update release. So the ONE channel most likely
        // to surface a download problem was the one channel that could never reach the download
        // lane: `installable()` filters bundled families, correctly, so the row had no surface
        // there at all. The component/outcome trap at release level — a feature "verified" on a
        // channel that cannot execute it.
        //
        // ✅ THE UPGRADE PATH IS PROVEN, not assumed (s130, on the Fire, via the s129 TEST_INJECT
        // hook). An existing staging user updating into a bundle-less APK lands in exactly the
        // state this change creates — a selection pointing at a model that is no longer present —
        // and that state is loud and recoverable: nothing crashes, `[sherpa_moonshine_tiny]
        // available=false`, `W HaLocalStt: DROP: no local STT rung is available ... falling back
        // to the HA Assist pipeline for STT`, the row reads "download required (~42 MB)", and ONE
        // tap from there opens the download card. Voice keeps working via HA Assist meanwhile.
        //
        // Cost: −229 MB of the 374.9 MB staging artifact (61%), of which 43.6 MB was zipf20m,
        // deleted separately as dead payload.
        val sttModelFlavors = setOf("local")
        for (flavor in sttModelFlavors) {
            getByName(flavor).assets.srcDir("src/sttEngine/assets")
        }
    }

    // int8 model weights are already dense — deflate wastes build time and
    // forces decompress-on-load; stored-uncompressed lets ORT/sherpa stream
    // them straight from the APK (covers the speaker-ID .onnx too).
    androidResources {
        noCompress += listOf("onnx", "ort")
    }

    buildTypes {
        debug {
            // Feature flags for in-development features
            buildConfigField("Boolean", "MUSIC_PLAYER_ENABLED", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Feature flags
            buildConfigField("Boolean", "MUSIC_PLAYER_ENABLED", "true")

            // 🔴 OPT-IN, TEST ONLY (2026-09-06, N s8, O-approved) — `-PdashieAmazonDebuggable`.
            //
            // WHY IT EXISTS. An Amazon App Tester SANDBOX purchase cannot happen on a normal
            // release artifact. The SDK ANDs two conditions (disassembled from the shipped jar,
            // com.amazon.android.a): a DEBUGGABLE build AND the `debug.amazon.sandboxmode`
            // system property. Setting the property alone leaves it in Production Mode, where
            // getUserData/getProductData fail and both term buttons stay disabled — so the
            // purchase chain could never be observed end to end on a release build.
            //
            // WHY NOT `assembleAmazonDebug`. The debug type has no applicationIdSuffix and uses
            // the debug keystore, so installing it over the release slot needs an UNINSTALL —
            // data loss, and the tester's sign-in with it. Worse as evidence, too: debug sets
            // isMinifyEnabled=false, so it would step around the R8 keep-rule defect that was
            // the actual cause of this whole hunt. THIS keeps the release key (so `install -r`
            // needs no uninstall) and keeps minification (so the keep rule is still exercised).
            //
            // ⚠️ THE HAZARD, and it is row 124's: the flagged artifact has the SAME package,
            // signer and versionCode as the store build and is indistinguishable by eye. A
            // filename does not survive a tired evening, so the protection is a GATE — the
            // artifact gate refuses a submission artifact that is debuggable, RED against a
            // flagged build and GREEN against an unflagged one. Never submit a flagged build.
            if (project.hasProperty("dashieAmazonDebuggable")) {
                isDebuggable = true
                logger.lifecycle(
                    "⚠️  release: DEBUGGABLE (-PdashieAmazonDebuggable) — TEST BUILD, DO NOT SUBMIT"
                )
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // java.time (used by the voice agenda/calendar/sports renderers) is
        // API 26+. minSdk is 23, so without desugaring those cards throw
        // NoClassDefFoundError on API 23–25 devices (e.g. Fire OS 5 tablets).
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    // v3.0: Removed native SDK - no more CMake/NDK configuration needed!
    // Wake word detection now uses pure Kotlin MFE + TFLite

    // Rename APK for each build variant (includes flavor name)
    applicationVariants.all {
        val variant = this
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "Dashie-${variant.flavorName}-${variant.versionName}.apk"
        }
    }

    // gradle-play-publisher per-flavor overrides — only the prod flavor
    // publishes to Play. The others distribute through their own channels
    // (amazon → Amazon Appstore, sideload → dashieapp.com, staging /
    // local / firetv → internal ADB) and would error trying to find a
    // matching Play app entry, so disable them explicitly.
    playConfigs {
        register("amazon") { enabled.set(false) }
        register("sideload") { enabled.set(false) }
        register("staging") { enabled.set(false) }
        register("local") { enabled.set(false) }
        register("firetv") { enabled.set(false) }
    }

}

// ──────────────────────────────────────────────────────────────────
// gradle-play-publisher
// ──────────────────────────────────────────────────────────────────
//
// Automates uploads to Google Play Console. Replaces the manual
// "build AAB → log into Play Console → upload → fill in release notes
// → roll out" cycle with a single Gradle task.
//
// One-time setup (see .reference/PLAY_PUBLISHER_SETUP.md):
//   1. Create a Google Cloud service account
//   2. Download its JSON key
//   3. Save the key path in ~/.gradle/gradle.properties as
//      DASHIE_PLAY_PUBLISHER_KEY (NOT committed — it's a secret)
//   4. Add the service account email to Play Console with the
//      "Release Manager" role
//
// Usage:
//   ./gradlew publishProdReleaseBundle           # upload to default track
//   ./gradlew publishProdReleaseBundle -Ptrack=internal    # internal testing
//   ./gradlew publishProdReleaseBundle -Ptrack=production  # production
//
// Only the prod flavor publishes — amazon / sideload / staging / local
// are explicitly disabled below since they distribute through other
// channels (Amazon Appstore, dashieapp.com, ADB).
play {
    // Service account JSON — points to a file outside the repo (path
    // configured per-developer in ~/.gradle/gradle.properties). If the
    // property isn't set the plugin is effectively disabled (the
    // publishing tasks will fail with a clear "no credentials" error,
    // ordinary builds remain unaffected).
    val keyPath = (project.findProperty("DASHIE_PLAY_PUBLISHER_KEY") as String?)
    if (!keyPath.isNullOrBlank() && file(keyPath).exists()) {
        serviceAccountCredentials.set(file(keyPath))
    }

    // Default to Closed Testing track ("alpha" in Play API terms). Can
    // override via `-Ptrack=internal|production|...` on the CLI.
    val track = (project.findProperty("track") as String?) ?: "alpha"
    this.track.set(track)

    // Use the AAB upload path (not APK). Matches what we've been doing
    // manually — Play prefers AABs for new uploads.
    defaultToAppBundles.set(true)

    // Roll out at 100% of testers/users immediately. Override with
    // `-PuserFraction=0.1` for a staged rollout (e.g. 10% to production).
    val fraction = (project.findProperty("userFraction") as String?)?.toDoubleOrNull()
    if (fraction != null) {
        userFraction.set(fraction)
    }

    // Release notes — picked up from
    //   app/src/<flavor>/play/release-notes/<locale>/<track>.txt
    // if those files exist. Otherwise no release notes are sent and
    // Play Console keeps whatever's already there (or empty).
}

dependencies {
    // Backports java.time (and other Java 8+ APIs) to minSdk 23 — required by
    // isCoreLibraryDesugaringEnabled above so the voice renderers don't crash
    // on API 23–25.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("androidx.lifecycle:lifecycle-process:2.6.1")
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation("com.google.android.material:material:1.11.0")  // For DayNight theme support
    // play-services-auth REMOVED 2026-08-05 (A, s140). It had ZERO references in any
    // .kt/.java/.xml/manifest in any source set — Google sign-in on this app is done by the
    // WEBAPP, not natively — so it was linking a proprietary library into both editions for
    // nothing. Measured: −199 KB, clean-packaged on both sides (an incremental rebuild reads
    // LARGER, per the zipflinger orphaned-bytes finding; APK size after an incremental package
    // is not a measurement). Removing it also drops one of the three proprietary deps from the
    // AGPL-3.0 published tree (#25) — though note it was never the licence tension: `paho`
    // (EPL-1.0) is, and Chickadee genuinely needs it. See A-status s139.

    // Play In-App Updates — app-initiated update checks + flexible download/install.
    // Used by DashieUpdateManager so wall-mounted kiosks can self-update on the
    // refresh-scheduler's sleep window instead of relying on passive Play auto-update.
    implementation("com.google.android.play:app-update:2.1.0")
    implementation("com.google.android.play:app-update-ktx:2.1.0")

    // Baseline Profile support - enables ahead-of-time compilation of hot paths
    // ProfileInstaller compiles baseline profiles on first launch, reducing cold start time
    implementation(libs.androidx.profileinstaller)

    // Voice Assistant - Wake Word Detection (Kotlin MFE + TensorFlow Lite)
    // v3.0: Now using pure Kotlin MFE feature extraction + TFLite interpreter
    // No more native C++ SDK - works on both ARM32 and ARM64!
    implementation("org.tensorflow:tensorflow-lite:2.11.0")
    implementation("org.tensorflow:tensorflow-lite-support:0.4.3")

    // Speaker embeddings (WeSpeaker ResNet34) — local/staging ONLY, matching
    // the speakeridImpl source-set split above. Do not promote to a plain
    // implementation() without a plan for prod APK size (+~15 MB natives).
    // ── Amazon In-App Purchasing (2026-09-01, N) ────────────────────────────────
    // AMAZON FLAVOR ONLY. The 08-31 rejection was not a leaked payment link — every
    // layer measured clean — it was the model: Amazon's policy forbids charging for
    // in-app content without their IAP. So the amazon build gains a real purchase path
    // while every other flavor keeps Stripe and never carries this SDK.
    //
    // ⚠️ RUNTIME PREREQUISITE THAT THE BUILD CANNOT SEE: the Appstore SDK also needs
    // `app/src/main/assets/AppstoreAuthenticationKey.pem`, downloaded per-app from the
    // Developer Console. Without it the app COMPILES AND RUNS and IAP simply fails at
    // runtime — the same silently-absent-input class as the gitignored sherpa engine
    // that shipped missing in vc195. U6's artifact gate asserts the .pem is IN the APK
    // for exactly that reason; do not rely on noticing it by hand.
    "amazonImplementation"("com.amazon.device:amazon-appstore-sdk:3.0.9")

    "localImplementation"("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    "stagingImplementation"("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // microWakeWord - Native audio feature extraction (64-bit only)
    // Used by MicroWakeWordDetector as alternative wake word engine
    implementation(project(":microfrontend"))

    // Voice Assistant - WebRTC VAD for real-time silence detection (only webrtc module, excludes ONNX-based silero/yamnet)
    implementation("com.github.gkonovalov.android-vad:webrtc:2.0.10")  // >=2.0.10 ships 16 KB-aligned libvad_jni.so

    // Voice Assistant - OkHttp for Deepgram streaming WebSocket
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // bzip2 + tar, for on-demand STT model install (John's Shape A ruling, 2026-08-04).
    //
    // 🔴 Needed because upstream publishes the sherpa models ONLY as `.tar.bz2` — verified against
    // the k2-fsa release assets: `.tar.gz` and `.zip` both 404 — and Java/Android has no built-in
    // bzip2. The alternatives were to mirror or re-pack the models on a host WE control, and both
    // reintroduce a Dashie-controlled dependency into the delivery path of the account-free
    // edition. That is the independence constraint John already ruled on for the wake-word
    // manifest, so ~1 MB of decompressor is the cheap side of that trade — next to the 51 MB of
    // native libs already accepted.
    implementation("org.apache.commons:commons-compress:1.26.2")

    // Kotlin Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Edge Impulse - FFT library for MFE feature extraction
    implementation("org.apache.commons:commons-math3:3.6.1")

    // CameraX for visual motion detection
    val cameraxVersion = "1.4.0"  // >=1.4.0 ships 16 KB-aligned libimage_processing_util_jni.so
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")  // For PreviewView in motion wake settings

    // ML Kit Face Detection for face-based wake mode (bundled model, works offline on Fire tablets). Per flavor, NOT
    // the Dashie Kids store build (dashieKidsProd compiles src/faceWakeStub; the sourceSets split above, D-D).
    for (flavor in android.productFlavors.map { it.name }.filter { it != "dashieKidsProd" }) {
        "${flavor}Implementation"("com.google.mlkit:face-detection:16.1.7")
    }

    // RecyclerView for WiFi setup list
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // NanoHTTPD for Fully Kiosk-compatible REST API (Dashie Lite)
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // Eclipse Paho MQTT client for Home Assistant MQTT integration
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")

    // RootEncoder + RTSP Server for camera streaming (hardware-accelerated H.264)
    // Using 2.6.1 for compatibility with RTSP-Server 1.3.6 (flip implemented manually)
    implementation("com.github.pedroSG94.RootEncoder:library:2.6.1")

    // Coil for album artwork loading in music player
    implementation("io.coil-kt:coil:2.5.0")
    // Native theme overlay: animated GIF playback (ImageDecoder on API 28+, GifDecoder below).
    implementation("io.coil-kt:coil-gif:2.5.0")

    // Sendspin protocol — synchronized multi-room audio for Music Assistant
    // Ktor WebSocket client for Sendspin protocol transport
    implementation("io.ktor:ktor-client-okhttp:3.1.1")
    implementation("io.ktor:ktor-client-websockets:3.1.1")
    // kotlinx-serialization for Sendspin JSON protocol messages
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("com.github.pedroSG94:RTSP-Server:1.3.6")

    // ZXing for QR code generation (license activation)
    implementation("com.google.zxing:core:3.5.2")

    // AndroidX ExifInterface - more reliable EXIF reading than android.media.ExifInterface
    implementation("androidx.exifinterface:exifinterface:1.4.2")

    // metadata-extractor - robust EXIF/GPS reading that handles more formats than Android's ExifInterface
    implementation("com.drewnoakes:metadata-extractor:2.19.0")

    // Media3 ExoPlayer for native RTSP camera playback (hardware-accelerated decoding)
    // Used by dashie-camera-card to overlay native video on WebView for better performance
    val media3Version = "1.10.0"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    testImplementation(libs.junit)
    // JVM unit tests (Robolectric for Android stubs, MockWebServer for okhttp).
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}

// ─────────────────────────────────────────────────────────────────────────
// Settings-wiring gate (cross-repo)
// ─────────────────────────────────────────────────────────────────────────
// Runs the dashieapp_staging static check that catches broadcast-synced
// setting drift — e.g. the June 2026 displaySize bug, where a Kotlin
// ACTION_APPLY_* push (in MainBroadcastManager.kt) had no matching
// SETTINGS_KEY_MAP entry on the JS side, so the value never left the device.
// The Kotlin half of that JS↔Kotlin contract ships in THIS APK, so we
// validate before building any shippable (non-`local`) variant. The web half
// runs the same check in dashieapp_staging/deploy-to-dev.sh.
// See dashieapp_staging/js/data/settings/SETTINGS.md → "ACTION_APPLY_* broadcast".
//
// Resilience: the check is skipped (build proceeds) when the staging repo
// isn't present — so a machine without it checked out, or future CI, won't
// break. On the dev Mac (both repos present + node on PATH) it runs and a
// drift fails the build with a clear message. `local` builds are intentionally
// NOT gated so day-to-day iteration stays fast.
val checkSettingsWiring = tasks.register<Exec>("checkSettingsWiring") {
    group = "verification"
    description = "Validate JS↔Kotlin settings wiring (dashieapp_staging static check)"
    val script = File(
        System.getProperty("user.home"),
        "projects/dashieapp_staging/scripts/check-settings-wiring.mjs"
    )
    onlyIf { script.exists() }
    workingDir = rootDir
    commandLine("node", script.absolutePath)
}

tasks.matching {
    it.name.matches(Regex("(assemble|bundle)(Staging|Prod|Firetv|Amazon|Sideload).*"))
}.configureEach {
    dependsOn(checkSettingsWiring)
}
