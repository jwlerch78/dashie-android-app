package com.dashieapp.Dashie.halite.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Bluetooth for HA, connections: carries out HA's connection requests with Android's own Bluetooth (GATT).
 *
 * The integration's client (`ble_connect.py`) sends each request over [HaBleChannel]; the answer goes back with
 * [reply], and notifications and unexpected disconnects with [emit]. Wire: `ble-connect-wire.json`.
 *
 * Android runs ONE GATT operation at a time per connection and drops a second one silently, so each connection
 * queues its operations and starts the next only when the previous one's callback arrives (or its timeout fires).
 * All state lives on one thread; GATT callbacks hop onto it.
 *
 * Handles are ours, not ATT handles (Android does not expose those for descriptors): a counter per connection, unique
 * across services, characteristics and descriptors, which is all bleak needs.
 *
 * Uses the pre-Android-13 GATT calls on purpose: they still work on 14, they exist on the Fire's 11, and Android 13+
 * calls the old callbacks as well as the new ones (overriding both would deliver every notification twice).
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_CONNECT (HaBleConnect.permitted); SecurityException is caught
@Suppress("DEPRECATION")
class HaBleGattBridge(
    private val context: Context,
    private val reply: (id: Int, ok: Boolean, result: JSONObject) -> Unit,
    private val emit: (JSONObject) -> Unit,
) {
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "HaBleGatt") }
    private val conns = HashMap<String, Conn>()

    private class Op(val id: Int, val kind: String, val req: JSONObject)

    private inner class Conn(val address: String) {
        var gatt: BluetoothGatt? = null
        var mtu = 23
        var connectId = -1            // >= 0 while connecting
        var userClosing = false
        var timer: ScheduledFuture<*>? = null
        var pending: Op? = null
        val queue = ArrayDeque<Op>()
        val byHandle = HashMap<Int, Any>()
        val handleOf = IdentityHashMap<Any, Int>()
    }

    val free: Int get() = MAX_CONNECTIONS - conns.size

    /** One request from HA. Runs on the bridge thread. */
    fun handle(req: JSONObject) = exec.execute {
        val id = req.optInt("id", -1)
        val op = req.optString("op")
        val address = req.optString("a").uppercase()
        if (op !in OPS) { Log.w(TAG, "DROP: unknown Bluetooth connection op '$op'"); return@execute fail(id, "unknown op $op") }
        try {
            when (op) {
                "connect" -> connect(id, address, req.optLong("timeout", 20_000))
                "disconnect" -> { conns[address]?.let { close(it, "requested") }; reply(id, true, JSONObject()) }
                "read", "readDesc", "write", "writeDesc", "notify" -> {
                    val c = conns[address]?.takeIf { it.connectId < 0 && it.gatt != null }
                        ?: return@execute fail(id, "not connected to $address")
                    c.queue.addLast(Op(id, op, req)); next(c)
                }
                else -> { Log.w(TAG, "DROP: unknown Bluetooth connection op '$op'"); fail(id, "unknown op $op") }
            }
        } catch (e: SecurityException) {
            fail(id, "needs the Bluetooth connect permission")
        }
    }

    /** The channel closed: HA has forgotten every connection, so drop them all. */
    fun closeAll(reason: String) = exec.execute { conns.values.toList().forEach { close(it, reason, notify = false) } }

    fun shutdown() { closeAll("stopped"); exec.shutdown() }

    private fun connect(id: Int, address: String, timeoutMs: Long) {
        conns[address]?.let { close(it, "reconnect", notify = false) }
        if (conns.size >= MAX_CONNECTIONS) return fail(id, "no free connection slot ($MAX_CONNECTIONS in use)")
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return fail(id, "no Bluetooth adapter")
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return fail(id, "bad address $address")
        val c = Conn(address).also { it.connectId = id; conns[address] = it }
        c.timer = exec.schedule({ if (c.connectId == id) { failConnect(c, "timed out after ${timeoutMs / 1000} s") } }, timeoutMs, TimeUnit.MILLISECONDS)
        c.gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        Log.i(TAG, "SMARTHOME_BLE_GATT connecting $address")
        emitSlots()
    }

    private fun failConnect(c: Conn, why: String) {
        val id = c.connectId
        c.connectId = -1
        Log.w(TAG, "SMARTHOME_BLE_GATT connect ${c.address} failed: $why")
        close(c, why, notify = false)
        fail(id, why)
    }

    private fun close(c: Conn, why: String, notify: Boolean = true) {
        c.userClosing = true
        c.timer?.cancel(false)
        runCatching { c.gatt?.disconnect(); c.gatt?.close() }
        c.gatt = null
        conns.remove(c.address)
        c.pending?.let { fail(it.id, "disconnected: $why") }
        c.queue.forEach { fail(it.id, "disconnected: $why") }
        c.pending = null; c.queue.clear()
        if (notify) emit(JSONObject().put("t", "ev").put("ev", "disconnected").put("a", c.address).put("reason", why))
        Log.i(TAG, "SMARTHOME_BLE_GATT closed ${c.address}: $why")
        emitSlots()
    }

    private fun next(c: Conn) {
        if (c.pending != null) return
        val op = c.queue.removeFirstOrNull() ?: return
        val gatt = c.gatt ?: return fail(op.id, "not connected")
        c.pending = op
        val h = op.req.optInt("h", -1)
        val started = when (op.kind) {
            "read" -> (c.byHandle[h] as? BluetoothGattCharacteristic)?.let { gatt.readCharacteristic(it) }
            "readDesc" -> (c.byHandle[h] as? BluetoothGattDescriptor)?.let { gatt.readDescriptor(it) }
            "write" -> (c.byHandle[h] as? BluetoothGattCharacteristic)?.let {
                it.writeType = if (op.req.optBoolean("rsp", true)) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                it.value = hexToBytes(op.req.optString("d")); gatt.writeCharacteristic(it)
            }
            "writeDesc" -> (c.byHandle[h] as? BluetoothGattDescriptor)?.let { it.value = hexToBytes(op.req.optString("d")); gatt.writeDescriptor(it) }
            "notify" -> (c.byHandle[h] as? BluetoothGattCharacteristic)?.let { startNotify(c, gatt, it, op.req.optBoolean("on", true)) }
            else -> false
        }
        if (started == null) return done(c, false, JSONObject().put("err", "no characteristic or descriptor with handle $h"))
        if (!started) return done(c, false, JSONObject().put("err", "Android refused ${op.kind} (busy or not allowed)"))
        if (c.pending !== op) return // finished synchronously (notify without a CCCD); the next op owns the timer now
        c.timer = exec.schedule({ if (c.pending === op) done(c, false, JSONObject().put("err", "${op.kind} timed out")) }, OP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    /** Subscribe: tell Android, then write the CCCD. A characteristic without a CCCD finishes at once. */
    private fun startNotify(c: Conn, gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, on: Boolean): Boolean {
        if (!gatt.setCharacteristicNotification(ch, on)) return false
        val cccd = ch.getDescriptor(CCCD) ?: run { done(c, true, JSONObject()); return true }
        cccd.value = when {
            !on -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        return gatt.writeDescriptor(cccd)
    }

    private fun done(c: Conn, ok: Boolean, result: JSONObject) {
        val op = c.pending ?: return
        c.pending = null
        c.timer?.cancel(false)
        if (ok) reply(op.id, true, result) else fail(op.id, result.optString("err", "failed"))
        next(c)
    }

    private fun fail(id: Int, why: String) = reply(id, false, JSONObject().put("err", why))

    private fun emitSlots() = emit(JSONObject().put("t", "ev").put("ev", "slots").put("free", free))

    private fun servicesJson(c: Conn, services: List<BluetoothGattService>): JSONArray {
        var next = 1
        return servicesJson(services) { o -> next++.also { c.byHandle[it] = o; c.handleOf[o] = it } }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = on(gatt) { c ->
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS && c.connectId >= 0) {
                if (!gatt.requestMtu(REQUESTED_MTU)) gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                if (c.connectId >= 0) failConnect(c, "GATT status $status")
                else if (!c.userClosing) close(c, "device disconnected (status $status)")
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = on(gatt) { c ->
            if (status == BluetoothGatt.GATT_SUCCESS) c.mtu = mtu
            if (c.connectId >= 0 && !gatt.discoverServices()) failConnect(c, "service discovery refused")
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = on(gatt) { c ->
            if (c.connectId < 0) return@on
            if (status != BluetoothGatt.GATT_SUCCESS) return@on failConnect(c, "service discovery GATT status $status")
            val id = c.connectId
            c.connectId = -1; c.timer?.cancel(false)
            val services = servicesJson(c, gatt.services)
            Log.i(TAG, "SMARTHOME_BLE_GATT connected ${c.address} mtu=${c.mtu} services=${services.length()}")
            reply(id, true, JSONObject().put("mtu", c.mtu).put("services", services))
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) =
            on(gatt) { c -> finish(c, status, ch.value) }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) =
            on(gatt) { c -> finish(c, status, null) }

        override fun onDescriptorRead(gatt: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            on(gatt) { c -> finish(c, status, d.value) }

        override fun onDescriptorWrite(gatt: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            on(gatt) { c -> finish(c, status, null) }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val value = ch.value?.copyOf() ?: ByteArray(0) // copy now: Android reuses the buffer
            on(gatt) { c ->
                val h = c.handleOf[ch] ?: run { Log.w(TAG, "DROP: notification from an unknown characteristic on ${c.address}"); return@on }
                emit(JSONObject().put("t", "ev").put("ev", "notify").put("a", c.address).put("h", h).put("d", HaBleStream.hex(value)))
            }
        }
    }

    private fun finish(c: Conn, status: Int, value: ByteArray?) {
        if (status == BluetoothGatt.GATT_SUCCESS) done(c, true, JSONObject().apply { value?.let { put("d", HaBleStream.hex(it)) } })
        else done(c, false, JSONObject().put("err", "GATT status $status"))
    }

    /** Hop onto the bridge thread with the connection this GATT belongs to (if it is still ours). */
    private fun on(gatt: BluetoothGatt, block: (Conn) -> Unit) = exec.execute {
        val c = conns[gatt.device.address.uppercase()]?.takeIf { it.gatt === gatt } ?: return@execute
        block(c)
    }

    companion object {
        private const val TAG = "HaBleGatt"
        /** Android allows ~7 concurrent GATT links; leave room for anything else on the tablet. */
        const val MAX_CONNECTIONS = 3
        private const val OP_TIMEOUT_MS = 10_000L
        private const val REQUESTED_MTU = 517
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun props(p: Int): List<String> = buildList {
            if (p and BluetoothGattCharacteristic.PROPERTY_BROADCAST != 0) add("broadcast")
            if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
            if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-without-response")
            if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
            if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
            if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
            if (p and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE != 0) add("authenticated-signed-writes")
            if (p and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS != 0) add("extended-properties")
        }

        /** The ops [handle] carries out; BleConnectWireContractTest pins them to the fixture's requests. */
        val OPS = setOf("connect", "disconnect", "read", "readDesc", "write", "writeDesc", "notify")

        /** Wire shape of a connect result's `services` (ble_connect.build_services); [handleFor] numbers each object. */
        fun servicesJson(services: List<BluetoothGattService>, handleFor: (Any) -> Int): JSONArray = JSONArray().apply {
            services.forEach { s ->
                put(JSONObject().put("u", s.uuid.toString()).put("h", handleFor(s)).put("c", JSONArray().apply {
                    s.characteristics.forEach { ch ->
                        put(JSONObject().put("u", ch.uuid.toString()).put("h", handleFor(ch)).put("p", JSONArray(props(ch.properties)))
                            .put("d", JSONArray().apply { ch.descriptors.forEach { d -> put(JSONObject().put("u", d.uuid.toString()).put("h", handleFor(d))) } }))
                    }
                }))
            }
        }

        fun hexToBytes(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
