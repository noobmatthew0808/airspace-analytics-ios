package se.andynet.skyapp.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import se.andynet.skyapp.MainActivity
import se.andynet.skyapp.data.Http

/**
 * Plays live airband audio and recordings. Media3 handles the rest for us:
 * the media notification, lock screen and system "now playing" controls, Bluetooth/headset
 * buttons and running as a foreground service while playing.
 *
 * On top of that, for the **live** stream:
 * - pausing disconnects, so resuming starts at the live edge instead of old buffered audio;
 * - when the connection drops, it reconnects with back-off (1 s → 30 s), and right away when
 *   the network comes back.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val main = Handler(Looper.getMainLooper())
    private var retryDelayMs = INITIAL_RETRY_MS
    private val retry = Runnable { reconnect() }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        val dataSource = OkHttpDataSource.Factory(Http.client).setUserAgent(Http.USER_AGENT)
        // Small buffers: start quickly and stay close to live. The stream is only ~48 kbit/s.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 2_000,
                /* maxBufferMs = */ 8_000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000,
            )
            .build()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK) // keep CPU and Wi-Fi awake while playing
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "playback error (${error.errorCodeName})", error)
                if (isLive() && player.playWhenReady) scheduleReconnect()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retryDelayMs = INITIAL_RETRY_MS
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && isLive()) {
                    // Paused live: drop the connection. Play prepares again at the live edge.
                    main.removeCallbacks(retry)
                    player.stop()
                }
            }
        })

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).build()

        // Reconnect as soon as a network is back, instead of waiting for the back-off.
        val cm = getSystemService(ConnectivityManager::class.java)
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post {
                    if (isLive() && player.playWhenReady && player.playerError != null) {
                        main.removeCallbacks(retry)
                        retryDelayMs = INITIAL_RETRY_MS
                        reconnect()
                    }
                }
            }
        }.also { cm.registerDefaultNetworkCallback(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops the service only if nothing is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(retry)
        networkCallback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    private fun isLive() = player.currentMediaItem?.mediaId?.startsWith(LIVE_PREFIX) == true

    private fun scheduleReconnect() {
        main.removeCallbacks(retry)
        Log.i(TAG, "reconnecting in ${retryDelayMs} ms")
        main.postDelayed(retry, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_RETRY_MS)
    }

    private fun reconnect() {
        if (!isLive() || !player.playWhenReady) return
        player.prepare()
    }

    companion object {
        private const val TAG = "PlaybackService"
        const val LIVE_PREFIX = "live:"
        const val RECORDING_PREFIX = "rec:"
        private const val INITIAL_RETRY_MS = 1_000L
        private const val MAX_RETRY_MS = 30_000L
    }
}
