package io.ather.pro.ble

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import io.ather.pro.appContainer

/** Shared by the phone controls and the paired scooter's joystick. */
object MediaBridge {
    @Volatile var listenerComponent: ComponentName? = null
    private var lastPushAt = 0L
    private var lastTrack = ""
    private var lastArtist = ""
    private var lastPlaying = false

    private fun activeController(context: Context): MediaController? {
        val component = listenerComponent ?: ComponentName(context, WhatsAppNotificationListener::class.java)
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull() ?: return null
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
            ?: sessions.firstOrNull { it.playbackState != null }
    }

    fun sendCommand(context: Context, cmd: Int): String {
        val session = activeController(context)
        val playback = session?.playbackState
        val action = musicAction(cmd, playback?.state == PlaybackState.STATE_PLAYING)
            ?: return "Unknown music button"
        val audio = context.getSystemService(AudioManager::class.java) ?: return "Audio unavailable"
        return runCatching {
            if (action == MusicAction.LOUDER || action == MusicAction.QUIETER) {
                val direction = if (action == MusicAction.LOUDER) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                if (session?.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) {
                    session.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
                } else {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
                }
            } else {
                val actions = playback?.actions ?: 0L
                val controls = session?.transportControls
                when {
                    controls != null && action == MusicAction.PREVIOUS && actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L ->
                        controls.skipToPrevious()
                    controls != null && action == MusicAction.NEXT && actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L ->
                        controls.skipToNext()
                    controls != null && action == MusicAction.PLAY && actions and PlaybackState.ACTION_PLAY != 0L -> controls.play()
                    controls != null && action == MusicAction.PAUSE && actions and PlaybackState.ACTION_PAUSE != 0L -> controls.pause()
                    else -> {
                        val code = when (action) {
                            MusicAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                            MusicAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        }
                        // Some players support only media keys. Send one down/up pair to one target.
                        for (event in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                            val key = KeyEvent(event, code)
                            if (session == null) audio.dispatchMediaKeyEvent(key)
                            else session.dispatchMediaButtonEvent(key)
                        }
                    }
                }
            }
            if (session == null && cmd == BleVehicleProfile.CMD_MEDIA_TOGGLE) "Play / pause" else action.label
        }.getOrElse { "Music control unavailable" }
    }

    fun pollAndPush(context: Context, force: Boolean = false) {
        val link = context.appContainer.vehicleLink
        if (!link.feedsAllowed()) return
        val controller = activeController(context)
        val metadata = controller?.metadata
        val track = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            .ifBlank { metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty() }
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
            .ifBlank { metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty() }
        val playback = controller?.playbackState
        val playing = playback?.state == PlaybackState.STATE_PLAYING
        val now = SystemClock.elapsedRealtime()
        val changed = track != lastTrack || artist != lastArtist || playing != lastPlaying
        if (!force && !changed && (track.isBlank() || now - lastPushAt < 20_000)) return
        val duration = (metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0)
        val elapsed = if (playing && playback.lastPositionUpdateTime > 0L) {
            ((now - playback.lastPositionUpdateTime) * playback.playbackSpeed).toLong()
        } else 0L
        val position = ((playback?.position ?: 0L) + elapsed).coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        val hadTrack = lastTrack.isNotBlank()
        lastTrack = track
        lastArtist = artist
        lastPlaying = playing
        lastPushAt = now
        link.updateMusic(track, artist, playing)
        if (track.isNotBlank() || hadTrack || force) {
            link.sendMedia(track, artist, playing, (position / 1000).toInt(), (duration / 1000).toInt())
        }
    }

    fun reset() {
        lastTrack = ""
        lastArtist = ""
        lastPlaying = false
        lastPushAt = 0L
    }
}
