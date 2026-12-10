package com.dashieapp.Dashie.halite.diagnostics

/**
 * What the OS tombstone actually says, as opposed to what our report used to assert.
 *
 * ## Why this exists (need 42 / row 203ⓐ)
 *
 * Every abnormal-exit report was headed *"native crash in the WebView process (GPU/EGL driver
 * SIGSEGV)"* while the tombstone printed inside the very same report said **SIGABRT** — in 22 of
 * 28 traced native reports over one week (X s2 cont.19). So the headline was wrong for ~79 % of
 * the class it labelled, and it pointed triage at a WebView/GPU driver bug the evidence did not
 * support. The real signal and the abort message were sitting two lines below it the whole time.
 *
 * ⚠️ **Scope matters, and it is the trap X hit twice.** This parses the OS TRACE only — never the
 * whole report — because the report's own boilerplate contains the string `SIGSEGV`, so a
 * document-wide match reports the boilerplate back to you and looks entirely plausible. Callers
 * must pass `analysis.traceOrNull()`, not the assembled report.
 *
 * Pure and Android-free so it can be tested directly.
 */
internal data class TombstoneSummary(
    /** e.g. `SIGABRT`, `SIGSEGV`. Null when the trace carries no signal line (ANR traces). */
    val signalName: String?,
    /** e.g. `SI_QUEUE`, `SEGV_MAPERR`. Null when absent. */
    val codeName: String?,
    /**
     * The tombstone's free-text payload, unquoted. Null when absent.
     *
     * ⚠️ **It is not always an ABORT message, which is why this field is no longer called one**
     * (need 59, X s3's measurement of 53 real reports). Only SIGABRT carries an abort message; on
     * the 5 SIGSEGV reports the same position holds the tombstone's **cause** field
     * (`null pointer dereference`), and heading it *"Abort message"* asserted a thing a SIGSEGV
     * does not have. Same content, honest label — see [messageLabel].
     */
    val message: String?
) {
    /** True when the trace named a signal, i.e. we can describe the crash from evidence. */
    val hasSignal: Boolean get() = signalName != null

    /**
     * What to call [message] in a report. A SIGABRT has an abort message; every other signal's
     * payload at that position is the tombstone's cause field, and calling it an abort message
     * was need 59.
     */
    val messageLabel: String get() = if (signalName == "SIGABRT") "Abort message" else "Cause"

    /**
     * One line naming what the OS said, for the report headline. Never asserts a cause we have
     * not read — if the trace named no signal, the caller falls back rather than guessing.
     */
    fun headline(): String {
        val sig = signalName ?: return "native crash (the OS trace names no signal)"
        val code = codeName?.let { " ($it)" } ?: ""
        val payload = message?.let { "\n$messageLabel: $it" } ?: ""
        return "native crash — $sig$code$payload"
    }
}

// ── The TEXT form: `tombstone_proto_to_text` output, or pre-Android-12 devices.
// Kept because it is correct where it applies — but it matched 0 of 39 real reports (see below).
private val TEXT_SIGNAL_RE =
    Regex("""signal\s+\d+\s+\(([A-Z_]+)\)(?:,\s*code\s+-?\d+\s+\(([A-Z_]+)\))?""")
private val TEXT_ABORT_RE = Regex("""Abort message:\s*'([\s\S]*?)'""")

// ── The SCRAPED form, which is what actually arrives.
// A bare signal token alone on a line; the code token alone on the next.
private val BARE_SIGNAL_RE = Regex("""^\s*(SIG[A-Z]{2,})\s*$""")
private val LEADING_CODE_RE = Regex("""^\s*([A-Z][A-Z0-9_]{2,})""")

