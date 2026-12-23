package io.ather.pro.ble

import java.util.UUID

internal enum class MusicAction(val label: String) {
    PREVIOUS("Previous track"), PLAY("Play"), PAUSE("Pause"), NEXT("Next track"),
    LOUDER("Volume up"), QUIETER("Volume down")
}

internal fun musicAction(command: Int, playing: Boolean): MusicAction? = when (command) {
    BleVehicleProfile.CMD_MEDIA_PREVIOUS -> MusicAction.PREVIOUS
    BleVehicleProfile.CMD_MEDIA_TOGGLE -> if (playing) MusicAction.PAUSE else MusicAction.PLAY
    BleVehicleProfile.CMD_MEDIA_NEXT -> MusicAction.NEXT
    BleVehicleProfile.CMD_VOLUME_UP -> MusicAction.LOUDER
    BleVehicleProfile.CMD_VOLUME_DOWN -> MusicAction.QUIETER
    else -> null
}

internal fun dashService(type: Int): UUID = when (type) {
    BleVehicleProfile.PAYLOAD_MEDIA, BleVehicleProfile.PAYLOAD_ALBUM_ART -> BleVehicleProfile.MEDIA_SERVICE
    BleVehicleProfile.PAYLOAD_WHATSAPP -> BleVehicleProfile.SOCIAL_SERVICE
    BleVehicleProfile.PAYLOAD_TBT -> BleVehicleProfile.TBT_SERVICE
    BleVehicleProfile.PAYLOAD_VOICE -> BleVehicleProfile.VOICE_SERVICE
    else -> BleVehicleProfile.CALL_SERVICE
}

/** The dash negotiates its transport after subscribing. Do not send private data until the
 * identity write succeeds. A new MTU, bond or ignition event restarts this sequence. */
internal suspend fun deliverDashIdentity(
    wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    write: suspend () -> Boolean
): Boolean {
    for (delayMs in listOf(700L, 1200L, 2500L)) {
        wait(delayMs)
        if (write()) return true
    }
    return false
}

/** Only the first subscription to the call channel starts the handshake. */
internal class DashSubscriptions {
    private val services = mutableSetOf<UUID>()

    @Synchronized fun set(service: UUID, enabled: Boolean): Boolean =
        if (enabled) services.add(service) else services.remove(service)

    @Synchronized fun ready(service: UUID): Boolean =
        BleVehicleProfile.CALL_SERVICE in services && service in services

    @Synchronized fun enabled(service: UUID): Boolean = service in services

    @Synchronized fun clear() = services.clear()
}

/** Never interpret a fragment of a longer payload as a button press. */
internal fun dashCommand(channel: UUID, bytes: ByteArray): Int? {
    if (channel != BleVehicleProfile.COMMAND_CHAR && channel != BleVehicleProfile.NOTIFY_CHAR) return null
    return bytes.singleOrNull()?.toInt()?.and(0xff)
}

internal class DashCall {
    var state = 0
        private set
    var name = ""
        private set
    var number = ""
        private set

    fun update(next: Int): ByteArray {
        if ((next == 0 && state != 0) || (next == 1 && state == 2)) clearIdentity()
        state = next
        return VehiclePayloadCodec.phoneCall(name, next, false)
    }

    fun clearIdentity() {
        name = ""
        number = ""
    }

    // A dialer notification can arrive before or after the phone state callback.
    fun identify(display: String, phone: String): ByteArray? {
        if (display.isBlank()) return null
        if (phone.isNotBlank()) number = phone
        if (name == display) return null
        name = display
        return if (state == 0) null else VehiclePayloadCodec.phoneCall(name, state, false)
    }
}
