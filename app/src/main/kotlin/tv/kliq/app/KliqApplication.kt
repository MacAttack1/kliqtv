package tv.kliq.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tv.kliq.app.data.ChannelRepository
import tv.kliq.app.data.EpgRepository
import tv.kliq.app.data.KeystoreSecretBox
import tv.kliq.app.data.PlaylistRepository
import tv.kliq.app.data.RegistryStore
import tv.kliq.app.data.SecretBox
import tv.kliq.app.data.SettingsStore
import tv.kliq.app.data.VodRepository
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.Http
import tv.kliq.app.playback.PlaybackEngine
import tv.kliq.app.update.AppUpdater
import tv.kliq.app.update.createUpdater
import tv.kliq.app.work.RefreshWorker

/**
 * Hand-written dependency graph. Everything is lazy, so a cold start creates only what the first
 * screen uses. The graph is small enough that Hilt would add build time and startup work for nothing.
 */
open class AppGraph(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    open val db: KliqDatabase by lazy { KliqDatabase.open(context) }
    open val secrets: SecretBox by lazy { KeystoreSecretBox() }
    open val settings by lazy { SettingsStore(context) }
    val http by lazy { Http.client() }
    private val downloader by lazy { Downloader(http, context.cacheDir) }
    val registry by lazy { RegistryStore({ context.assets.open("epg-sources.json").bufferedReader().use { it.readText() } }, File(context.filesDir, "epg-sources.json"), BuildConfig.REGISTRY_URL, downloader) }
    val playlists by lazy { PlaylistRepository(db, secrets, downloader, context.contentResolver, File(context.filesDir, "playlists")) }
    private val countryLimit by lazy { settings.settings.map { it.countryLimit }.distinctUntilChanged() }
    val channels by lazy { ChannelRepository(db, countryLimit) }
    val vod by lazy { VodRepository(db, playlists, downloader, countryLimit) }
    val epg by lazy { EpgRepository(db, secrets, downloader, registry) }
    /** Null in the Google Play version. */
    open val updater: AppUpdater? by lazy { createUpdater(context, http) }
    val player by lazy { PlaybackEngine(context, http, scope) { id, seconds -> scope.launch { channels.recordWatch(id, seconds) } } }
}

open class KliqApplication : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        if (!::graph.isInitialized) graph = AppGraph(this)
        graph.scope.launch { if (graph.settings.current().onboarded) RefreshWorker.schedule(this@KliqApplication, graph.settings.current().refreshOnWifiOnly) }
    }

    /** Logos are small and plentiful. Tight limits keep thousands of them from crowding out playback. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val small = manager.isLowRamDevice || manager.memoryClass <= 128
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { graph.http })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(if (small) 8L * 1024 * 1024 else 24L * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("logos")).maxSizeBytes(48L * 1024 * 1024).build() }
            .allowRgb565(small).build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) SingletonImageLoader.get(this).memoryCache?.clear()
    }
}
