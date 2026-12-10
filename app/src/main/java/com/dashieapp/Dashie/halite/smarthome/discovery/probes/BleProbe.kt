package com.dashieapp.Dashie.halite.smarthome.discovery.probes

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Bluetooth LE listen for the scan window, handing each advert to [BleDecoders]. Only recognised sensors are emitted;
 * the rest are counted into [unrecognised] (logged by the scanner) so the page never lists phones and earbuds.
 *
 * The caller checks permission first ([com.dashieapp.Dashie.halite.smarthome.SmartHomeBle.canScan]); a scan started
 * without it throws, which [com.dashieapp.Dashie.halite.smarthome.discovery.SmartHomeScanner] logs as a DROP.
 * Bench history: the Fire heard 25 adverts/s unthrottled for hours with this scan mode (HC §15).
 */
class BleProbe(private val context: Context) : Probe {
    override val name = "ble"

    /** Distinct addresses heard that no decoder recognised. Read after [run] returns. */
    @Volatile var unrecognised = 0
        private set

    @SuppressLint("MissingPermission") // checked by SmartHomeBle.canScan before this probe is added
    override fun run(timeoutMs: Long, emit: (Finding) -> Unit) {
        val scanner = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner
            ?: run { Log.w(TAG, "DROP: BLE scan skipped — Bluetooth is off or absent"); return }
        val emitted = ConcurrentHashMap.newKeySet<String>()
        val unknown = ConcurrentHashMap.newKeySet<String>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val mac = result.device?.address ?: return
                if (mac in emitted) return
                val finding = BleDecoders.decode(toAdvert(mac, result))
                if (finding == null) { unknown += mac; return }
                unknown -= mac
                emitted += mac
                emit(finding)
            }
            override fun onScanFailed(errorCode: Int) { Log.w(TAG, "DROP: BLE scan failed code=$errorCode") }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        try { Thread.sleep(timeoutMs) } catch (_: InterruptedException) { }
        finally {
            runCatching { scanner.stopScan(callback) }
            unrecognised = unknown.size
        }
    }

    private fun toAdvert(mac: String, r: ScanResult): BleDecoders.Advert {
        val rec = r.scanRecord
        val mfr = buildMap {
            rec?.manufacturerSpecificData?.let { sa -> for (i in 0 until sa.size()) put(sa.keyAt(i), sa.valueAt(i)) }
        }
        val svc = buildMap {
            rec?.serviceData?.forEach { (uuid, bytes) ->
                // 16-bit SIG UUIDs sit in bits 32..47 of the 128-bit base form.
                put(((uuid.uuid.mostSignificantBits shr 32) and 0xFFFF).toInt(), bytes)
            }
        }
        return BleDecoders.Advert(mac, rec?.deviceName, r.rssi, mfr, svc)
    }

    companion object {
        private const val TAG = "SmartHomeScan"
    }
}
