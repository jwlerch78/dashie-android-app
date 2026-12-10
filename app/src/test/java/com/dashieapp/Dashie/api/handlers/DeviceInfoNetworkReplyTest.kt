package com.dashieapp.Dashie.api.handlers

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * D-377: the Dashie Kids STORE build's :2323 deviceInfo reply carries no SSID and no MAC. The family leg is the
 * control: the same reading, unchanged, so the store leg cannot pass against a reader that returned blanks anyway.
 */
class DeviceInfoNetworkReplyTest {

    private val reading = DeviceInfoHandler.NetworkInfo("192.168.1.20", "a4:b1:c2:d3:e4:f5", 80, "LerchHome", -52)

    // Mutation: drop the kidsStore check ⇒ the store leg reds; always blank ⇒ the control reds.
    @Test fun theStoreBuildBlanksSsidAndMacAndKeepsTheRest() {
        assertEquals(DeviceInfoHandler.NetworkInfo("192.168.1.20", "", 80, "", -52), DeviceInfoHandler.forReply(reading, kidsStore = true))
        assertEquals("CONTROL: every other flavor is unchanged", reading, DeviceInfoHandler.forReply(reading, kidsStore = false))
    }

    // Mutation: build the reply from getNetworkInfo() directly again ⇒ red.
    @Test fun theReplyIsBuiltFromForReply() {
        val src = File("src/main/java/com/dashieapp/Dashie/api/handlers/DeviceInfoHandler.kt").readText()
        assertEquals(1, Regex("""forReply\(getNetworkInfo\(\)\)""").findAll(src).count())
        assertEquals("getNetworkInfo() has no other caller", 2, Regex("""getNetworkInfo\(\)""").findAll(src).count())
    }
}
