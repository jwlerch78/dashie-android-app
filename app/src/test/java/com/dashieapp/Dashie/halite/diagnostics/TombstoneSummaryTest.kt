package com.dashieapp.Dashie.halite.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * Need 42 / row 203ⓐ — the abnormal-exit report must describe the crash the OS trace reports, not
 * the one we assumed. Needs 57/58/59 (X s3's measurement) and need 60 (the shared corpus).
 *
 * Every report was headed *"native crash in the WebView process (GPU/EGL driver SIGSEGV)"* while
 * the tombstone printed inside the same report said **SIGABRT** in 22 of 28 traced cases over one
 * week — wrong for ~79 % of the class it labelled, and it steered triage at a WebView/GPU bug the
 * evidence did not support.
 *
 * ## 🔴 Every fixture in this class is a REAL FILE, and that is the whole point (need 60)
 *
 * This suite has been wrong twice, in the same way, in one day:
 *
 * 1. `d10e2af9`'s fixtures were **synthetic text tombstones** written from the documented format.
 *    The parser matched **0 of 39** real reports and this suite was green throughout — a fixture
 *    that shares the implementation's premise cannot falsify it.
 * 2. `0f3b14c8`'s replacement `scrapedSamsung` fixture was **transcribed from a peer's status
 *    prose** describing the bytes. Its three-separate-lines shape occurs **0 times in 53 real
 *    reports**, and the transcription silently cleaned up the second separator byte — which is
 *    need 57, the defect that put a leading `"` on 8 of 17 recovered messages.
 *
 * **The corrected rule: a fixture is copied from the system's own output, byte for byte. A
 * faithful summary of that output is still not the output.**
 *
 * So the inputs below are read from `src/test/resources/tombstones/`, which is a byte-for-byte copy
 * of the six `.txt` files in `dashieapp_staging/tools/crash-tombstone-fixtures/` — real tombstones
 * pulled out of prod by script, one per distinct shape in the week's 53 reports.
 *
 * ⚠️ **The copy is a MIRROR across two repositories, so it is GATED, not trusted** (the seam rule;
 * `JS_KOTLIN_CONTRACTS.md` row 112). The two implementations — this parser and X's
 * `replicate-parser.mjs`, which reads the staging originals — must go red together, and they can
 * only do that if they are reading identical bytes. [`the corpus is byte-identical to the staging
 * originals`] pins the sha256 of every file here; the same six constants are asserted on the other
 * side. Edit a fixture in one repo and that repo's suite goes red naming the file.
 */
class TombstoneSummaryTest {

    // ── The corpus. Names and hashes, not contents: nothing here is retyped.
    // `shasum -a 256` over both copies, 2026-09-07 — verified equal at the moment of the copy.
    private val corpus = mapOf(
        "sigabrt-sp-race-concatenated.txt" to
            "e93e9e79855769dbca4483df9d716c04b571bc32df1f10144166e636c4e5c427",
        "sigabrt-gpu-fault-concatenated.txt" to
            "83118e27a668709abf49e2eb10366a01a835f5b411bc0a3d693bc25fd6660e23",
        "sigabrt-no-message-threadname-follows.txt" to
            "a0e351a4f1afc494dba9e7a20d906b973956679243b2b6782a04f5c3680b98e7",
        "sigabrt-no-message-pixelbook.txt" to
            "f4af5aac46a2a81a4f16be5527cf0a037726db08c32af828a3b761cc18a4d65e",
        "sigsegv-cause-not-abort-message.txt" to
            "985915749ab20ecb55dfa3dfbf6496798cfbf0f5613c7002263194cc07062e49",
        "anr-no-signal.txt" to
            "166148b57cb1d4a1a134e74426e1b430a889386075e2416bf7ce86984a345314",
    )

    /**
     * The trace bytes, with X's leading `#` provenance header removed and NOTHING else touched.
     *
     * The header is the annotation wrapped around the specimen (which report, which device, that
     * it was copied by script), not part of the OS trace — and this parser's own contract is that
     * it reads the TRACE, never a document that merely contains one. Only the LEADING contiguous
     * `#` block is dropped, so an ANR's `#00 pc …` frames deeper in the file survive.
     */
    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/tombstones/$name")
            ?.bufferedReader()?.readText()
            ?.lines()?.dropWhile { it.startsWith("#") }?.joinToString("\n")
            ?: throw AssertionError(
                "corpus file '$name' is missing from src/test/resources/tombstones/. It is the " +
                    "EVIDENCE, not a convenience — do not substitute a hand-written string for it."
            )

    /**
     * 🔴 The gate that makes need 60 real. Without it this class reads "some files that were once
     * a copy of the corpus", and the two implementations could drift apart silently — which is
     * half a gate, and half a gate recorded as a gate is worse than none.
     */
    @Test fun `the corpus is byte-identical to the staging originals`() {
        val md = MessageDigest.getInstance("SHA-256")
        corpus.forEach { (name, expected) ->
            val bytes = javaClass.getResourceAsStream("/tombstones/$name")?.readBytes()
                ?: throw AssertionError("corpus file '$name' is missing")
            val actual = md.digest(bytes).joinToString("") { "%02x".format(it) }
            md.reset()
            assertEquals(
                "$name has drifted from the staging corpus. Do NOT update this hash to make the " +
                    "test pass — re-copy the file, or if the corpus genuinely changed, update " +
                    "BOTH sides and X's replicate-parser.mjs together.",
                expected, actual
            )
        }
    }

    // ── The real shapes ────────────────────────────────────────────────────────────────────────

    /**
     * 🔴 NEED 57. Two separator bytes (`r` then `"`), and the old `.drop(1)` removed one — so this
     * message came back as `"sp<> assignment detected data race`, quote and all, on 8 of the 17
     * messages recovered from the week's reports. It is the first thing in every crash email's
     * subject line.
     */
    @Test fun `a message behind TWO separator bytes comes back clean`() {
        val s = summariseTombstone(fixture("sigabrt-sp-race-concatenated.txt"))
        assertNotNull("the real scraped shape must parse", s)
        assertEquals("SIGABRT", s!!.signalName)
        assertEquals("SI_QUEUE", s.codeName)
        assertEquals("sp<> assignment detected data race", s.message)
        assertTrue(
            "and no separator may survive into the headline: ${s.headline()}",
            !s.headline().contains("\"sp<>")
        )
    }

    /** The one-separator shape, which the old code did handle — the negative control for need 57. */
    @Test fun `a message behind ONE separator byte still comes back clean`() {
        val s = summariseTombstone(fixture("sigabrt-gpu-fault-concatenated.txt"))
        assertNotNull(s)
        assertEquals("SIGABRT", s!!.signalName)
        assertEquals("SI_QUEUE", s.codeName)
        assertEquals(
            "GVK_ERROR_DEVICE_LOST (RenderThread): Exception type 0x10001: GPU fault.",
            s.message
        )
    }

    /**
     * 🔴 NEED 58, direction 1 — a thread name must never be printed as the crash cause.
     *
     * The string under test is **harvested from the corpus at the exact position the fallback
     * reads**, not invented: `sigabrt-gpu-fault-concatenated.txt` carries `NanoHttpd Main` on the
     * line after the code line. No report reaches the fallback with it (the concatenated tail wins
     * first on every one that could), so there is nothing to copy as a whole-file fixture and a
     * hand-written one would be exactly the author-invented input this corpus exists to replace.
     * The predicate is therefore tested directly, against real bytes from that position.
     */
    @Test fun `a thread name is never accepted as a message`() {
        val lines = fixture("sigabrt-gpu-fault-concatenated.txt").lines()
        val codeIdx = lines.indexOfFirst { it.startsWith("SI_QUEUE") }
        val threadName = lines[codeIdx + 1].trim()

        assertEquals(
            "the corpus must still carry a space-bearing thread name at this position, or this " +
                "leg is testing nothing",
            "NanoHttpd Main", threadName
        )
        assertTrue("14 chars with a space — the OLD predicate accepted it",
            threadName.length >= 8 && threadName.contains(' '))
        assertTrue("…and the new one must not: $threadName",
            !threadName.looksLikeStandaloneMessage())
    }

    /**
     * 🔴 NEED 58, direction 2 — the control WITHOUT which "reject thread names" is satisfied by
     * rejecting everything. This fallback is the only way the 5 SIGSEGV reports get a cause.
     */
    @Test fun `a real standalone message is still accepted`() {
        assertTrue("null pointer dereference".looksLikeStandaloneMessage())

        val s = summariseTombstone(fixture("sigsegv-cause-not-abort-message.txt"))
        assertNotNull(s)
        assertEquals("null pointer dereference", s!!.message)
    }

    /**
     * 🟡 NEED 59 — a SIGSEGV has no abort message. The content at that position is the tombstone's
     * `cause` field, and heading it "Abort message" asserted something the signal does not have.
     */
    @Test fun `a SIGSEGV payload is labelled cause, not abort message`() {
        val s = summariseTombstone(fixture("sigsegv-cause-not-abort-message.txt"))!!
        assertEquals("SIGSEGV", s.signalName)
        assertEquals("SEGV_MAPERR", s.codeName)
        assertEquals("Cause", s.messageLabel)

        val headline = s.headline()
        assertTrue("the cause must still be reported: $headline",
            headline.contains("null pointer dereference"))
        assertTrue("but NOT as an abort message — a SIGSEGV has none: $headline",
            !headline.contains("Abort message"))
    }

    /** …while a SIGABRT keeps the label it has earned. The other half of need 59's control. */
    @Test fun `a SIGABRT payload is still labelled abort message`() {
        val s = summariseTombstone(fixture("sigabrt-sp-race-concatenated.txt"))!!
        assertEquals("Abort message", s.messageLabel)
        assertTrue(s.headline().contains("Abort message: sp<> assignment"))
    }

    /** Two real reports where there is genuinely no message — the answer must be null, not a name. */
    @Test fun `reports with no message yield no message`() {
        val binder = summariseTombstone(fixture("sigabrt-no-message-threadname-follows.txt"))!!
        assertEquals("SIGABRT", binder.signalName)
        assertEquals("SI_QUEUE", binder.codeName)
        assertNull("the next line is the thread name Binder:22150_B", binder.message)

        val chromebook = summariseTombstone(fixture("sigabrt-no-message-pixelbook.txt"))!!
        assertEquals("SIGABRT", chromebook.signalName)
        assertNull("the next line is the thread name Chrome_InProcGp", chromebook.message)
    }

    /** An ANR trace has threads but no signal line; it must not be described as a signal crash. */
    @Test fun `an ANR trace reports no signal`() {
        assertNull(summariseTombstone(fixture("anr-no-signal.txt")))
    }

    // ── The text form, and the guards ──────────────────────────────────────────────────────────

    /**
     * The TEXT form still exists (pre-Android-12, or `tombstone_proto_to_text`) and must keep
     * working. ⚠️ This one fixture is NOT from the corpus and cannot be: X measured **0 of 39**
     * real reports carrying this shape, so there is nothing in prod to copy. It is here as a
     * compatibility guard for older devices, and it is labelled as the synthetic input it is —
     * a green here says nothing about the shape that actually arrives.
     */
    private val textFormTombstone = """
        *** *** *** *** *** *** *** *** *** *** *** ***
        pid: 4511, tid: 4599, name: FinalizerWatchd  >>> com.dashieapp.Dashie <<<
        signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------
        Abort message: 'Fatal exception in FinalizerWatchdogDaemon: timed out after 10s'
    """.trimIndent()

    @Test fun `the pre-Android-12 text form still parses`() {
        val s = summariseTombstone(textFormTombstone)!!
        assertEquals("SIGABRT", s.signalName)
        assertEquals("SI_QUEUE", s.codeName)
        assertEquals("Fatal exception in FinalizerWatchdogDaemon: timed out after 10s", s.message)
        assertTrue(s.headline().contains("SIGABRT"))
        assertTrue("must NOT assert SIGSEGV for a SIGABRT crash", !s.headline().contains("SIGSEGV"))
    }

    /**
     * ⚠️ The trap that cost X two classification passes: the report's own boilerplate contains the
     * word SIGSEGV, so a document-wide match returns our own text and looks plausible.
     */
    @Test fun `prose containing the word SIGSEGV is not mistaken for a signal line`() {
        val boilerplate =
            "A native crash in the WebView process (GPU/EGL driver SIGSEGV) also lands here."
        assertNull(summariseTombstone(boilerplate))
    }

    @Test fun `no trace yields no summary, so callers keep their fallback`() {
        assertNull(summariseTombstone(null))
        assertNull(summariseTombstone(""))
        assertNull(summariseTombstone("   \n  "))
    }

    /** The code token must never be reported AS the message. */
    @Test fun `a bare code token is never mistaken for the message`() {
        val s = summariseTombstone("SIGABRT\nSI_QUEUE")!!
        assertEquals("SIGABRT", s.signalName)
        assertEquals("SI_QUEUE", s.codeName)
        assertNull("no message present — must be null, not the code token", s.message)
    }
}
