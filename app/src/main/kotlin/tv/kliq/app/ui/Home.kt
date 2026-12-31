package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.HomeSection
import tv.kliq.app.data.NowNext
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.PlaylistEntity
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.data.VodFilter
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.vod.Shelf
import tv.kliq.app.ui.vod.VodActions
import tv.kliq.app.ui.components.ChannelLogo
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.Notice
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.components.SectionTitle
import tv.kliq.app.ui.components.TvScroll
import tv.kliq.app.ui.components.Wordmark
import tv.kliq.app.ui.components.mutedColor
import tv.kliq.app.ui.live.ChannelActions
import tv.kliq.app.ui.live.NoChannels
import tv.kliq.app.ui.live.categoryName
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.minutesLeft
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.core.category.Category
import tv.kliq.core.guide.progress

class ChannelNow(val channel: ChannelRow, val guide: NowNext)

private class HomeData(val rows: Map<HomeSection, List<ChannelNow>>, val playlists: List<PlaylistEntity>, val starters: List<Pair<Category, List<ChannelNow>>>)

suspend fun AppModel.withGuide(rows: List<ChannelRow>): List<ChannelNow> {
    val guide = graph.channels.nowNext(rows.mapNotNull { it.epgChannelId })
    return rows.map { ChannelNow(it, it.epgChannelId?.let(guide::get) ?: NowNext(null, null)) }
}

fun homeSectionName(s: HomeSection) = when (s) { HomeSection.CONTINUE -> tr("Continue watching"); HomeSection.FAVORITES -> tr("Favorites"); HomeSection.RECENT -> tr("Recently watched"); HomeSection.ON_NOW -> tr("On now"); HomeSection.CATEGORIES -> tr("Browse channels"); HomeSection.ADDED -> tr("New in your playlists"); HomeSection.PLAYLISTS -> tr("Your playlists"); HomeSection.WATCHING -> tr("Continue movies and series"); HomeSection.NEW_VOD -> tr("New movies and series") }

private const val HOME_ROW = 20
private const val ON_NOW_POOL = 80
private const val REFRESH_REST = 1_000L

@Composable
fun HomeScreen(app: AppModel, settings: Settings, entry: FocusRequester) {
    val changes by app.graph.channels.changes.collectAsState(0); val playlists by app.graph.playlists.playlists.collectAsState(null)
    var data by remember { mutableStateOf<HomeData?>(null) }; var actions by remember { mutableStateOf<ChannelRow?>(null) }; var title by remember { mutableStateOf<VodRow?>(null) }
    LaunchedEffect(app.vod.version) { app.vod.loadShelf(null, VodFilter.Watching); app.vod.loadShelf(null, VodFilter.All) }
    val leftOut by app.graph.channels.leftOut.collectAsState(0)
    // A guide or playlist import changes the database many times a second. Each load runs to its end and then
    // rests, so the screen fills at once during an import and costs little while it goes on.
    LaunchedEffect(Unit) { snapshotFlow { listOf(changes, app.live.now, playlists, app.live.choices.categories) }.conflate().collect {
        val lists = playlists ?: return@collect
        val c = app.graph.channels
        suspend fun row(f: ChannelFilter, n: Int = HOME_ROW) = app.withGuide(c.rows(c.ids(f, n).asList()))
        val recent = row(ChannelFilter.Recent, HOME_ROW + 1)
        // Something to watch from the first minute, before there is any history. Without a guide it is simply the first channels.
        val first = row(ChannelFilter.All, ON_NOW_POOL); val listed = first.filter { it.guide.now != null }
        val favorites = row(ChannelFilter.Favorites)
        // Until there are favorites or history, a few categories fill the screen with things to watch.
        val starters = if (favorites.isEmpty() && recent.size < 2) app.live.choices.categories.sortedByDescending { it.count }.take(3).map { it.category to row(ChannelFilter.Standard(it.category)) } else emptyList()
        data = HomeData(mapOf(HomeSection.ON_NOW to (listed.ifEmpty { first }).take(HOME_ROW), HomeSection.CONTINUE to recent.take(1), HomeSection.RECENT to recent.drop(1), HomeSection.FAVORITES to favorites, HomeSection.ADDED to row(ChannelFilter.Added)), lists, starters)
        delay(REFRESH_REST)
    } }
    val d = data ?: return SlowLoading()
    if (d.playlists.isEmpty()) { NoChannels(app, entry); return }
    val tv = Kliq.form.isTv; val side = if (tv) 40.dp else Space.l; val wide = railShown()
    FocusScope(entry, Modifier.fillMaxSize()) { TvScroll {
        LazyColumn(Modifier.fillMaxSize().testTag("home"), rememberLazyListState(), PaddingValues(top = if (tv) 32.dp else Space.m, bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(if (tv) 26.dp else Space.xl)) {
            if (!tv) item(key = "brand") { Row(Modifier.fillMaxWidth().padding(start = side, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Wordmark(height = 22.dp); Spacer(Modifier.weight(1f))
                if (!wide) { KIconButton(KIcons.Star, tr("Favorites"), { app.open(Tab.FAVORITES) }); KIconButton(KIcons.Settings, tr("Settings"), { app.open(Tab.SETTINGS) }) }
            } }
            if (leftOut > 0 && d.rows.values.all { it.isEmpty() }) item(key = "countries") { Notice(tr("No channels from your countries"), tr("Your playlist marks all of its channels for other countries."), Modifier.padding(horizontal = side - Space.l), KIcons.Globe) {
                KButton(tr("Change countries"), { app.push(Page.Countries) }, primary = true); KButton(tr("Show other countries"), { app.change { it.copy(showOtherCountries = true) } })
            } }
            settings.homeSections.forEach { section ->
                when (section) {
                    HomeSection.CONTINUE -> d.rows.getValue(section).firstOrNull()?.let { ch -> item(key = section) { ContinueCard(app, ch, Modifier.padding(horizontal = side), { actions = ch.channel }) { app.watch(ch.channel.id, true) } } }
                    HomeSection.WATCHING -> if (!app.vod.shelf(null, VodFilter.Watching).isNullOrEmpty()) item(key = section) { Shelf(app, homeSectionName(section), null, VodFilter.Watching, side, { title = it }, loaded = true) }
                    HomeSection.NEW_VOD -> if (!app.vod.shelf(null, VodFilter.All).isNullOrEmpty()) item(key = section) { Shelf(app, homeSectionName(section), null, VodFilter.All, side, { title = it }, loaded = true) }
                    HomeSection.CATEGORIES -> { val list = app.live.choices.categories.filter { ChannelFilter.Standard(it.category).key !in settings.hiddenFilters }.sortedBy { it.category.ordinal }
                        if (list.isNotEmpty()) item(key = section) { HomeRow(homeSectionName(section), side) { item(key = "all") { KChip(tr("All channels"), false, { app.browse(ChannelFilter.All) }) }; items(list, key = { it.category }) { KChip(categoryName(it.category), false, { app.browse(ChannelFilter.Standard(it.category)) }) } } } }
                    // With one playlist this row would repeat what Live TV already shows.
                    HomeSection.PLAYLISTS -> if (d.playlists.size > 1) item(key = section) { HomeRow(homeSectionName(section), side) { items(d.playlists, key = { it.id }) { PlaylistCard(it) { app.browse(ChannelFilter.Playlist(it.id)) } } } }
                    else -> { val list = d.rows.getValue(section); if (list.isNotEmpty()) item(key = section) { HomeRow(if (section == HomeSection.ON_NOW && list.none { it.guide.now != null }) tr("Your channels") else homeSectionName(section), side) { items(list, key = { it.channel.id }) { ChannelCard(it, app.live.now, "${section.name}:${it.channel.id}", { actions = it.channel }) { app.watch(it.channel.id, true) } } } } }
                }
            }
            d.starters.forEach { (category, list) -> item(key = "starter:$category") { HomeRow(categoryName(category), side) { items(list, key = { it.channel.id }) { ChannelCard(it, app.live.now, "$category:${it.channel.id}", { actions = it.channel }) { app.watch(it.channel.id, true) } } } } }
        }
    } }
    actions?.let { ChannelActions(app, it) { actions = null } }
    title?.let { VodActions(app, it) { title = null } }
}

/** Stays empty for a moment, because a spinner that flashes on every start feels slower than none. */
@Composable
private fun SlowLoading() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(500); show = true }
    if (show) Loading(Modifier.fillMaxSize(), tr("Getting your channels ready")) else Box(Modifier.fillMaxSize())
}

