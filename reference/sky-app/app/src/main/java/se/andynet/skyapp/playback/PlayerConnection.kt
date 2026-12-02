package se.andynet.skyapp.playback

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlayKind { NONE, LIVE, RECORDING }

/** What the mini player and Radio tab show. */
data class NowPlaying(
    val kind: PlayKind = PlayKind.NONE,
    /** Stable id of what's loaded: "live:/essl.mp3" or "rec:<transmission start>". */
    val mediaId: String? = null,
    /** For live: the station name; [subtitle] has the last heard frequency (the stream's ICY title). */
    val title: String? = null,
    val subtitle: String? = null,
    /** The user wants it to play (it may still be buffering or reconnecting). */
    val wantsToPlay: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Live stream dropped and the service is retrying. */
    val reconnecting: Boolean = false,
)

/**
 * The app's handle on [PlaybackService], through a Media3 [MediaController]. One per app,
 * created in [se.andynet.skyapp.SkyApp]. Must be used on the main thread.
 */
class PlayerConnection(private val context: Context) {
    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()

    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state.asStateFlow()

    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.onFailure { Log.w(TAG, "controller failed", it) }.getOrNull()
                ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = update(player)
            })
            update(c)
            pending.forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: run { pending += block; connect() }
    }

    /** Plays a live stream from the live edge. [stationName] shows until the stream sends a title. */
    fun playLive(url: String, mountPath: String, stationName: String, description: String?) = withController { c ->
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaId(PlaybackService.LIVE_PREFIX + mountPath)
            .setMediaMetadata(
                // No title on purpose: the item's title would take precedence over the stream's
                // ICY title, which is what's on air now. The station goes in artist instead.
                MediaMetadata.Builder()
                    .setArtist(stationName)
                    .setAlbumTitle(description)
                    .setStation(stationName)
                    .build()
            )
            .build()
        c.setMediaItem(item)
        c.prepare()
        c.play()
    }

    /** Plays a recorded clip of [durationMs] (or to the end of the file if null). */
    fun playRecording(url: String, id: String, title: String, subtitle: String, durationMs: Long?) = withController { c ->
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaId(PlaybackService.RECORDING_PREFIX + id)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(subtitle).build())
            .apply {
                if (durationMs != null) {
                    setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(durationMs).build())
                }
            }
            .build()
        c.setMediaItem(item)
        c.prepare()
        c.play()
    }

    fun togglePlayPause() = withController { c ->
        if (c.playWhenReady) {
            c.pause()
        } else {
            // A paused live stream is disconnected (see PlaybackService): prepare again.
            if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) {
                if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
                c.prepare()
            }
            c.play()
        }
    }

    fun stop() = withController { c ->
        c.stop()
        c.clearMediaItems()
    }

    private fun update(p: Player) {
        val item = p.currentMediaItem
        val id = item?.mediaId
        val kind = when {
            id == null -> PlayKind.NONE
            id.startsWith(PlaybackService.LIVE_PREFIX) -> PlayKind.LIVE
            else -> PlayKind.RECORDING
        }
        // For live, the player's metadata title is the stream's ICY title ("SAAB TOWER 118.805").
        val station = item?.mediaMetadata?.station?.toString()
        val playerTitle = p.mediaMetadata.title?.toString()
        _state.value = NowPlaying(
            kind = kind,
            mediaId = id,
            title = if (kind == PlayKind.LIVE) station else item?.mediaMetadata?.title?.toString(),
            subtitle = if (kind == PlayKind.LIVE) playerTitle?.takeIf { it.isNotBlank() && it != station }?.let { "Last heard: $it" }
            else item?.mediaMetadata?.artist?.toString(),
            // A finished clip keeps playWhenReady=true; it isn't "playing" any more.
            wantsToPlay = p.playWhenReady && p.playbackState != Player.STATE_ENDED,
            isPlaying = p.isPlaying,
            isBuffering = p.playbackState == Player.STATE_BUFFERING,
            reconnecting = kind == PlayKind.LIVE && p.playWhenReady && p.playerError != null,
        )
    }

    companion object {
        private const val TAG = "PlayerConnection"
    }
}
