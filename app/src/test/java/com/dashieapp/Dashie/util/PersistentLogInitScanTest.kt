package com.dashieapp.Dashie.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Trap 291: no unit test calls `PersistentLog.init(` except PersistentLogRule, so a THIRD caller cannot reintroduce the
 * order-dependent copy count. Comments and string literals are not calls: NativeRouteDropTest's comment and
 * StickyRestartRelaunchTest's `indexOf("PersistentLog.init(")` (a source-text check on MAIN code) must stay unflagged.
 */
class PersistentLogInitScanTest {
    companion object {
        private const val CALL = "PersistentLog.init("
        private const val ALLOWED = "PersistentLogRule.kt"

        /** Calls in [src] once comments and string literals (incl. raw strings) are blanked. */
        fun bareCalls(src: String): Int {
            val out = StringBuilder(src.length)
            var i = 0
            while (i < src.length) {
                when {
                    src.startsWith("//", i) -> { while (i < src.length && src[i] != '\n') i++ }
                    src.startsWith("/*", i) -> { val e = src.indexOf("*/", i + 2); i = if (e < 0) src.length else e + 2 }
                    src.startsWith("\"\"\"", i) -> { val e = src.indexOf("\"\"\"", i + 3); i = if (e < 0) src.length else e + 3 }
                    src[i] == '"' -> { i++; while (i < src.length && src[i] != '"') { if (src[i] == '\\') i++; i++ }; i++ }
                    else -> { out.append(src[i]); i++ }
                }
            }
            return Regex(Regex.escape(CALL)).findAll(out).count()
        }
    }

    @Test fun the_scanner_flags_a_call_and_not_a_comment_or_a_string() {
        assertEquals(1, bareCalls("fun t() { PersistentLog.init(ctx) }"))
        assertEquals(0, bareCalls("// must NOT call PersistentLog.init: it is process-wide"))
        assertEquals(0, bareCalls("/* PersistentLog.init(ctx) */ val x = 1"))
        assertEquals(0, bareCalls("val i = body.indexOf(\"PersistentLog.init(\")"))
        assertEquals(0, bareCalls("val s = \"\"\"PersistentLog.init(ctx)\"\"\""))
        assertEquals(1, bareCalls("val s = \"a \\\" b\"; PersistentLog.init(ctx)"))   // an escaped quote does not hide a call
    }

    @Test fun no_test_source_set_initializes_PersistentLog_outside_the_rule() {
        val roots = File("src").listFiles { f -> f.isDirectory && f.name.startsWith("test") }.orEmpty()
        assertEquals("test source sets found under ${File("src").absolutePath}", true, roots.any { it.name == "test" })
        val offenders = roots.flatMap { r -> r.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != ALLOWED }.toList() }
            .filter { bareCalls(it.readText()) > 0 }.map { it.path }
        assertEquals("bare PersistentLog.init( in a unit test: use PersistentLogRule", emptyList<String>(), offenders)
    }
}
