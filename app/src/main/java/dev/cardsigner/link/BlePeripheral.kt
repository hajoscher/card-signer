package dev.cardsigner.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.util.Log
import java.util.UUID

/**
 * The phone as a Bluetooth LE peripheral for one session: it advertises [advertUuid] (made from
 * the scanned code), takes one computer, and moves whole messages (framed, see [frame]).
 *
 * The GATT table is the same every session: the service [Protocol.SERVICE] with
 * [Protocol.TO_PHONE] (the computer writes; long writes too, which browsers use for anything
 * larger than a packet) and [Protocol.TO_COMPUTER] (notifies the computer).
 * Everything runs on one thread. The caller holds the Bluetooth permissions.
 */
@SuppressLint("MissingPermission")
class BlePeripheral(private val context: Context, private val advertUuid: UUID, private val listener: Listener) {

    interface Listener {
        /** The computer connected and listens: the first message can go. */
        fun onReady()
        fun onMessage(data: ByteArray)
        /** [reason]: "bluetooth_off", "no_bluetooth", "advertise_failed", "disconnected", "send_failed". */
        fun onClosed(reason: String)
    }

    private val thread = HandlerThread("ble").apply { start() }
    private val handler = Handler(thread.looper)
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private var device: BluetoothDevice? = null
    private var ready = false
    private var closed = false
    private var pieceSize = 20 // until the MTU is known: 23 − 3
    private val reassembler = Reassembler()
    private val longWrite = LongWrite()
    private val queue = ArrayDeque<ByteArray>()
    private var sending = false
    private val afterSent = mutableListOf<() -> Unit>()
    private lateinit var toComputer: BluetoothGattCharacteristic

    fun start() = handler.post {
        val adapter = manager?.adapter ?: return@post close("no_bluetooth")
        if (!adapter.isEnabled) return@post close("bluetooth_off")
        val s = manager.openGattServer(context, callback) ?: return@post close("no_bluetooth")
        server = s
        val service = BluetoothGattService(Protocol.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(Protocol.TO_PHONE, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE),
        )
        toComputer = BluetoothGattCharacteristic(Protocol.TO_COMPUTER, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0).apply {
            addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        }
        service.addCharacteristic(toComputer)
        s.addService(service) // advertising starts in onServiceAdded
    }

    /** Sends one message (in pieces, one notification at a time). */
    fun send(message: ByteArray) = handler.post {
        if (closed) return@post
        queue.addAll(frame(message, pieceSize))
        pump()
    }

    /** Runs [action] once everything queued so far has gone out. */
    fun whenSent(action: () -> Unit) = handler.post {
        if (!sending && queue.isEmpty()) action() else afterSent += action
    }

    fun stop() = handler.post { close(null) }

    private fun advertise() {
        val advertiser = manager.adapter.bluetoothLeAdvertiser ?: return close("advertise_failed")
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // Only the session's UUID: no device name, nothing that follows the phone around.
        val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(advertUuid)).setIncludeDeviceName(false).setIncludeTxPowerLevel(false).build()
        advertiser.startAdvertising(settings, data, advertising)
    }

    private fun stopAdvertising() {
        runCatching { manager.adapter.bluetoothLeAdvertiser?.stopAdvertising(advertising) }
    }

    private fun pump() {
        if (sending || closed) return
        val piece = queue.removeFirstOrNull()
        if (piece == null) {
            val actions = afterSent.toList()
            afterSent.clear()
            actions.forEach { it() }
            return
        }
        val s = server ?: return
        val d = device ?: return
        sending = true
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            s.notifyCharacteristicChanged(d, toComputer, false, piece) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            toComputer.value = piece
            @Suppress("DEPRECATION")
            s.notifyCharacteristicChanged(d, toComputer, false)
        }
        if (!ok) close("send_failed")
    }

    private fun close(reason: String?) {
        if (closed) return
        closed = true
        stopAdvertising()
        runCatching { device?.let { server?.cancelConnection(it) } }
        runCatching { server?.close() }
        thread.quitSafely()
        if (reason != null) listener.onClosed(reason)
    }

    private val advertising = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            handler.post { debug("advertising failed: $errorCode"); close("advertise_failed") }
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            handler.post { if (status == BluetoothGatt.GATT_SUCCESS) advertise() else close("advertise_failed") }
        }

        override fun onConnectionStateChange(d: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> if (device == null) {
                        device = d
                        stopAdvertising() // one computer per session
                        debug("connected")
                    } else if (d != device) runCatching { server?.cancelConnection(d) }
                    BluetoothProfile.STATE_DISCONNECTED -> if (d == device) close("disconnected")
                }
            }
        }

        override fun onMtuChanged(d: BluetoothDevice, mtu: Int) {
            handler.post { if (d == device) { pieceSize = (mtu - 3).coerceIn(20, 512); debug("MTU $mtu") } }
        }

        override fun onCharacteristicWriteRequest(
            d: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            val ok = d == device && characteristic.uuid == Protocol.TO_PHONE && value != null &&
                if (preparedWrite) synchronized(longWrite) { longWrite.add(offset, value!!) } else offset == 0
            // A prepared write is answered with its offset and value, which the computer checks.
            if (responseNeeded) server?.sendResponse(
                d, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                if (preparedWrite) offset else 0, if (preparedWrite && ok) value else null,
            )
            if (ok && !preparedWrite) handler.post { if (!closed) reassembler.feed(value!!).forEach(listener::onMessage) }
        }

        override fun onExecuteWrite(d: BluetoothDevice, requestId: Int, execute: Boolean) {
            val value = synchronized(longWrite) { longWrite.finish() }
            val ok = d == device
            server?.sendResponse(d, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null)
            if (ok && execute && value != null) handler.post { if (!closed) reassembler.feed(value).forEach(listener::onMessage) }
        }

        override fun onDescriptorWriteRequest(
            d: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            val ok = d == device && descriptor.uuid == CCCD
            if (responseNeeded) server?.sendResponse(d, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null)
            if (ok && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) handler.post {
                if (!ready && !closed) { ready = true; listener.onReady() }
            }
        }

        override fun onNotificationSent(d: BluetoothDevice, status: Int) {
            handler.post {
                sending = false
                if (status != BluetoothGatt.GATT_SUCCESS) close("send_failed") else pump()
            }
        }
    }

    private fun debug(text: String) { if (dev.cardsigner.BuildConfig.DEBUG) Log.d("BlePeripheral", text) }

    companion object {
        /** Client Characteristic Configuration: the computer turns notifications on here. */
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
