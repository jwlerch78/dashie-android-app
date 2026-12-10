package com.dashieapp.Dashie.billing

import org.junit.Assert.fail
import java.io.File

/**
 * Shared reader for the SOURCE tests over the Amazon-IAP seam.
 *
 * ## Why these tests read source at all
 *
 * The Appstore SDK is an `amazonImplementation` dependency: it is not on the unit-test
 * classpath, it throws from statics, and there is nothing to inject. A JVM test that
 * "reproduces" an SDK failure here cannot be written honestly. What IS exactly checkable is
 * the invariant that was false when the defect shipped — so these tests pin source, and say
 * so rather than dressing up as behavioural tests.
 *
 * ## Why it is shared (standing rule 1)
 *
 * [AmazonIapStartupTest] and [AmazonIapRestoreWiringTest] both need "the body of this
 * function, with comments removed". The second copy of that would have been a hand-mirror of
 * the first, and the first already carries a scar worth not re-earning: without
 * [stripComments] a function's body runs to the next `fun` head and swallows the KDoc of the
 * function after it, so a test reports offenders that are prose. The row-211 legs would have
 * hit it twice as hard — their subject is `getPurchaseUpdates(false)`, a string this file's
 * neighbours discuss at length in comments precisely because it was the bug.
 */
object KotlinSourceProbe {

    /** Gradle runs unit tests from a working directory that has moved between setups, so try
     *  the three roots this repo has actually used rather than assuming one. */
    fun read(relativeToApp: String): String {
        val f = listOf(File(relativeToApp), File("app/$relativeToApp"), File("../app/$relativeToApp"))
            .firstOrNull { it.isFile }
        if (f == null) {
            fail("could not locate $relativeToApp from ${File(".").absolutePath}")
            return ""
        }
        return f.readText()
    }

    fun stripComments(src: String): String = src
        .replace(Regex("""(?s)/\*.*?\*/"""), "")
        .replace(Regex("""(?m)//.*$"""), "")

    /**
     * `fun name(` → the body text of that function, in declaration order, comments stripped.
     *
     * @param indent how deeply the declarations sit. 4 = members of a top-level `object`;
     *   8 = members of a nested `object : Listener {}` such as the seam's PurchasingListener.
     */
    fun functions(raw: String, indent: Int = 4): List<Pair<String, String>> {
        val src = stripComments(raw)
        val heads = Regex("""(?m)^ {$indent}(?:(?:private|override|internal)\s+)*fun\s+(\w+)""")
            .findAll(src).toList()
        return heads.mapIndexed { i, m ->
            val end = if (i + 1 < heads.size) heads[i + 1].range.first else src.length
            m.groupValues[1] to src.substring(m.range.first, end)
        }
    }

    /** The body of one function, or a failure that names it — never a silent empty string,
     *  which would make every assertion below it vacuously true. */
    fun body(raw: String, name: String, indent: Int = 4): String =
        functions(raw, indent).firstOrNull { it.first == name }?.second
            ?: fail("$name() has gone — update this test rather than deleting it").let { "" }
}