/**
 * Read the signal, code and abort message out of an OS tombstone.
 *
 * 🔴 **Two input shapes, and the one that matters is NOT the documented one.**
 *
 * On Android 12+, `ApplicationExitInfo.traceInputStream` yields a **binary protobuf**, and
 * `extractPrintableStrings` keeps the field VALUES while stripping the LABELS. So the text that
 * actually reaches us has no `signal 6 (SIGABRT)` and no `Abort message:` — X measured the week's
 * reports: **0 of 39** carry either form, while **39 of 39** carry a bare `SIGABRT`/`SIGSEGV`
 * token (the control that proves the query read the text). An earlier version of this function
 * matched only the text form and therefore returned null on **every real report**.
 *
 * Returns null when [trace] is null/blank, so callers keep their existing behaviour for the
 * reports that carry no trace at all (~a third of them).
 */
internal fun summariseTombstone(trace: String?): TombstoneSummary? {
    if (trace.isNullOrBlank()) return null

    // Prefer the text form when it is genuinely present — it is unambiguous.
    TEXT_SIGNAL_RE.find(trace)?.let { m ->
        return TombstoneSummary(
            signalName = m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() },
            codeName = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() },
            message = TEXT_ABORT_RE.find(trace)?.groupValues?.getOrNull(1)
                ?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    return scrapedSummary(trace)
}

/**
 * Parse the scraped-protobuf shape. Real examples, both from this week's reports:
 *
 * ```
 * SIGABRT                                     Samsung — message on its own line
 * SI_QUEUE
 * sp<> assignment detected data race
 *
 * SIGABRT                                     CP10_Pro — message CONCATENATED onto the code,
 * SI_QUEUErGVK_ERROR_DEVICE_LOST (RenderThread): Exception type 0x10001: GPU fault.
 * ```
 *
 * The stray `r` between `SI_QUEUE` and the message is a protobuf separator byte that survived as
 * a printable character — which is why the message cannot be taken as "the next line" alone.
 *
 * 🔴 **Both of the notes that used to be here were WRONG, and X s3's measurement of 53 real
 * reports is what corrected them. Kept visible rather than quietly replaced:**
 *
 * 1. *"the message is on its own line (Samsung)"* — that three-line shape occurs **0 times in 53
 *    real reports.** It was transcribed from a peer's *prose describing* the bytes while writing
 *    the commit whose lesson was "a fixture must come from the system under observation." A
 *    description of the data is one step further from it, not one step closer. The real corpus
 *    (`tools/crash-tombstone-fixtures/`, copied out of prod by script) is what these tests read now.
 * 2. *"it fails toward `null` — a missing message, never a wrong one"* — **false.** After the code
 *    token comes the first **thread name**, and the old `length >= 8 && contains(' ')` accepts
 *    `NanoHttpd Main`. See [looksLikeStandaloneMessage] for what actually bounds it.
 *
 * ⚠️ Signal and code extraction is safe (a bare token line is unambiguous). Message extraction is
 * shape-matched, now against **6 real shapes** rather than 2, and it degrades to signal-only
 * rather than asserting something unread.
 */
private fun scrapedSummary(trace: String?): TombstoneSummary? {
    val lines = trace!!.lines()
    val sigIdx = lines.indexOfFirst { BARE_SIGNAL_RE.containsMatchIn(it) }
    if (sigIdx < 0) return null

    val signalName = BARE_SIGNAL_RE.find(lines[sigIdx])!!.groupValues[1]

    // The code token is the leading uppercase run on the next non-blank line.
    val nextIdx = (sigIdx + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }
        ?: return TombstoneSummary(signalName, null, null)

    val codeMatch = LEADING_CODE_RE.find(lines[nextIdx])
        ?: return TombstoneSummary(signalName, null, null)
    val codeName = codeMatch.groupValues[1]

    // Anything after the code token on the SAME line is a concatenated message.
    val tail = stripSeparators(lines[nextIdx].substring(codeMatch.range.last + 1))

    val message = tail.takeIf { it.looksLikeConcatenatedMessage() }
        // Otherwise the message may be the next non-blank line — but that position usually holds a
        // THREAD NAME, so the bar there is much higher. See [looksLikeStandaloneMessage].
        ?: (nextIdx + 1 until lines.size)
            .firstOrNull { lines[it].isNotBlank() }
            ?.let { lines[it].trim() }
            ?.takeIf { it.looksLikeStandaloneMessage() }

    return TombstoneSummary(signalName, codeName, message)
}

