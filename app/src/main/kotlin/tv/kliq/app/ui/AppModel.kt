package tv.kliq.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import tv.kliq.app.ui.util.Strings
import tv.kliq.app.AppGraph
import tv.kliq.app.KliqApplication
import tv.kliq.app.data.Settings
import tv.kliq.app.data.StartScreen
import tv.kliq.app.ui.live.LiveModel
import tv.kliq.app.ui.vod.VodModel
import tv.kliq.core.vod.VodKind
import tv.kliq.app.update.AppUpdater
import tv.kliq.app.work.RefreshWorker

enum class Tab { HOME, LIVE, MOVIES, SERIES, FAVORITES, SEARCH, SETTINGS }

/** Screens that open on top of a tab. */
sealed interface Page {
    data object Countries : Page
    data object Playlists : Page
    data class PlaylistForm(val id: Long?) : Page
    data class PlaylistDetail(val id: Long) : Page
    data object GuideSources : Page
    data object Playback : Page
    data object Appearance : Page
    data object HomeLayout : Page
    data object HiddenChannels : Page
    data object FavoriteOrder : Page
    data class GroupOrder(val id: Long, val name: String) : Page
    data class Group(val id: Long) : Page
    data object Groups : Page
    data object About : Page
    data class Document(val title: String, val asset: String) : Page
    data class ChannelEditor(val id: Long) : Page
    data class GuideMatch(val id: Long) : Page
    /** One movie or series. */
    data class Title(val id: Long) : Page
    /** Every title of a [category], or of the whole library when it is null. */
    data class Titles(val kind: VodKind, val category: Long?, val name: String) : Page
}

class AppModel(application: Application) : AndroidViewModel(application) {
    val graph: AppGraph = (application as KliqApplication).graph
    val live = LiveModel(graph, viewModelScope)
    val vod: VodModel = VodModel(graph, viewModelScope) { live.stop() }
    val updater: AppUpdater? = graph.updater

    /** Null only during the first moments of a cold start, while the splash screen is still up. */
    val settings: StateFlow<Settings?> = graph.settings.settings.onEach { withContext(Dispatchers.IO) { Strings.use(graph.context, it.language) } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var tab by mutableStateOf(Tab.HOME); private set
    val pages = mutableStateListOf<Page>()
    var pictureInPicture by mutableStateOf(false)
    /** The version the viewer chose to leave for later. It is offered again next time the app opens. */
    var updateLater by mutableStateOf<String?>(null)

    init {
        viewModelScope.launch {
            val first = graph.settings.current()
            graph.player.applySettings(first)
            live.start(first); vod.start()
            if (first.onboarded) applyStart(first)
            launch { graph.settings.settings.collect { graph.player.applySettings(it); live.onSettings(it) } }
            refreshDue()
            updater?.check()
        }
    }

    private fun applyStart(s: Settings) {
        when (s.startScreen) {
            StartScreen.HOME -> tab = Tab.HOME
            StartScreen.LIVE -> tab = Tab.LIVE
            StartScreen.LAST_CHANNEL -> { tab = Tab.LIVE; s.lastChannel?.let { live.tune(it); live.fullscreen = true } }
        }
    }

    fun open(target: Tab) { pages.clear(); tab = target }
    fun browse(filter: tv.kliq.app.data.ChannelFilter) { live.choose(filter); open(Tab.LIVE) }
    fun push(page: Page) { if (pages.lastOrNull() != page) pages.add(page) }
    fun pop() { pages.removeLastOrNull() }

    /** Starts a channel from anywhere in the app and shows it in Live TV. */
    fun watch(channelId: Long, fullscreen: Boolean) { pages.clear(); tab = Tab.LIVE; live.tune(channelId); live.fullscreen = fullscreen }

    /** A channel, movie or episode has the whole screen. */
    val fullscreen get() = live.fullscreen || vod.playing != null

    /** Returns false when Back should leave the app. */
    fun back(): Boolean = when {
        vod.playing != null -> { vod.stop(); true }
        live.fullscreen -> { live.fullscreen = false; true }
        pages.isNotEmpty() -> { pop(); true }
        tab != Tab.HOME -> { tab = Tab.HOME; true }
        else -> false
    }

    fun finishOnboarding() {
        viewModelScope.launch {
            graph.settings.update { it.copy(onboarded = true) }
            RefreshWorker.schedule(getApplication(), false)
            RefreshWorker.runNow(getApplication())
        }
    }

    fun change(block: (Settings) -> Settings) { viewModelScope.launch { graph.settings.update(block) } }
    fun launch(block: suspend () -> Unit) { viewModelScope.launch { block() } }

    fun onForeground() { if (settings.value != null) viewModelScope.launch { refreshDue() } }

    /** A TV is often asleep or offline when the six-hour check comes round, so opening the app catches up. */
    private suspend fun refreshDue() {
        val s = graph.settings.current(); if (!s.onboarded) return
        if (s.refreshOnWifiOnly && getApplication<android.app.Application>().getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered) return
        graph.playlists.applyNewRules(graph.settings)
        if (graph.playlists.due().isNotEmpty() || graph.playlists.vodDue().isNotEmpty() || graph.epg.due().isNotEmpty()) RefreshWorker.runNow(getApplication())
    }

    override fun onCleared() { graph.player.stop(); graph.player.onSkip = null }
}
