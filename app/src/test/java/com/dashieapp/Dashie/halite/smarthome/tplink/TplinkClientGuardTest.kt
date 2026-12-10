package com.dashieapp.Dashie.halite.smarthome.tplink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 🔴 O condition 7 (tablet TP-Link structure, 10-26): device traffic never goes through `LocalHostsTrustingHttpClient`,
 * the lenient-trust client for a user's own HA. A comment can't hold that against a later edit that reaches for "the
 * client that already works for local hosts"; this source scan can. Positive control: the same scan DOES find the name in
 * the file that defines it, so a 0 below is a real 0 and not a scanner that matches nothing.
 */
class TplinkClientGuardTest {
    private val src = File("src/main/java/com/dashieapp/Dashie")
    private val name = "LocalHostsTrustingHttpClient"
    private fun hits(f: File) = f.readText().split(name).size - 1

    @Test fun no_tplink_source_names_the_lenient_client() {
        val dir = File(src, "halite/smarthome/tplink")
        val files = dir.listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue("the scan must actually read the package (found ${files.size} files)", files.size >= 6)
        val offenders = files.filter { hits(it) > 0 }.map { it.name }
        // TplinkTransports.kt names it in its WARNING comment; any use outside a comment line is the defect.
        val uses = files.flatMap { f -> f.readLines().filter { l -> name in l && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") }
            .map { "${f.name}: ${it.trim()}" } }
        assertEquals("code (not comment) naming $name in the TP-Link package: $uses", emptyList<String>(), uses)
        println("TPLINK_CLIENT_GUARD files=${files.size} comment_mentions=${offenders} code_uses=0")
    }

    @Test fun positive_control_the_scan_finds_the_name_where_it_is_defined() {
        val f = File(src, "util/LocalHostsTrustingHttpClient.kt")
        assertTrue("control file exists", f.exists())
        assertTrue("the scan finds the name in its own definition", hits(f) > 0)
    }
}
