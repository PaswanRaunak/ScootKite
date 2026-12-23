package io.ather.pro.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.location.LocationListener
import android.location.LocationManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * App-scoped orchestrator of the vehicle BLE link (Ather-app role):
 * scan for the vehicle beacon -> bond -> GATT client -> subscribe -> MTU ->
 * push payloads, receive commands. Auto-reconnects to the last bonded vehicle
 * when Bluetooth turns on, when the app starts with the link enabled, and
 * after boot (via [io.ather.pro.service.BootReceiver]).
 *
 * The wire protocol lives in [BleVehicleProfile]/[VehiclePayloadCodec]; the
 * reference implementation is the reverse-engineered Ather 13.5.1 app.
 */
@SuppressLint("MissingPermission")
class VehicleLinkController(private val context: Context) {

    enum class LinkStatus { OFF, SCANNING, PAIRING, CONNECTING, CONNECTED, PROFILE_MISMATCH }

    data class LinkUiState(
        val enabled: Boolean = false,
        val token: String = "",
        val link: LinkStatus = LinkStatus.OFF,
        val deviceName: String? = null,
        val deviceAddress: String? = null,
        val ignitionOn: Boolean = false,
        val dashReady: Boolean = false,
        val callFeedActive: Boolean = false,
        val lastButton: String? = null,
        val track: String = "",
        val artist: String = "",
        val playing: Boolean = false,
        val needsPairing: Boolean = false,
        val lastError: String? = null,
        val logs: List<String> = emptyList()
    )

