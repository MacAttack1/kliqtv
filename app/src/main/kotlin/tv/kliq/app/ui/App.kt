package tv.kliq.app.ui

import androidx.compose.ui.platform.LocalContext
import tv.kliq.app.ui.components.KDialog
import tv.kliq.app.update.UpdateState
import tv.kliq.app.ui.util.tr
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.ui.live.ChannelActions
import tv.kliq.app.ui.live.FullscreenPlayer
import tv.kliq.app.ui.live.LiveScreen
import tv.kliq.app.ui.live.LocalVideoPlacement
import tv.kliq.app.ui.live.PlaybackStatus
import tv.kliq.app.ui.live.VideoHost
import tv.kliq.app.ui.live.VideoPlacement
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.vod.TitlePage
import tv.kliq.app.ui.vod.TitlesPage
import tv.kliq.app.ui.vod.VodPlayer
import tv.kliq.app.ui.vod.VodScreen
import tv.kliq.core.vod.VodKind

/**
 * Root of the app. Three layers: the current screen, the single video surface, and what floats over
 * full-screen video. The order lets the picture grow to full screen without being rebuilt.
 */
@Composable
fun KliqApp(app: AppModel, settings: Settings, activity: Activity?, onPip: (() -> Unit)? = null) {
    val placement = remember { VideoPlacement() }; val live = app.live; val player = app.graph.player
    var actions by remember { mutableStateOf<ChannelRow?>(null) }
    val fullscreen = app.fullscreen || app.pictureInPicture; val vod = app.vod
    // Held here so a page keeps its place while a TV drops its views to make room for video.
    val saved = rememberSaveableStateHolder()

    CompositionLocalProvider(LocalVideoPlacement provides placement) {
        Box(Modifier.fillMaxSize().background(Kliq.colors.background).onPreviewKeyEvent { liveKeys(app, it.key, it.type) }) {
            if (!settings.onboarded) Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { Onboarding(app) }
            else {
                BackHandler(app.fullscreen || app.pages.isNotEmpty() || app.tab != Tab.HOME) { app.back() }
                if (!app.pictureInPicture) Shell(app, settings, activity, saved, hidden = fullscreen)
                VideoHost(player, placement, fullscreen, settings.aspect, overlay = {
                    PlaybackStatus(live, player, compact = true)
                    if (Kliq.form.isTouch) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = tr("Full screen")) { if (app.tab == Tab.LIVE && app.pages.isEmpty()) live.fullscreen = true else app.open(Tab.LIVE) })
                })
                if (live.fullscreen && !app.pictureInPicture && live.playing != null) FullscreenPlayer(live, player, settings, app::change, onExit = { live.fullscreen = false }, onPip = onPip, onActions = { actions = it })
                if (vod.playing != null && !app.pictureInPicture) VodPlayer(vod, player, settings, app::change, onPip)
                if (!fullscreen) UpdateOffer(app)
                actions?.let { ChannelActions(app, it) { actions = null } }
            }
        }
    }
}

/** Offers a new version once each time the app opens, and never over full-screen video. */
@Composable
private fun UpdateOffer(app: AppModel) {
    val updater = app.updater ?: return; val state by updater.state.collectAsState(); val update = (state as? UpdateState.Available)?.update ?: return
    if (app.updateLater == update.version) return
    val context = LocalContext.current
    KDialog({ app.updateLater = update.version }, tr("KLIQ TV {0} is ready", update.version), tr("Downloads the new version, then asks before installing"), tr("Update now"), {
        app.updateLater = update.version; app.push(Page.About) // About shows the download as it runs
        app.launch { updater.install(context, update) }
    })
}

/** Remote buttons that mean the same thing everywhere in Live TV. */
private fun liveKeys(app: AppModel, key: Key, type: KeyEventType): Boolean {
    if (app.vod.playing != null || app.tab != Tab.LIVE || app.pages.isNotEmpty() || app.live.playing == null && app.live.ids.isEmpty()) return false
    val down = type == KeyEventType.KeyDown
    val digit = when (key) { Key.Zero, Key.NumPad0 -> 0; Key.One, Key.NumPad1 -> 1; Key.Two, Key.NumPad2 -> 2; Key.Three, Key.NumPad3 -> 3; Key.Four, Key.NumPad4 -> 4; Key.Five, Key.NumPad5 -> 5; Key.Six, Key.NumPad6 -> 6; Key.Seven, Key.NumPad7 -> 7; Key.Eight, Key.NumPad8 -> 8; Key.Nine, Key.NumPad9 -> 9; else -> -1 }
    when {
        digit >= 0 -> if (down) app.live.digit(digit)
        key == Key.ChannelUp || key == Key.MediaNext -> if (down) app.live.zap(1)
        key == Key.ChannelDown || key == Key.MediaPrevious -> if (down) app.live.zap(-1)
        key == Key.LastChannel -> if (down) app.live.recall()
        key == Key.MediaPlayPause || key == Key.MediaPlay || key == Key.MediaPause -> if (down) app.graph.player.togglePlay()
        key == Key.MediaStop -> if (down) app.live.stop()
        else -> return false
    }
    return true
}

