package com.dashieapp.Dashie.halite.bluetooth

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The scanner's FGS type (measured: 11 needs location off-screen; 14 needs it off-screen too once the scan restarts,
 * 10-06; but 14 refuses it on a start from the background, so a background start there takes connectedDevice only).
 */
class ForegroundTypeTest {
    private val cd = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    private val loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION

    @Test fun android_11_to_13_keep_location_wherever_started() {
        assertEquals(cd or loc, HaBleScannerService.foregroundType(30, inFront = true))
        assertEquals(cd or loc, HaBleScannerService.foregroundType(33, inFront = false))
    }

    @Test fun android_14_and_later_keep_location_when_started_from_the_front() {
        assertEquals(cd or loc, HaBleScannerService.foregroundType(34, inFront = true))
        assertEquals(cd or loc, HaBleScannerService.foregroundType(36, inFront = true))
    }

    @Test fun android_14_and_later_drop_location_on_a_background_start() {
        assertEquals(cd, HaBleScannerService.foregroundType(34, inFront = false))
        assertEquals(cd, HaBleScannerService.foregroundType(36, inFront = false))
    }

    @Test fun android_14_and_later_keep_location_on_a_background_start_with_all_the_time_location() {
        assertEquals(cd or loc, HaBleScannerService.foregroundType(34, inFront = false, backgroundLocation = true))
    }
}
