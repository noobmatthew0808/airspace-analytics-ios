package se.andynet.skyapp

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import se.andynet.skyapp.data.Http
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.playback.PlayerConnection
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.push.AlertNotifications
import se.andynet.skyapp.push.PushManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Holds the app-wide singletons. Small enough that no DI framework is needed. */
class SkyApp : Application(), SingletonImageLoader.Factory {
    lateinit var settings: SettingsRepository
        private set
    /** The app's connection to the playback service (live radio, recordings). */
    lateinit var player: PlayerConnection
        private set
    /** Work that outlives screens: push registration, showing notifications. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Current settings, for code outside Compose (API base URLs). */
    lateinit var current: StateFlow<AppSettings>
        private set
    lateinit var push: PushManager
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        player = PlayerConnection(this).also { it.connect() }
        current = settings.settings.stateIn(scope, SharingStarted.Eagerly, AppSettings())
        push = PushManager(this, settings, scope) { current.value.alertsUrl }
        AlertNotifications.createChannels(this)
    }

    val http get() = Http.client

    /** Coil loads images through our OkHttp client, so they carry the app's User-Agent. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .crossfade(true)
            .build()
}
