package io.ather.pro.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Queue
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone-side GATT CLIENT — connects to the vehicle, discovers its services,
 * verifies the profile, subscribes in the fixed order Call -> Media -> Social
 * -> Voice, requests MTU 517, and writes payloads/commands through a retried
 * queue (Ather's CommandQueueManager: priority + normal lanes).
 */
class VehicleGattClientManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStateChanged: (state: ClientState, device: BluetoothDevice?) -> Unit,
    private val onPayload: (type: Int, dataJson: String) -> Unit,
    private val onCommand: (command: Int) -> Unit,
    private val onLog: (String) -> Unit
) {
    enum class ClientState { DISCONNECTED, CONNECTING, DISCOVERING, SUBSCRIBING, CONNECTED, PROFILE_MISMATCH }

    @Volatile private var gatt: BluetoothGatt? = null
    private val subscriptions = ArrayDeque<BluetoothGattCharacteristic>()
    @Volatile private var ready = false
    @Volatile private var awaitingMtu = false
    private var subscribed = false

    @Volatile private var mtu = 23
    @Volatile private var pending: CompletableDeferred<Int>? = null
    private data class Write(val type: Int, val bytes: ByteArray, val retriesLeft: Int = 3)
    private val writeQueue: Queue<Write> = ArrayDeque()
    private val writeMutex = Mutex()
    private val writing = AtomicBoolean(false)
    private var writeJob: Job? = null

    // ---------------------------------------------------------------- connect flow

    fun connect(device: BluetoothDevice) {
        disconnect()
        setState(ClientState.CONNECTING, device)
        // Ather GattManager.createClient: connectGatt(ctx, false, cb, TRANSPORT_LE).
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
    }

    fun clearPending() = synchronized(writeQueue) { writeQueue.clear() }

    fun disconnect() {
        ready = false
        awaitingMtu = false
        subscribed = false
        pending?.cancel()
        writeJob?.cancel()
        mtu = 23
        synchronized(writeQueue) { writeQueue.clear() }
        subscriptions.clear()
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        setState(ClientState.DISCONNECTED, null)
    }

    /** Phone -> vehicle command byte (Ather CommandQueueManager.addCommands). */
    fun sendCommand(command: Int, priority: Boolean = true) {
        enqueue(BleVehicleProfile.PAYLOAD_COMMAND, byteArrayOf(command.toByte()), priority)
    }

    fun sendPayload(type: Int, bytes: ByteArray, priority: Boolean = false) {
        enqueue(type, bytes, priority)
    }

    suspend fun sendIdentity(device: BluetoothDevice, identity: ByteArray): Boolean =
        writeMutex.withLock {
            val target = gatt ?: return@withLock false
            ready && target.device == device &&
                writeOne(target, Write(BleVehicleProfile.PAYLOAD_CONNECTION, identity))
        }

    fun canSend(type: Int): Boolean = ready &&
        gatt?.getService(dashService(type))?.getCharacteristic(BleVehicleProfile.COMMAND_CHAR) != null

    private fun enqueue(type: Int, bytes: ByteArray, priority: Boolean) {
        if (!ready) return
        synchronized(writeQueue) {
            if (type == BleVehicleProfile.PAYLOAD_MEDIA) writeQueue.removeAll { it.type == type }
            val write = Write(type, bytes)
            if (priority && type == BleVehicleProfile.PAYLOAD_CONNECTION) (writeQueue as ArrayDeque<Write>).addFirst(write)
            else writeQueue.add(write)
        }
        drainWrites()
    }

    private fun drainWrites() {
        if (writing.getAndSet(true)) return
        writeJob = scope.launch {
            try {
                while (true) {
                    val w = synchronized(writeQueue) { writeQueue.poll() } ?: break
                    val target = gatt ?: break
                    if (!ready) break
                    val sent = writeMutex.withLock { target === gatt && ready && writeOne(target, w) }
                    if (!sent && w.retriesLeft > 0 && target === gatt && ready) {
                        delay(60)
                        if (target == gatt && ready) synchronized(writeQueue) {
                            (writeQueue as ArrayDeque<Write>).addFirst(w.copy(retriesLeft = w.retriesLeft - 1))
                        }
                    }
                    if (target !== gatt) break
                }
            } finally {
                writing.set(false)
                synchronized(writeQueue) { if (writeQueue.isNotEmpty()) drainWrites() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun writeOne(target: BluetoothGatt, w: Write): Boolean {
        if (target.device.bondState != BluetoothDevice.BOND_BONDED) return false
        val ch = target.getService(dashService(w.type))?.getCharacteristic(BleVehicleProfile.COMMAND_CHAR)
            ?: return false
        val payload = VehiclePayloadCodec.fit(w.bytes, mtu) ?: return false
        val ack = CompletableDeferred<Int>()
        pending = ack
        return try {
            val started = if (Build.VERSION.SDK_INT >= 33) {
                target.writeCharacteristic(ch, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
            } else {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ch.value = payload
                target.writeCharacteristic(ch)
            }
            if (!started) return false
            val status = withTimeoutOrNull(3000L) { ack.await() }
            if (status == null && target === gatt) {
                onLog("Dash write timed out, reconnecting")
                ready = false
                target.disconnect()
            }
            status == BluetoothGatt.GATT_SUCCESS
        } finally {
            pending = null
        }
    }

    private fun setState(s: ClientState, device: BluetoothDevice?) = onStateChanged(s, device)

    // ---------------------------------------------------------------- callbacks

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            when (newState) {
                BluetoothGatt.STATE_CONNECTED -> {
                    setState(ClientState.DISCOVERING, g.device)
                    // Ather waits 500 ms before discoverServices (handleConnection$2).
                    scope.launch {
                        delay(500)
                        if (g === gatt && !g.discoverServices()) g.disconnect()
                    }
                }
                BluetoothGatt.STATE_DISCONNECTED -> {
                    ready = false
                    awaitingMtu = false
                    pending?.cancel()
                    writeJob?.cancel()
                    gatt = null
                    g.close()
                    synchronized(writeQueue) { writeQueue.clear() }
                    onLog("disconnected from vehicle (status=$status)")
                    setState(ClientState.DISCONNECTED, g.device)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onLog("service discovery failed ($status)")
                g.disconnect(); return
            }
            val services = g.services.map { it.uuid }
            if (BleVehicleProfile.CALL_SERVICE !in services ||
                g.getService(BleVehicleProfile.CALL_SERVICE)?.getCharacteristic(BleVehicleProfile.COMMAND_CHAR) == null) {
                onLog("profile mismatch: vehicle lacks required services")
                setState(ClientState.PROFILE_MISMATCH, g.device)
                g.disconnect(); return
            }
            setState(ClientState.SUBSCRIBING, g.device)
            subscriptions.clear()
            for (serviceId in BleVehicleProfile.SUBSCRIBE_ORDER) {
                val service = g.getService(serviceId) ?: continue
                for (id in listOf(BleVehicleProfile.NOTIFY_CHAR, BleVehicleProfile.COMMAND_CHAR)) {
                    val ch = service.getCharacteristic(id) ?: continue
                    if (ch.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                            BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 &&
                        ch.getDescriptor(BleVehicleProfile.CCCD) != null) subscriptions.add(ch)
                }
            }
            subscribeNext(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) onLog("Dash subscription failed ($status)")
            else if (descriptor.characteristic.service.uuid == BleVehicleProfile.CALL_SERVICE) subscribed = true
            subscribeNext(g)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (g !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) this@VehicleGattClientManager.mtu = mtu
            if (awaitingMtu) finishSubscriptions(g)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (g === gatt) pending?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (g === gatt && ready) handleIncoming(g, characteristic, value)
        }

        @Deprecated("legacy path")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (g === gatt && ready && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { handleIncoming(g, characteristic, it) }
            }
        }
    }

    private fun handleIncoming(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        dashCommand(characteristic.uuid, value)?.let { cmd ->
            scope.launch { if (ready && source === gatt) onCommand(cmd) }
            return
        }
        val decoded = VehiclePayloadCodec.decode(stripFraming(value)) ?: return
        onPayload(decoded.type, decoded.data.toString())
    }

    private fun stripFraming(value: ByteArray): ByteArray {
        // Single-chunk payloads are raw JSON; chunked ones carry [seq, more] first.
        return if (value.size > 2 && value[1].toInt() in 0..1 && value[0].toInt() in 0..127 && value[2] != '{'.code.toByte()) {
            value.copyOfRange(2, value.size)
        } else value
    }

    @Synchronized private fun finishSubscriptions(g: BluetoothGatt) {
        if (g !== gatt || !awaitingMtu) return
        awaitingMtu = false
        if (mtu <= 23) {
            onLog("Dash MTU too small for identity ($mtu)")
            setState(ClientState.PROFILE_MISMATCH, g.device)
            g.disconnect()
            return
        }
        ready = true
        setState(ClientState.CONNECTED, g.device)
    }

    @Suppress("DEPRECATION")
    private fun subscribeNext(g: BluetoothGatt) {
        if (g !== gatt) return
        while (subscriptions.isNotEmpty()) {
            val ch = subscriptions.removeFirst()
            val descriptor = ch.getDescriptor(BleVehicleProfile.CCCD) ?: continue
            if (!g.setCharacteristicNotification(ch, true)) continue
            val value = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                descriptor.value = value
                g.writeDescriptor(descriptor)
            }
            if (accepted) return
            onLog("Dash subscription request rejected")
        }
        if (!subscribed) {
            setState(ClientState.PROFILE_MISMATCH, g.device)
            g.disconnect()
            return
        }
        awaitingMtu = true
        if (!g.requestMtu(BleVehicleProfile.REQUEST_MTU)) finishSubscriptions(g)
        else scope.launch { delay(2500); finishSubscriptions(g) }
    }
}
