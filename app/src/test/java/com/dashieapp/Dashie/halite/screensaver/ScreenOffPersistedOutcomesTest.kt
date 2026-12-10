package com.dashieapp.Dashie.halite.screensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D-276: each of the three screen-off outcomes must write a DISTINCT persisted line.
 *
 * 🔴 WHY THIS TEST EXISTS AND WHY IT CANNOT WAIT (O's argument, and it is the right one): before
 * D-276, absence of a marker meant NOTHING and everyone knew it. After D-276, absence will be read
 * as *"the screen-off worked"* — because that is what it was built to mean. So the fix converts an
 * acknowledged blind spot into a TRUSTED SIGNAL, and a trusted signal needs a test that fails when
 * it lies. A regression here is invisible: there is no screen to look at, the whole subject is a
 * record that exists so a human can decide something remotely.
 *
 * ⚠️ WHAT THIS TEST IS, STATED PLAINLY: it reads the SOURCE. `PersistentLog` is an `object` with
 * private state and no injection seam, and `turnOffScreenHardware()` takes no collaborators, so the
 * markers cannot be observed behaviourally without a refactor D-276 was explicitly not allowed to
 * make (no behavior, signature or caller change). ⇒ **it does NOT prove a marker fires at runtime.**
 * It proves the three branches each persist a distinct line, which is the regression actually feared:
 * someone edits this function and a marker quietly stops firing. The runtime half is a device check.
 * (Same shape as the repo's other source-reading JVM tests, e.g. SidebarStripConsumesInputTest.)
 */
class ScreenOffPersistedOutcomesTest {

    private val file =
        File("src/main/java/com/dashieapp/Dashie/halite/screensaver/ScreenHardwareController.kt")

    /**
     * The body of `turnOffScreenHardware`, brace-matched, **with comments stripped**.
     *
     * 🔴 STRIPPING IS LOAD-BEARING, NOT HYGIENE: this function's own KDoc contains the literal
     * `DROP:` (it explains the markers). An unstripped match would PASS on the comment alone while
     * every real marker had been deleted — a vacuous green indistinguishable from a true one.
     */
    private fun body(): String {
        val src = file.readText()
        val start = src.indexOf("fun turnOffScreenHardware(): Boolean {")
        assertTrue("turnOffScreenHardware() not found — the test's subject moved", start >= 0)
        var depth = 0
        var i = src.indexOf('{', start)
        val open = i
        while (i < src.length) {
            if (src[i] == '{') depth++
            if (src[i] == '}') { depth--; if (depth == 0) break }
            i++
        }
        return src.substring(open, i + 1)
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .replace(Regex("(?m)^\\s*//.*$"), "")
    }

    /**
     * 🔑 TRAP-13 LEG — the slice must have reached the real function. Without this, a bad slice
     * (empty, or the wrong function) makes EVERY assertion below pass vacuously, forever.
     * If this leg fails, treat the whole run as VOID rather than as a product defect.
     */
    @Test
    fun `CONTROL the slice really is turnOffScreenHardware`() {
        val b = body()
        assertTrue("slice implausibly short (${b.length} chars) — slicing is broken", b.length > 200)
        assertTrue("slice lacks lockNow — wrong function sliced", b.contains("DeviceAdminHelper.lockNow("))
        assertTrue("slice lacks the admin check — wrong function sliced", b.contains("DeviceAdminHelper.isActive("))
        // And prove the stripper actually strips, rather than silently doing nothing.
        assertTrue("comments were not stripped — a KDoc 'DROP:' can satisfy the legs below",
            !b.contains("THREE outcomes"))
    }

    @Test
    fun `the device-admin refusal is PERSISTED, not logcat-only`() {
        val b = body()
        assertTrue("the Device-Admin-inactive branch must persist a DROP: marker — logcat is gone " +
            "by the time anyone looks, which is the entire defect",
            b.contains("PersistentLog.warn") && b.contains("device_admin_inactive"))
    }

    @Test
    fun `a lockNow failure is PERSISTED and marked DROP`() {
        val b = body()
        assertTrue("a false return must persist a DROP: marker saying the screen did NOT switch off",
            Regex("DROP:\\s*SCREENOFF[^\"]*returned false").containsMatchIn(b))
    }

    @Test
    fun `the result is CAPTURED once and returned, never re-called`() {
        val b = body()
        assertEquals("lockNow() must be called EXACTLY once — a second call would lock twice " +
            "and would also mean the logged result is not the returned one", 1,
            Regex("DeviceAdminHelper\\.lockNow\\(").findAll(b).count())
        assertTrue("the captured value must be what is returned",
            Regex("val\\s+\\w+\\s*=\\s*DeviceAdminHelper\\.lockNow\\(").containsMatchIn(b))
    }

    /**
     * The headline: FOUR distinct persisted lines — one per OUTCOME (3) plus the ATTEMPT.
     *
     * 📌 This leg's first run failed, and it was the TEST that was wrong, not the code: I had
     * asserted three lines, conflating "outcomes" with "persisted lines". There are four, because
     * the attempt line is a progress marker, not an outcome — and it is deliberately kept, since it
     * is the only record that the path was ENTERED if `lockNow()` hangs or the process dies inside
     * it. Corrected to assert the real contract. Recorded because a test that is merely *green* on
     * its first run has told you nothing about whether it models the subject.
     */
    @Test
    fun `four DISTINCT persisted lines - one per outcome, plus the attempt`() {
        val b = body()
        val messages = Regex("PersistentLog\\.(?:info|warn)\\(\\s*\"SCREEN\"\\s*,\\s*\"([^\"]*)\"")
            .findAll(b).map { it.groupValues[1] }.toList()
        assertEquals("expected 3 outcomes + 1 attempt — found ${messages.size}: $messages",
            4, messages.size)
        assertEquals("every line must be DISTINGUISHABLE; before D-276 the failure and the success " +
            "were byte-identical, which is the whole defect", 4, messages.toSet().size)

        // Exactly one ATTEMPT, and it must not read as an outcome — that wording WAS the defect.
        val attempts = messages.filter { it.contains("calling lockNow()") }
        assertEquals("exactly one attempt line: $messages", 1, attempts.size)
        assertTrue("the attempt line must mark itself as an attempt: ${attempts[0]}",
            attempts[0].contains("ATTEMPT"))

        // And one line per outcome, each identifiable on its own.
        assertEquals("one line for the device-admin refusal", 1,
            messages.count { it.contains("device_admin_inactive") })
        assertEquals("one line for the lockNow failure", 1,
            messages.count { it.contains("returned false") })
        assertEquals("one line for the lockNow success", 1,
            messages.count { it.contains("returned true") })
    }
}
