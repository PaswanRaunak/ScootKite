package io.ather.pro.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.content.Context
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque
import java.util.Queue
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone-side GATT SERVER — the role the real Ather app runs in BLEServerService:
 * the dash ("Pair phone to control Calls, Music, WhatsApp") is the GATT CLIENT
 * that connects into the phone.
 *
 * Faithful to the decompiled BluetoothServer:
 *  - FIVE services hosted (we previously omitted TBT): CALL → MEDIA → SOCIAL →
 *    TBT → VOICE, each with NOTIFY_CHAR + COMMAND_CHAR (properties 0x1A,
 *    permissions 0x11) and a CCCD
 *  - services are added ONE AT A TIME, the next added in onServiceAdded — the
 *    real app's exact chain; bulk-adding can leave services dropped on some stacks
 *  - each payload type is notified on its OWN service's characteristic, not the
 *    call characteristic
 */
class VehicleGattServerManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val acceptDevice: (BluetoothDevice) -> Boolean,
    private val onConnectionChanged: (device: BluetoothDevice?, connected: Boolean) -> Unit,
    private val onServicesReady: () -> Unit,
    private val onTransportReady: () -> Unit,
    private val onMediaReady: () -> Unit,
    private val onCommand: (command: Int, device: BluetoothDevice) -> Unit,
    private val onLog: (String) -> Unit
) {
    /** Real server order: CALL, MEDIA, SOCIAL, TBT, VOICE (BluetoothServer.addService chain). */
    private val serverChain = listOf(
        BleVehicleProfile.CALL_SERVICE,
        BleVehicleProfile.MEDIA_SERVICE,
        BleVehicleProfile.SOCIAL_SERVICE,
        BleVehicleProfile.TBT_SERVICE,
        BleVehicleProfile.VOICE_SERVICE
    )

    private var gattServer: BluetoothGattServer? = null
    @Volatile private var client: BluetoothDevice? = null
    private val subscriptions = DashSubscriptions()
    @Volatile private var pending: CompletableDeferred<Int>? = null
    private val sizes = java.util.concurrent.ConcurrentHashMap<BluetoothDevice, Int>()
    @Volatile private var allServicesAdded = false

    private val notifyLock = Any()
    private val notifyQueue: Queue<Pair<Int, ByteArray>> = ArrayDeque()
    private var notifyJob: Job? = null
    private val notifying = AtomicBoolean(false)
    private val notifyMutex = Mutex()

    // ---------------------------------------------------------------- lifecycle

    fun start(): Boolean {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
        val server = bm.openGattServer(context, serverCallback) ?: return false
        gattServer = server
        allServicesAdded = false
        server.clearServices()
        // Add only the first service; the chain continues in onServiceAdded.
        if (!server.addService(buildService(BleVehicleProfile.CALL_SERVICE))) {
            server.close()
            gattServer = null
            return false
        }
        onLog("GATT server created — adding services sequentially (CALL → MEDIA → SOCIAL → TBT → VOICE)")
        return true
    }

    private fun buildService(serviceUuid: UUID): BluetoothGattService {
        val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        listOf(BleVehicleProfile.NOTIFY_CHAR, BleVehicleProfile.COMMAND_CHAR).forEach { charUuid ->
            // Real GattManager.addGattService: properties 26 (READ|WRITE|NOTIFY), permissions 17.
            val ch = BluetoothGattCharacteristic(charUuid, 26, 17)
            ch.addDescriptor(BluetoothGattDescriptor(BleVehicleProfile.CCCD, 17))
            service.addCharacteristic(ch)
        }
        return service
    }

    fun stop() {
        subscriptions.clear()
        sizes.clear()
        pending?.cancel()
        synchronized(notifyLock) { notifyQueue.clear() }
        notifyJob?.cancel()
        client?.let { gattServer?.cancelConnection(it) }
        gattServer?.close()
        gattServer = null
        client = null
        allServicesAdded = false
    }

    // ---------------------------------------------------------------- public send API

    suspend fun sendIdentity(device: BluetoothDevice, identity: ByteArray): Boolean =
        notifyMutex.withLock { notifyOne(device, BleVehicleProfile.PAYLOAD_CONNECTION, identity) }

    fun canSend(type: Int): Boolean = subscriptions.ready(dashService(type))

    /** Queue a typed JSON payload for the connected vehicle (Ather addDataToNotifyData). */
    fun sendPayload(type: Int, bytes: ByteArray) {
        if (!canSend(type)) return
        synchronized(notifyLock) {
            if (type == BleVehicleProfile.PAYLOAD_MEDIA || type == BleVehicleProfile.PAYLOAD_CONNECTION) {
                notifyQueue.removeAll { it.first == type }
            }
            notifyQueue.add(type to bytes)
        }
        drainQueue()
    }

    fun clearPending() { synchronized(notifyLock) { notifyQueue.clear() } }

    private fun drainQueue() {
        if (notifying.getAndSet(true)) return
        notifyJob = scope.launch {
            try {
                while (true) {
                    val (type, bytes) = synchronized(notifyLock) { notifyQueue.poll() } ?: break
                    val device = client ?: break
                    val sent = notifyMutex.withLock { notifyOne(device, type, bytes) }
                    onLog(if (sent) "sent payload t=$type" else "delivery failed t=$type")
                }
            } finally {
                notifying.set(false)
                synchronized(notifyLock) { if (notifyQueue.isNotEmpty()) drainQueue() }
            }
        }
    }

    private suspend fun notifyOne(device: BluetoothDevice, type: Int, bytes: ByteArray): Boolean {
        val payload = VehiclePayloadCodec.fit(bytes, sizes[device] ?: 23) ?: run {
            onLog("Waiting for a larger dash MTU for t=$type")
            return false
        }
        repeat(3) {
            if (device != client || !canSend(type) || device.bondState != BluetoothDevice.BOND_BONDED) return false
            val ack = CompletableDeferred<Int>()
            pending = ack
            try {
                if (sendNotify(device, type, payload)) {
                    val status = withTimeoutOrNull(2500L) { ack.await() } ?: return false
                    if (status == BluetoothGatt.GATT_SUCCESS) return true
                }
            } finally {
                pending = null
            }
            delay(100)
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun sendNotify(device: BluetoothDevice, type: Int, payload: ByteArray): Boolean {
        val server = gattServer ?: return false
        val service = server.getService(dashService(type)) ?: return false
        val ch = service.getCharacteristic(BleVehicleProfile.NOTIFY_CHAR) ?: return false
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                server.notifyCharacteristicChanged(device, ch, false, payload) == BluetoothGatt.GATT_SUCCESS
            } else {
                ch.value = payload
                server.notifyCharacteristicChanged(device, ch, false)
            }
        }.getOrDefault(false)
    }

    // ---------------------------------------------------------------- callbacks

    private val serverCallback = object : BluetoothGattServerCallback() {

        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            val uuid = service?.uuid
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onLog("SERVICE ADD FAILED ($status) for $uuid — the dash will miss this service")
                return
            }
            onLog("service added: $uuid")
            val index = serverChain.indexOf(uuid)
            val next = serverChain.getOrNull(index + 1)
            if (next != null) {
                gattServer?.addService(buildService(next))
            } else if (uuid == BleVehicleProfile.VOICE_SERVICE) {
                allServicesAdded = true
                scope.launch { if (gattServer != null) onServicesReady() }
                onLog("ALL ${serverChain.size} SERVICES HOSTED — dash can connect")
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            when (newState) {
                BluetoothGatt.STATE_CONNECTED -> {
                    sizes.putIfAbsent(device, 23)
                    onLog("Waiting for dash subscription")
                }
                BluetoothGatt.STATE_DISCONNECTED -> {
                    sizes.remove(device)
                    if (client?.address == device.address) {
                        val wasReady = subscriptions.ready(BleVehicleProfile.CALL_SERVICE)
                        client = null
                        subscriptions.clear()
                        clearPending()
                        pending?.cancel()
                        notifyJob?.cancel()
                        if (wasReady) scope.launch { onConnectionChanged(device, false) }
                        onLog("vehicle disconnected (status=$status)")
                    }
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            if (mtu >= 23 && sizes.put(device, mtu) != mtu) {
                scope.launch {
                    if (client == device && subscriptions.ready(BleVehicleProfile.CALL_SERVICE)) onTransportReady()
                }
            }
            onLog("MTU negotiated: $mtu")
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            if (device == client) pending?.complete(status)
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor
        ) {
            val ch = descriptor.characteristic
            val subscribed = device == client && ch.uuid == BleVehicleProfile.NOTIFY_CHAR &&
                subscriptions.enabled(ch.service.uuid)
            val value = if (subscribed) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            if (offset !in 0..value.size) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, 0, null)
            } else {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            val ch = descriptor.characteristic
            val service = ch?.service?.uuid
            val enabled = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            val valid = acceptDevice(device) && (client == null || device == client) && !preparedWrite && offset == 0 &&
                descriptor.uuid == BleVehicleProfile.CCCD && service != null && service in serverChain &&
                (enabled || value.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE))
            if (responseNeeded) gattServer?.sendResponse(device, requestId,
                if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
            if (!valid || ch.uuid != BleVehicleProfile.NOTIFY_CHAR) return
            if (client == null && enabled) client = device
            if (!subscriptions.set(service, enabled)) return
            onLog("Dash notifications: $service enabled=$enabled")
            if (enabled && service == BleVehicleProfile.MEDIA_SERVICE) {
                scope.launch {
                    if (device == client && subscriptions.ready(service)) onMediaReady()
                }
            } else if (service == BleVehicleProfile.CALL_SERVICE) {
                if (!enabled) clearPending()
                scope.launch {
                    if (device == client && subscriptions.ready(service) == enabled) {
                        onConnectionChanged(device, enabled)
                    }
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            val allowed = device == client && subscriptions.ready(BleVehicleProfile.CALL_SERVICE) &&
                device.bondState == BluetoothDevice.BOND_BONDED && !preparedWrite && offset == 0
            if (responseNeeded) gattServer?.sendResponse(device, requestId,
                if (allowed) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null)
            if (!allowed) return
            val cmd = dashCommand(characteristic.uuid, value) ?: return
            scope.launch {
                if (device == client && subscriptions.ready(BleVehicleProfile.CALL_SERVICE)) onCommand(cmd, device)
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            // Name shown to a peer inspecting the service.
            val response = JsonObject().apply {
                addProperty("name", "ScootKite")
                addProperty("profile", "scootkite/1.0")
            }.toString().toByteArray(Charsets.UTF_8)
            if (offset > response.size) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, 0, null)
            } else {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, response.copyOfRange(offset, response.size))
            }
        }
    }
}