@Composable
private fun Shell(app: AppModel, settings: Settings, activity: Activity?, saved: SaveableStateHolder, hidden: Boolean) {
    val tv = Kliq.form.isTv; val rail = remember { FocusRequester() }; val entry = remember { FocusRequester() }
    // A TV shows video only in Live TV, so leaving it should not leave a voice talking.
    if (tv) LaunchedEffect(app.tab) { if (app.tab != Tab.LIVE) app.live.stop() }
    if (tv && hidden) {
        // Focus lives in the player now. Keep Live TV's place in its model and drop the views, which frees memory for video.
        return
    }
    val content: @Composable () -> Unit = {
        val page = app.pages.lastOrNull()
        val key: String = page?.let { "${app.pages.size}:$it" } ?: app.tab.name
        saved.SaveableStateProvider(key) { if (page != null) PageContent(app, settings, page, activity) else TabContent(app, settings, rail.takeIf { tv }, entry) }
        // A closed page starts fresh next time. Tabs keep their place.
        DisposableEffect(key) { onDispose { if (page != null && page !in app.pages) saved.removeState(key) } }
    }
    when {
        tv -> Box(Modifier.fillMaxSize()) {
            val withRail = app.pages.isEmpty()
            Box(Modifier.fillMaxSize().padding(start = if (withRail) RailWidth else androidx.compose.ui.unit.Dp(0f))) { content() }
            if (withRail) TvRail(app.tab, { t -> if (t == app.tab) runCatching { entry.requestFocus() } else app.open(t) }, rail)
        }
        // A phone on its side has little height, so its tabs move to the side as well.
        railShown() -> Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            TabletRail(app.tab, app::open)
            Column(Modifier.weight(1f)) { Box(Modifier.weight(1f)) { content() }; if (app.tab != Tab.LIVE || app.pages.isNotEmpty()) MiniPlayer(app) }
        }
        else -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            Box(Modifier.weight(1f)) { content() }
            if (app.tab != Tab.LIVE || app.pages.isNotEmpty()) MiniPlayer(app)
            BottomBar(app.tab, app::open)
        }
    }
}

/** Touch screens with room at the side list every tab there. A phone held upright has the short bottom bar. */
@Composable
fun railShown() = Kliq.form == FormFactor.TABLET || LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

@Composable
private fun TabContent(app: AppModel, settings: Settings, rail: FocusRequester?, entry: FocusRequester) = when (app.tab) {
    Tab.HOME -> HomeScreen(app, settings, entry)
    Tab.LIVE -> LiveScreen(app, settings, rail, entry)
    Tab.MOVIES -> VodScreen(app, settings, VodKind.MOVIE, entry)
    Tab.SERIES -> VodScreen(app, settings, VodKind.SERIES, entry)
    Tab.FAVORITES -> FavoritesScreen(app, settings, entry)
    Tab.SEARCH -> SearchScreen(app, entry)
    Tab.SETTINGS -> SettingsScreen(app, settings, entry)
}

@Composable
private fun PageContent(app: AppModel, settings: Settings, page: Page, activity: Activity?) = when (page) {
    Page.Countries -> CountriesPage(app, settings)
    Page.Playlists -> PlaylistsPage(app)
    is Page.PlaylistForm -> PlaylistFormPage(app, page.id)
    is Page.PlaylistDetail -> PlaylistDetailPage(app, page.id)
    Page.GuideSources -> GuideSourcesPage(app, settings)
    Page.Playback -> PlaybackPage(app, settings)
    Page.Appearance -> AppearancePage(app, settings)
    Page.HomeLayout -> HomeLayoutPage(app, settings)
    Page.HiddenChannels -> HiddenChannelsPage(app)
    Page.FavoriteOrder -> OrderPage(app, tr("Order of favorites"), ChannelFilter.Favorites) { app.graph.channels.reorderFavorites(it) }
    is Page.GroupOrder -> OrderPage(app, page.name, ChannelFilter.Custom(page.id)) { app.graph.channels.reorderGroup(page.id, it) }
    is Page.Group -> GroupPage(app, page.id)
    Page.Groups -> GroupsPage(app)
    Page.About -> AboutPage(app)
    is Page.Document -> DocumentPage(app, page.title, page.asset)
    is Page.ChannelEditor -> ChannelEditorPage(app, page.id)
    is Page.Title -> TitlePage(app, page.id)
    is Page.Titles -> TitlesPage(app, page)
    is Page.GuideMatch -> GuideMatchPage(app, page.id)
}