/**
 * Strip the protobuf separator bytes sitting between the code token and a concatenated message.
 *
 * 🔴 **The count VARIES, which is need 57 and why "drop one char" was wrong.** Measured across the
 * corpus, all three real shapes:
 *
 * | real bytes | separators |
 * |---|---|
 * | `SI_QUEUErGVK_ERROR_DEVICE_LOST (RenderThread): …` | one — `r` |
 * | `SI_QUEUEr"sp<> assignment detected data race` | **two** — `r` then `"` |
 * | `SEGV_MAPERR@` | one — `@`, with no message behind it |
 *
 * The old `.drop(1)` handled the first and left a leading `"` on **8 of the 17** recovered messages
 * in the week's reports — visible in every crash email's subject line. X s3 reads the two bytes as
 * the protobuf tag (`0x72`) and the field's length byte (`0x22` = 34 = that message's length); that
 * mechanism explains what we see, but the rule below is derived from the bytes themselves and does
 * not depend on it being right.
 *
 * Positional drop FIRST, then strip a run: the tag byte is a lowercase letter, so a
 * `dropWhile { !isLetterOrDigit() }` alone would not remove it; the length byte varies and may be
 * any punctuation, so it cannot be dropped positionally.
 *
 * ⚠️ A leading SPACE means the message was space-separated, not byte-separated, so nothing is
 * dropped positionally — otherwise the first letter of a lowercase message would be eaten.
 */
private fun stripSeparators(raw: String): String =
    if (raw.startsWith(" ")) raw.trim()
    else raw.drop(1).dropWhile { !it.isLetterOrDigit() }.trim()

/**
 * Accept a message that was glued onto the code token. Nothing but a message appears in that
 * position — a thread name never does — so the bar is only "not another bare token".
 */
private fun String.looksLikeConcatenatedMessage(): Boolean = length >= 8 && contains(' ')

/**
 * Accept a message standing alone on the line AFTER the code token.
 *
 * 🔴 **That position normally holds a THREAD NAME, and the old shared predicate accepted several
 * of them** (need 58). My own KDoc claimed this path *"fails toward null — a missing message,
 * never a wrong one"*; it does not. `NanoHttpd Main` is 14 characters and contains a space, so
 * `length >= 8 && contains(' ')` would have printed a thread name as the crash cause — the same
 * failure class as the SIGSEGV/WebView headline this whole unit removed. It has not fired in the
 * wild (0 of 35: on every report that could reach it, the concatenated tail wins first), so this
 * is latent, not live.
 *
 * 📌 **16 is a fact about the OS, not a tuned threshold — do not "simplify" it back to 8.** Thread
 * names come from the kernel's `comm` field, capped by `TASK_COMM_LEN` at 15 characters. X s3
 * harvested every string at this position across all 35 traced reports: **17 distinct, every one
 * ≤ 15**, four of them containing a space (`AsyncTask #1`, `Okio Watchdog`, `NanoHttpd Main`,
 * `Signal Catcher`). The only genuine message there is `null pointer dereference` — 24 characters.
 * So the bound has a 9-character margin on both sides and is derived, not guessed.
 *
 * ⚠️ **Tightened, not deleted.** This fallback is load-bearing: it is the ONLY way the 5 SIGSEGV
 * reports get a cause at all. A predicate that rejected everything would satisfy "no thread names"
 * and lose them, which is why the test pins both directions.
 */
internal fun String.looksLikeStandaloneMessage(): Boolean =
    length >= MIN_STANDALONE_MESSAGE_LEN && contains(' ')

/** `TASK_COMM_LEN` is 16 including the NUL, so a thread name is at most 15 characters. */
private const val MIN_STANDALONE_MESSAGE_LEN = 16