@Composable
private fun HomeRow(title: String, side: androidx.compose.ui.unit.Dp, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
    SectionTitle(title, Modifier.padding(horizontal = side))
    LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(Space.m), content = content)
}

/** The channel last watched, given room because it is the likeliest next tap. */
@Composable
private fun ContinueCard(app: AppModel, item: ChannelNow, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val now = item.guide.now; val clock = rememberClockFormat(); val tv = Kliq.form.isTv
    KSurface(onClick, modifier.widthIn(max = 720.dp).fillMaxWidth().semantics { contentDescription = tr("Continue watching {0}", item.channel.name) }, memo = "continue", onLongClick = onLong, color = Kliq.colors.surface) {
        Row(Modifier.padding(if (tv) 20.dp else Space.l), Arrangement.spacedBy(if (tv) Space.xl else Space.l), Alignment.CenterVertically) {
            ChannelLogo(item.channel.logo, item.channel.name, if (tv) 88.dp else 60.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(if (now != null) tr("Continue watching {0}", item.channel.name) else tr("Continue watching"), style = Kliq.type.label, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now?.title ?: item.channel.name, style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (now != null) { ProgressLine(progress(now.start, now.stop, app.live.now), Modifier.fillMaxWidth().padding(vertical = 4.dp), 4.dp); Text("${minutesLeft(now.stop, app.live.now)}${item.guide.next?.let { tr(", then {0} at {1}", it.title, clock(it.start)) }.orEmpty()}", style = Kliq.type.time, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
fun ChannelCard(item: ChannelNow, at: Long, memo: String, onLong: () -> Unit, modifier: Modifier = Modifier.width(if (Kliq.form.isTv) 184.dp else 156.dp), onClick: () -> Unit) {
    val now = item.guide.now
    KSurface(onClick, modifier, memo = memo, outline = true, onLongClick = onLong, color = Kliq.colors.surface, tick = false) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(if (Kliq.form.isTv) 92.dp else 80.dp).background(LogoPlate), Alignment.Center) { ChannelLogo(item.channel.logo, item.channel.name, 56.dp) }
            Column(Modifier.padding(Space.m, Space.s)) {
                Text(item.channel.name, style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now?.title ?: tr("Live"), style = Kliq.type.small, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ProgressLine(if (now != null) progress(now.start, now.stop, at) else 0f, Modifier.fillMaxWidth())
        }
    }
}
private val LogoPlate = androidx.compose.ui.graphics.Color(0xFF2B313B)

@Composable
private fun PlaylistCard(p: PlaylistEntity, onClick: () -> Unit) = KSurface(onClick, Modifier.width(240.dp), memo = "playlist:${p.id}", color = Kliq.colors.surface) {
    Column(Modifier.padding(Space.l, Space.m), Arrangement.spacedBy(2.dp)) { Text(p.name, style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(playlistStatus(p), style = Kliq.type.small, color = mutedColor, maxLines = 2) }
}