    private val prefs = context.getSharedPreferences(BleVehicleProfile.PREFS_FILE, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter
    private val leScanner get() = adapter?.bluetoothLeScanner
    private val advertiser get() = adapter?.bluetoothLeAdvertiser
    private val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val _state = MutableStateFlow(LinkUiState(enabled = prefs.getBoolean(BleVehicleProfile.PREF_LINK_ENABLED, false), token = loadOrCreateToken()))
    val state: StateFlow<LinkUiState> = _state.asStateFlow()

    private var scanner: VehicleBeaconScanner? = null
    private var pairing: VehiclePairingManager? = null
    private var gattClient: VehicleGattClientManager? = null
    private var gattServer: VehicleGattServerManager? = null
    private var syncJob: Job? = null
    private var reconnectJob: Job? = null
    private var serverReady = false
    private var suspendedByKey = false
    @Volatile private var selectedAddress: String? = prefs.getString(BleVehicleProfile.PREF_LAST_CONNECTED, null)
    private var mediaPollJob: Job? = null
    private var rescanJob: Job? = null
    @Volatile private var lastFixLat = 0.0
    @Volatile private var lastFixLng = 0.0
    @Volatile private var lastFixAt = 0L
    private var route: TbtRouter.Route? = null
    private var routeStep = 0
    private var offRouteCount = 0
    @Volatile private var lastRouteAt = 0L
    private val phoneCall = DashCall()
    private var sampleCall: Job? = null
    private var pendingRing: Job? = null
    private var serverDevice: BluetoothDevice? = null
    private var clientDevice: BluetoothDevice? = null
    /** Shared-destination tracking (map share -> dash navigation updates). */
    private var destination: SharedLocationParser.Place? = null
    private var destinationJob: Job? = null

    /** Set when a new token is registered: next start advertises the PLAINTEXT
     *  token for 180 s (Ather freshConnection=true) so the dash — which scans
     *  during its pairing screen — can find this phone. */
    @Volatile private var pendingFreshPairing = false
    private val callStateFeed = AtomicReference<Any?>(null)

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                if (device == (serverDevice ?: clientDevice)) {
                    if (device.bondState == BluetoothDevice.BOND_BONDED) {
                        rememberLastConnected(device)
                        update { it.copy(needsPairing = false) }
                        syncDash()
                    } else if (device.bondState == BluetoothDevice.BOND_NONE) {
                        stopDashFeeds()
                        update { it.copy(needsPairing = true) }
                    }
                }
                return
            }
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> if (_state.value.enabled) {
                    log("Bluetooth on — reconnecting")
                    startInternal(autoReconnect = true)
                }
                BluetoothAdapter.STATE_TURNING_OFF -> stopInternal()
            }
        }
    }

    init {
        VehicleBeaconAdvertiser.logger = { log(it) }
        context.registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })
        if (_state.value.enabled && hasBluetoothAccess() && adapter?.isEnabled == true) startInternal(autoReconnect = true)
    }

    private fun update(transform: (LinkUiState) -> LinkUiState) { _state.update(transform) }

    private fun log(message: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        update { it.copy(logs = (it.logs + "$stamp  $message").takeLast(200)) }
    }

    private fun setLink(s: LinkStatus, device: BluetoothDevice? = null) = update {
        it.copy(link = s, needsPairing = s == LinkStatus.CONNECTED && device?.bondState != BluetoothDevice.BOND_BONDED,
            lastButton = if (s == LinkStatus.CONNECTED) it.lastButton else null, deviceName = device?.name ?: it.deviceName, deviceAddress = device?.address ?: it.deviceAddress)
    }

    private fun loadOrCreateToken(): String {
        prefs.getString(BleVehicleProfile.PREF_TOKEN, null)?.let { return it }
        val token = VehicleBeaconAdvertiser.randomToken()
        prefs.edit().putString(BleVehicleProfile.PREF_TOKEN, token).apply()
        return token
    }

    /** QR/deep-link pairing: myvehicle://bluetooth/pair?token=… (Ather's token delivery). */
    fun registerToken(token: String) {
        if (token.isBlank()) return
        prefs.edit().putString(BleVehicleProfile.PREF_TOKEN, token).apply()
        update { it.copy(token = token) }
        // A fresh QR pairing can select a different scooter.
        selectedAddress = null
        prefs.edit().remove(BleVehicleProfile.PREF_LAST_CONNECTED).apply()
        log("Pairing code registered")
        pendingFreshPairing = true
        renamePhoneBluetooth(token)
        if (_state.value.enabled) restart()
    }

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(BleVehicleProfile.PREF_LINK_ENABLED, on).apply()
        update { it.copy(enabled = on, lastError = null) }
        if (on) startInternal(autoReconnect = true) else stopInternal()
    }

    fun restart(freshPairing: Boolean? = null) {
        if (freshPairing != null) pendingFreshPairing = freshPairing
        stopInternal()
        if (_state.value.enabled) startInternal(autoReconnect = true)
    }

    /**
     * Connect the profile client straight to a scanned device, bypassing the
     * token-beacon search. Bonds first when needed, then runs the standard
     * subscribe chain — if the vehicle lacks the profile it ends in
     * PROFILE_MISMATCH, which is itself a useful answer.
     */
    fun connectDirect(address: String) {
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull() ?: run {
            log("connectDirect: no device for $address (Bluetooth off?)"); return
        }
        if (!hasBluetoothAccess()) return
        if (device == serverDevice || device == clientDevice) {
            if (device.bondState == BluetoothDevice.BOND_BONDED) syncDash() else pairConnectedDash()
            return
        }
        if (_state.value.enabled && selectedAddress != address) stopInternal()
        selectedAddress = address
        if (!_state.value.enabled || _state.value.link == LinkStatus.OFF) setEnabled(true)
        reconnectJob?.cancel()
        scanner?.stop(leScanner)
        log("direct connect to ${device.address}")
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
            setLink(LinkStatus.CONNECTING, device)
            ensureClient().connect(device)
        } else {
            setLink(LinkStatus.PAIRING, device)
            ensurePairing().startPairing(device)
        }
    }

    // ---------------------------------------------------------------- start / stop

    private fun startInternal(autoReconnect: Boolean) {
        if (!_state.value.enabled || !hasBluetoothAccess()) return
        val a = adapter
        if (a == null || !a.isEnabled) { log("Bluetooth is off — link idle until Bluetooth turns on"); return }
        VehicleBeaconScanner.TOKEN = _state.value.token

        // BluetoothClient.setDeviceName: the dash recognises the owner's phone by its
        // Bluetooth name "<token>'s <scooterName>" — set it before anything else.
        if (selectedAddress == null || pendingFreshPairing) renamePhoneBluetooth(_state.value.token)

        // BLEServerService role: the dash is the GATT CLIENT ("Pair phone to control
        // Calls, Music…") — the phone must host the profile server for it to connect to.
        if (!ensureServer()) log("could not open GATT server — the dash will not be able to connect")

        scanner?.stop(leScanner)
        startBeaconScan()
        if (serverReady) advertiseWhenReady()
        if (autoReconnect) scheduleReconnect()

        // Ather's BeaconManager re-arms the scan periodically (3 s stop → restart); the
        // dash may start advertising long after the phone began scanning.
        rescanJob?.cancel()
        rescanJob = scope.launch {
            while (isActive && _state.value.link == LinkStatus.SCANNING) {
                delay(10_000)
                if (_state.value.link != LinkStatus.SCANNING) break
                val scan = leScanner ?: break
                log("restarting beacon scan")
                scanner?.stop(leScanner)
                runCatching { scanner?.start(scan, _state.value.token) }
                    .onFailure { log("scan restart failed: ${it.message}") }
            }
        }

        if (!WhatsAppNotificationListener.hasAccess(context)) {
            log("real WhatsApp forwarding is OFF — grant Notification access: Settings → Notifications → App settings → ScootKite → Notification access")
        }

        io.ather.pro.service.VehicleLinkService.start(context)
    }

    private fun hasBluetoothAccess(): Boolean =
        Build.VERSION.SDK_INT < 31 || listOf(android.Manifest.permission.BLUETOOTH_SCAN,
            android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_ADVERTISE)
            .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    private fun advertiseWhenReady() {
        if (!_state.value.enabled || serverDevice != null || !hasBluetoothAccess()) return
        val freshPairing = pendingFreshPairing
        pendingFreshPairing = false
        // The dash sits on its pairing screen SCANNING for a phone that advertises the
        // token. Fresh pairing = plaintext token for 180 s (advertiseBeacon fresh=true);
        // reconnect = AES-truncated token, un-timed.
        advertiser?.let {
            if (freshPairing) {
                VehicleBeaconAdvertiser.startPlainToken(it, _state.value.token)
                log("Pairing for 180 seconds. Keep the dash on its QR screen.")
            } else {
                VehicleBeaconAdvertiser.startEncryptedToken(it, _state.value.token)
                log("Reconnect beacon on")
            }
        } ?: log("no LE advertiser on this device — the dash cannot find this phone; use 'Scan for devices' instead")

    }

    // Allow the dash to initiate a connection before trying the last paired address.
    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val address = selectedAddress ?: return
        reconnectJob = scope.launch {
            delay(6500)
            if (_state.value.enabled && _state.value.link == LinkStatus.SCANNING &&
                selectedAddress == address && hasBluetoothAccess() &&
                adapter?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED) {
                connectDirect(address)
            }
        }
    }

    private fun startBeaconScan() {
        scanner = VehicleBeaconScanner(
            onBeaconFound = { device, token, rssi, bonded ->
                scope.launch {
                    if (_state.value.link != LinkStatus.SCANNING || !_state.value.enabled ||
                        (selectedAddress != null && selectedAddress != device.address)) return@launch
                    selectedAddress = device.address
                    log("beacon found: rssi=$rssi bonded=$bonded")
                    scanner?.stop(leScanner)
                    if (bonded) {
                        setLink(LinkStatus.CONNECTING, device)
                        ensureClient().connect(device)
                    } else {
                        setLink(LinkStatus.PAIRING, device)
                        ensurePairing().startPairing(device)
                    }
                }
            },
            onError = { msg -> update { it.copy(lastError = msg) }; log("scan error: $msg") }
        )
        setLink(LinkStatus.SCANNING)
        runCatching { scanner?.start(leScanner!!, _state.value.token) }
            .onFailure { log("scanner start failed: ${it.message}") }
    }

    /** BluetoothClient.setDeviceName: adapter.setName("<token>'s <scooter>", ≤19 bytes. */
    private fun renamePhoneBluetooth(token: String) {
        val a = adapter ?: return
        val desired = BleVehicleProfile.phoneBtName(token)
        runCatching {
            val current = a.name
            if (current != desired && desired.isNotBlank()) {
                a.setName(desired)
                log("Bluetooth pairing name set")
            }
        }
    }

    private fun stopInternal() {
        serverReady = false
        reconnectJob?.cancel()
        serverDevice = null
        clientDevice = null
        stopDashFeeds()
        rescanJob?.cancel(); rescanJob = null
        scanner?.stop(leScanner); scanner = null
        pairing?.unregister(); pairing = null
        gattClient?.disconnect(); gattClient = null
        gattServer?.stop(); gattServer = null
        VehicleBeaconAdvertiser.stop(advertiser)
        destinationJob?.cancel(); destinationJob = null
        io.ather.pro.service.VehicleLinkService.stop(context)
        setLink(LinkStatus.OFF, null)
        update { it.copy(ignitionOn = false) }
    }

    private fun rememberLastConnected(device: BluetoothDevice) {
        if (device.bondState != BluetoothDevice.BOND_BONDED) return
        selectedAddress = device.address
        prefs.edit().putString(BleVehicleProfile.PREF_LAST_CONNECTED, device.address).apply()
    }

    // ---------------------------------------------------------------- pair / client

    private fun ensurePairing(): VehiclePairingManager {
        pairing?.let { return it }
        return VehiclePairingManager(
            context, scope,
            onPaired = { device ->
                log("PAIRED with ${device.address}")
                if (serverDevice == null && _state.value.enabled && device.address == selectedAddress) {
                    setLink(LinkStatus.CONNECTING, device)
                    ensureClient().connect(device)
                }
            },
            onFailed = { _, reason ->
                log("pairing FAILED ($reason)")
                update { it.copy(lastError = reason) }
                setLink(LinkStatus.SCANNING)
                val scan = leScanner
                if (scan != null) runCatching { scanner?.start(scan, _state.value.token) }
            }
        ).also { pairing = it }
    }

    /**
     * The dash is the GATT client (Ather: BLEServerService + BluetoothServer). Host
     * the profile server whenever the link is enabled so the bonded dash can connect
     * in whenever it wants — ignition on, riding, etc.
     */
    private fun ensureServer(): Boolean {
        if (gattServer != null) return true
        val server = VehicleGattServerManager(
            context, scope,
            acceptDevice = { selectedAddress == null || it.address == selectedAddress },
            onServicesReady = {
                serverReady = true
                advertiseWhenReady()
            },
            onTransportReady = { syncDash() },
            onConnectionChanged = { device, connected ->
                if (connected) {
                    serverDevice = device
                    scanner?.stop(leScanner)
                    device?.let { rememberLastConnected(it) }
                    setLink(LinkStatus.CONNECTED, device)
                    suspendedByKey = false
                    syncDash()
                } else {
                    serverDevice = null
                    if (clientDevice == null) {
                        stopDashFeeds()
                        setLink(LinkStatus.OFF)
                        reconnect()
                    } else {
                        setLink(LinkStatus.CONNECTED, clientDevice)
                        syncDash()
                    }
                }
            },
            onMediaReady = { if (syncJob?.isActive != true) MediaBridge.pollAndPush(context, force = true) },
            onCommand = { cmd, device -> if (device == serverDevice) handleCommand(cmd) },
            onLog = { log(it) }
        )
        val ok = server.start()
        if (ok) gattServer = server
        return ok
    }

    /** Push a payload over whichever role is live (server beats client). */
    private fun serverSendPayload(type: Int, bytes: ByteArray) {
        gattServer?.sendPayload(type, bytes)
    }

    private fun ensureClient(): VehicleGattClientManager {
        gattClient?.let { return it }
        return VehicleGattClientManager(
            context, scope,
            onStateChanged = { s, device -> scope.launch {
                if (!_state.value.enabled) return@launch
                when (s) {
                    VehicleGattClientManager.ClientState.CONNECTED -> {
                        clientDevice = device
                        if (serverDevice != null) return@launch
                        device?.let { rememberLastConnected(it) }
                        setLink(LinkStatus.CONNECTED, device)
                        suspendedByKey = false
                        syncDash()
                    }
                    VehicleGattClientManager.ClientState.PROFILE_MISMATCH -> {
                        if (serverDevice != null) return@launch
                        setLink(LinkStatus.PROFILE_MISMATCH, device)
                        update { it.copy(lastError = "vehicle lacks the expected services") }
                    }
                    VehicleGattClientManager.ClientState.DISCONNECTED -> {
                        clientDevice = null
                        if (serverDevice != null) return@launch
                        stopDashFeeds()
                        if (device != null && (_state.value.link == LinkStatus.CONNECTED || _state.value.link == LinkStatus.CONNECTING)) {
                            setLink(LinkStatus.OFF, null)
                            reconnect()
                        }
                    }
                    else -> {}
                }
            } },
            onPayload = { type, _ -> log("payload from vehicle: t=$type") },
            onCommand = { cmd ->
                if (clientDevice?.bondState == BluetoothDevice.BOND_BONDED &&
                    (serverDevice == null || serverDevice == clientDevice)) handleCommand(cmd)
            },
            onLog = { log(it) }
        ).also { gattClient = it }
    }

    // ---------------------------------------------------------------- command handling

    /** Coalesce subscription, MTU, pairing and ignition events into one current snapshot. */
    private fun syncDash() {
        val peer = serverDevice ?: clientDevice ?: return
        if (suspendedByKey || !_state.value.enabled || peer.bondState != BluetoothDevice.BOND_BONDED) return
        syncJob?.cancel()
        update { it.copy(dashReady = false, lastError = null) }
        syncJob = scope.launch {
            if ((serverDevice ?: clientDevice) != peer || peer.bondState != BluetoothDevice.BOND_BONDED) return@launch
            val sms = prefs.getBoolean(BleVehicleProfile.PREF_SMS_ON_REJECT, false) &&
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
            val name = peer.name?.takeIf { it.isNotBlank() } ?: peer.address
            val identity = VehiclePayloadCodec.connection(name,
                "${Build.MANUFACTURER}(${Build.MODEL},${Build.DEVICE})", Build.VERSION.SDK_INT, sms)
            val sent = deliverDashIdentity {
                if ((serverDevice ?: clientDevice) != peer || suspendedByKey || !hasBluetoothAccess() ||
                    peer.bondState != BluetoothDevice.BOND_BONDED) return@deliverDashIdentity false
                (serverDevice == peer && gattServer?.sendIdentity(peer, identity) == true) ||
                    (clientDevice == peer && gattClient?.sendIdentity(peer, identity) == true)
            }
            if (!sent) {
                val error = "Dash setup incomplete. Reconnect or scan the pairing QR code."
                log(error)
                update { it.copy(lastError = error) }
                return@launch
            }
            log("Dash identity sent")
            update { it.copy(dashReady = true, lastError = null) }
            registerCallFeed()
            WhatsAppNotificationListener.restoreCalls()
            if (!WhatsAppNotificationListener.waCallActive && sampleCall == null && pendingRing?.isActive != true) {
                pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL,
                    VehiclePayloadCodec.phoneCall(phoneCall.name, phoneCall.state, false))
            }
            startMediaUpdates()
            MediaBridge.pollAndPush(context, force = true)
        }
    }

    private fun stopDashFeeds() {
        sampleCall?.cancel()
        sampleCall = null
        unregisterCallFeed()
        syncJob?.cancel()
        update { it.copy(dashReady = false) }
        phoneCall.clearIdentity()
        mediaPollJob?.cancel()
        MediaBridge.reset()
        updateMusic("", "", false)
        WhatsAppNotificationListener.clearCallActions()
    }

    fun refreshDashPermissions() {
        if (_state.value.link != LinkStatus.CONNECTED) return
        val device = serverDevice ?: clientDevice ?: return
        update { it.copy(needsPairing = device.bondState != BluetoothDevice.BOND_BONDED) }
        if (!feedsAllowed()) return
        if (hasCallPermission()) registerCallFeed() else unregisterCallFeed()
        WhatsAppNotificationListener.restoreCalls()
        MediaBridge.pollAndPush(context)
    }

    fun pairConnectedDash() {
        val device = serverDevice ?: clientDevice ?: return
        if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
        else if (device.bondState == BluetoothDevice.BOND_BONDED) syncDash()
        refreshDashPermissions()
    }

    private fun handleCommand(cmd: Int) {
        if (_state.value.link != LinkStatus.CONNECTED || (suspendedByKey && cmd != BleVehicleProfile.CMD_KEY_SWITCH_ON)) return
        if (cmd in BleVehicleProfile.CMD_CALL_ACCEPT..BleVehicleProfile.CMD_CALL_REJECT_WITH_MESSAGE &&
            sampleCall != null) {
            endSampleCall()
            update { it.copy(lastButton = if (cmd == BleVehicleProfile.CMD_CALL_ACCEPT) "Test • Accept" else "Test • Reject") }
            return
        }
        val label = when (cmd) {
            BleVehicleProfile.CMD_STOP_NAVIGATION -> { clearDestination(); "STOP_NAVIGATION" }
            in BleVehicleProfile.CMD_MEDIA_PREVIOUS..BleVehicleProfile.CMD_VOLUME_DOWN -> controlMusic(cmd)
            BleVehicleProfile.CMD_CALL_ACCEPT -> controlCall(answer = true)
            BleVehicleProfile.CMD_CALL_REJECT -> controlCall(answer = false)
            BleVehicleProfile.CMD_CALL_REJECT_WITH_MESSAGE -> controlCall(answer = false, withMessage = true)
            BleVehicleProfile.CMD_UNPAIR -> {
                selectedAddress = null
                prefs.edit().remove(BleVehicleProfile.PREF_LAST_CONNECTED).apply()
                restart(); "UNPAIR"
            }
            BleVehicleProfile.CMD_DISCONNECT_CLIENT -> { gattClient?.disconnect(); "DISCONNECT" }
            BleVehicleProfile.CMD_KEY_SWITCH_ON -> {
                log("Ignition on, syncing phone state")
                suspendedByKey = false
                update { it.copy(ignitionOn = true) }
                syncDash()
                "KEY_SWITCH_ON"
            }
            BleVehicleProfile.CMD_KEY_SWITCH_OFF -> {
                update { it.copy(ignitionOn = false) }
                suspendedByKey = true
                stopDashFeeds()
                gattServer?.clearPending()
                gattClient?.clearPending()
                "KEY_SWITCH_OFF"
            }
            else -> "UNKNOWN_$cmd"
        }
        update { it.copy(lastButton = label.replace('_', ' ')) }
        log("command: $label")
    }

    // ---------------------------------------------------------------- outgoing payloads

    fun testCall() {
        if (!feedsAllowed() || phoneCall.state != 0 || WhatsAppNotificationListener.waCallActive) return
        sampleCall?.cancel()
        update { it.copy(lastButton = "Test • Press accept or reject") }
        pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL, VehiclePayloadCodec.phoneCall("Test call", 1, false))
        sampleCall = scope.launch {
            delay(12_000)
            endSampleCall()
            update { it.copy(lastButton = "Test ended • No button received") }
        }
    }

    private fun endSampleCall() {
        sampleCall?.cancel()
        sampleCall = null
        pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL, VehiclePayloadCodec.phoneCall("", 0, false))
    }

    fun sendMedia(track: String, artist: String, playing: Boolean, elapsedSec: Int, trackTimeSec: Int) =
        pushBoth(BleVehicleProfile.PAYLOAD_MEDIA,
            VehiclePayloadCodec.media(track, artist, playing, elapsedSec, trackTimeSec))

    fun updateMusic(track: String, artist: String, playing: Boolean) {
        update { it.copy(track = track, artist = artist, playing = playing) }
    }

    fun controlMusic(command: Int): String {
        val result = MediaBridge.sendCommand(context, command)
        scope.launch {
            delay(450)
            MediaBridge.pollAndPush(context)
        }
        return result
    }

    fun sendTbt(instruction: String, maneuver: Int, meters: Int) =
        pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(maneuver, instruction, meters))

    internal fun feedsAllowed(): Boolean = _state.value.enabled && _state.value.dashReady && !suspendedByKey &&
        _state.value.link == LinkStatus.CONNECTED &&
        (serverDevice ?: clientDevice)?.bondState == BluetoothDevice.BOND_BONDED

    internal fun sendAppAlert(app: String) =
        pushBoth(BleVehicleProfile.PAYLOAD_TOAST, VehiclePayloadCodec.toast("New notification from $app"))

    fun sendWhatsapp(from: String, message: String, group: Boolean = false) =
        pushBoth(BleVehicleProfile.PAYLOAD_WHATSAPP, VehiclePayloadCodec.whatsapp(from, message, group))

    /** Send over the live role(s): server (dash-connected) and/or client. */
    private fun pushBoth(type: Int, bytes: ByteArray, priority: Boolean = false) {
        if (!feedsAllowed()) return
        val peer = serverDevice ?: clientDevice ?: return
        if (peer.bondState != BluetoothDevice.BOND_BONDED) return
        when {
            serverDevice == peer && gattServer?.canSend(type) == true -> serverSendPayload(type, bytes)
            clientDevice == peer && gattClient?.canSend(type) == true -> gattClient?.sendPayload(type, bytes, priority)
            else -> log("Dash channel unavailable for t=$type")
        }
    }

    fun onCallerNameCaptured(name: String, tel: String = "") {
        if (!feedsAllowed()) return
        if (name.isBlank()) {
            if (phoneCall.state == 0) phoneCall.clearIdentity()
            return
        }
        val candidate = android.telephony.PhoneNumberUtils.stripSeparators(tel.ifBlank { name })
        val number = candidate.takeIf { android.telephony.PhoneNumberUtils.isGlobalPhoneNumber(it) }.orEmpty()
        val resolved = if (number.isBlank()) name else contactName(number) ?: name
        phoneCall.identify(resolved, number)?.let {
            pendingRing?.cancel()
            pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL, it, priority = true)
        }
    }

    /** Android PhoneLookup supports country codes and local numbers. */
    private fun contactName(number: String): String? {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val uri = android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI
                .buildUpon().appendPath(number).build()
            context.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    /** WhatsApp call state from the notification stream (t=1, whatsapp=true). */
    fun onWhatsAppCall(callerName: String, state: Int) {
        sampleCall?.cancel()
        sampleCall = null
        log("WhatsApp call " + if (state == 1) "ringing" else "active")
        pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL,
            VehiclePayloadCodec.phoneCall(callerName, state, true), priority = true)
    }

    fun onWhatsAppCallEnded() {
        log("WhatsApp call ended")
        pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL,
            VehiclePayloadCodec.phoneCall("", 0, true), priority = true)
    }

    // ------------------------------------------------ call control from the dash

    @Suppress("DEPRECATION")
    private fun controlCall(answer: Boolean, withMessage: Boolean = false): String {
        val whatsapp = WhatsAppNotificationListener.waCallActive
        val ringing = phoneCall.state == TelephonyManager.CALL_STATE_RINGING
        if (!whatsapp && (phoneCall.state == 0 || (answer && !ringing))) return "No matching call"
        val label = if (answer) "Answer" else "Reject"
        if (!whatsapp && ContextCompat.checkSelfPermission(context, android.Manifest.permission.ANSWER_PHONE_CALLS)
            != PackageManager.PERMISSION_GRANTED) return "$label • Allow phone controls"
        val sent = WhatsAppNotificationListener.dispatchCallAction(answer) || (!whatsapp && runCatching {
            val telecom = context.getSystemService(android.telecom.TelecomManager::class.java)
            when {
                telecom == null -> false
                answer -> { telecom.acceptRingingCall(); true }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> telecom.endCall()
                else -> false
            }
        }.getOrDefault(false))
        if (sent && withMessage && !whatsapp && ringing) sendRejectSms()
        return if (sent) "$label requested" else "$label unavailable on this phone"
    }

    /** Byte 8: original endCallAndSendMessage — reject plus an auto-SMS to the
     *  incoming number when the user enabled it (real app sends to phoneNumber). */
    private fun sendRejectSms() {
        val prefs = context.getSharedPreferences(BleVehicleProfile.PREFS_FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(BleVehicleProfile.PREF_SMS_ON_REJECT, false)) return
        val number = phoneCall.number
        if (number.isBlank()) { log("auto-SMS skipped: incoming number unknown"); return }
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            log("auto-SMS skipped: SEND_SMS not granted")
            return
        }
        val text = prefs.getString(BleVehicleProfile.PREF_SMS_TEMPLATE, BleVehicleProfile.DEFAULT_SMS_TEMPLATE)
            ?: BleVehicleProfile.DEFAULT_SMS_TEMPLATE
        runCatching {
            val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                context.getSystemService(android.telephony.SmsManager::class.java)
            else @Suppress("DEPRECATION") android.telephony.SmsManager.getDefault()
            sm?.sendTextMessage(number, null, text, null, null)
            log("auto-SMS sent")
        }.onFailure { log("auto-SMS failed: ${it.message}") }
    }

    // ------------------------------------------------ shared destination (map share -> dash)

    /** A location shared from Google Maps (ACTION_SEND text share or geo:) — toast the
     *  dash, then stream REAL turn-by-turn maneuvers (OSRM route) as t=6, falling
     *  back to straight-line guidance when no route is available. */
    fun setDestination(place: SharedLocationParser.Place) {
        destination = place
        destinationJob?.cancel()
        route = null
        routeStep = 0
        log("destination set: $place")
        serverSendPayload(BleVehicleProfile.PAYLOAD_TOAST,
            VehiclePayloadCodec.toast("Navigating to " + (place.label ?: "shared point")))
        pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(
            BleVehicleProfile.TBT_LOCATION_STARTED, "To " + (place.label ?: "destination"), 0))
        startDestinationUpdates()
    }

    fun clearDestination() {
        destination = null
        route = null
        destinationJob?.cancel(); destinationJob = null
        log("destination cleared")
    }

    @SuppressLint("MissingPermission")
    private fun startDestinationUpdates() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val fine = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            log("location permission not granted — destination updates off")
            return
        }
        destinationJob = scope.launch {
            val listener = LocationListener { loc ->
                lastFixLat = loc.latitude; lastFixLng = loc.longitude
                lastFixAt = System.currentTimeMillis()
                onRidingFix()
            }
            runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5_000L, 15f, listener, context.mainLooper) }
            runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 20_000L, 50f, listener, context.mainLooper) }
            try {
                while (isActive && destination != null) delay(2_000)
            } finally {
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }

    /** Called on every GPS fix: fetch/advance the route and push the next maneuver. */
    private fun onRidingFix() {
        val dest = destination ?: return
        if (System.currentTimeMillis() - lastFixAt > 20_000) return // stale fix
        val destDist = haversineMeters(lastFixLat, lastFixLng, dest.lat, dest.lng)
        if (destDist < 40) {
            serverSendPayload(BleVehicleProfile.PAYLOAD_TOAST,
                VehiclePayloadCodec.toast("Arrived: " + (dest.label ?: "destination")))
            pushBoth(BleVehicleProfile.PAYLOAD_TBT,
                VehiclePayloadCodec.tbt(BleVehicleProfile.TBT_DEST_REACHED, "Destination", 0))
            destination = null; route = null
            destinationJob?.cancel()
            log("destination reached")
            return
        }
        scope.launch {
            val needFetch = route == null ||
                System.currentTimeMillis() - lastRouteAt > 5 * 60_000 || offRouteCount >= 2
            if (needFetch) {
                val r = TbtRouter.fetch(lastFixLat, lastFixLng, dest.lat, dest.lng)
                if (r != null) {
                    if (route != null) {
                        pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(
                            BleVehicleProfile.TBT_IND_REROUTE, "Re-routing", 0))
                    }
                    route = r; routeStep = 0; offRouteCount = 0
                    lastRouteAt = System.currentTimeMillis()
                    log("route: ${r.steps.size} steps, ${formatDistance(r.totalMeters)} total")
                } else {
                    log("route fetch failed — straight-line guidance")
                }
            }
            val r = route
            if (r == null || r.steps.isEmpty()) {
                updateFallback(dest)
                return@launch
            }
            if (routeStep >= r.steps.size) routeStep = r.steps.size - 1
            val step = r.steps[routeStep]
            val dToManeuver = haversineMeters(lastFixLat, lastFixLng, step.lat, step.lng)
            // Off-route heuristic: far past the maneuver point for consecutive fixes.
            if (dToManeuver > maxOf(200.0, step.distanceMeters * 2.0)) offRouteCount++ else offRouteCount = 0
            if (dToManeuver < 40 && routeStep < r.steps.size - 1) {
                routeStep++
                val next = r.steps[routeStep]
                pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(
                    next.maneuverId, next.instruction, next.distanceMeters.toInt()))
                return@launch
            }
            pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(
                step.maneuverId, step.instruction, dToManeuver.toInt()))
        }
    }

    /** Straight-line guidance when no route is available (offline, OSRM down). */
    private fun updateFallback(dest: SharedLocationParser.Place) {
        val dist = haversineMeters(lastFixLat, lastFixLng, dest.lat, dest.lng)
        val bearing = bearingDegrees(lastFixLat, lastFixLng, dest.lat, dest.lng)
        pushBoth(BleVehicleProfile.PAYLOAD_TBT, VehiclePayloadCodec.tbt(
            BleVehicleProfile.TBT_CONTINUE_STRAIGHT,
            (dest.label ?: "Destination") + " · " + formatDistance(dist) + " " + compass8(bearing),
            dist.toInt()))
    }

    private fun haversineMeters(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371000.0
        val dLa = Math.toRadians(la2 - la1); val dLo = Math.toRadians(lo2 - lo1)
        val a = Math.sin(dLa / 2) * Math.sin(dLa / 2) +
            Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    private fun bearingDegrees(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val la1r = Math.toRadians(la1); val la2r = Math.toRadians(la2)
        val dLo = Math.toRadians(lo2 - lo1)
        val y = Math.sin(dLo) * Math.cos(la2r)
        val x = Math.cos(la1r) * Math.sin(la2r) - Math.sin(la1r) * Math.cos(la2r) * Math.cos(dLo)
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }

    private fun formatDistance(m: Double): String =
        if (m < 950) "" + m.toInt() + " m"
        else String.format(java.util.Locale.US, "%.1f km", m / 1000)

    private fun compass8(deg: Double): String =
        listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(Math.round(deg / 45) % 8).toInt()]

    private fun startMediaUpdates() {
        mediaPollJob?.cancel()
        mediaPollJob = scope.launch {
            while (isActive) {
                delay(2_000)
                runCatching { MediaBridge.pollAndPush(context) }
            }
        }
    }

    private fun reconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(2000)
            if (_state.value.enabled && _state.value.link == LinkStatus.OFF) startInternal(autoReconnect = true)
        }
    }

    // ---------------------------------------------------------------- call feed (t=1)

    private fun hasCallPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    private fun registerCallFeed() {
        val tm = telephony ?: return
        if (!hasCallPermission()) { log("call feed idle: READ_PHONE_STATE not granted"); return }
        if (callStateFeed.get() != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) = pushCallState(state)
            }
            runCatching { tm.registerTelephonyCallback(context.mainExecutor, callback) }
                .onFailure { log("Phone state unavailable"); return }
            callStateFeed.set(callback)
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    if (state != 0 && !phoneNumber.isNullOrBlank()) onCallerNameCaptured(phoneNumber, phoneNumber)
                    pushCallState(state)
                }
            }
            runCatching { tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
                .onFailure { log("Phone state unavailable"); return }
            callStateFeed.set(listener)
        }
        update { it.copy(callFeedActive = true) }
        log("call feed active")
    }

    private fun unregisterCallFeed() {
        pendingRing?.cancel()
        phoneCall.update(0)
        phoneCall.clearIdentity()
        val feed = callStateFeed.getAndSet(null) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) telephony?.unregisterTelephonyCallback(feed as TelephonyCallback)
            else @Suppress("DEPRECATION") telephony?.listen(feed as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
        }
        update { it.copy(callFeedActive = false) }
    }

    private fun pushCallState(state: Int) {
        val label = when (state) {
            android.telephony.TelephonyManager.CALL_STATE_RINGING -> "ringing"
            android.telephony.TelephonyManager.CALL_STATE_OFFHOOK -> "offhook"
            else -> "idle"
        }
        log("call state: $label")
        if (!feedsAllowed() || !hasCallPermission()) return
        if (state != TelephonyManager.CALL_STATE_IDLE) {
            sampleCall?.cancel()
            sampleCall = null
        }
        pendingRing?.cancel()
        val payload = phoneCall.update(state)
        if (state == 0 && (sampleCall != null || WhatsAppNotificationListener.waCallActive)) return
        if (state == TelephonyManager.CALL_STATE_RINGING && phoneCall.name.isBlank()) {
            // CallStyle and Telephony callbacks arrive in either order. Avoid flashing a blank
            // name on dashboards that only render the first ringing packet.
            WhatsAppNotificationListener.restoreCalls()
            if (phoneCall.name.isBlank()) pendingRing = scope.launch {
                delay(300)
                if (phoneCall.state == state && phoneCall.name.isBlank()) {
                    pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL,
                        VehiclePayloadCodec.phoneCall("Incoming call", state, false), priority = true)
                }
            }
            return
        }
        pushBoth(BleVehicleProfile.PAYLOAD_PHONE_CALL, payload, priority = true)
    }

    /** Called by the foreground service when it starts (boot / restore path). */
    fun onServiceStarted() {
        if (_state.value.enabled && _state.value.link == LinkStatus.OFF && hasBluetoothAccess() && adapter?.isEnabled == true) {
            startInternal(autoReconnect = true)
        }
    }
}
