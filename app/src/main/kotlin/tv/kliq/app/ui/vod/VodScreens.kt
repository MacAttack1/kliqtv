package tv.kliq.app.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import tv.kliq.app.data.Settings
import tv.kliq.app.data.VodFilter
import tv.kliq.app.data.VodSort
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.Notice
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.components.SectionTitle
import tv.kliq.app.ui.components.TvScroll
import tv.kliq.app.ui.components.mutedColor
import tv.kliq.app.ui.live.NoChannels
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.awaitFrame
import tv.kliq.app.ui.util.count
import tv.kliq.app.ui.util.tr
import tv.kliq.core.vod.VodKind

val PosterWidth: Dp @Composable get() = if (Kliq.form.isTv) 128.dp else 112.dp
private val Plate = Color(0xFF2B313B)

/** The biggest poster host offers every picture in several sizes. The small one is a tenth of the download. */
private fun sized(url: String, size: String): String {
    val at = url.indexOf("image.tmdb.org/t/p/"); if (at < 0) return url
    val from = at + 19; val to = url.indexOf('/', from); return if (to < 0) url else url.substring(0, from) + size + url.substring(to)
}
fun posterUrl(url: String) = sized(url, "w342")
fun backdropUrl(url: String) = sized(url, "w1280")

/** A poster, or the title itself when there is none. */
@Composable
fun Poster(url: String?, title: String, modifier: Modifier = Modifier, small: Boolean = false) {
    var failed by remember(url) { mutableStateOf(url == null) }
    Box(modifier.background(Plate), Alignment.Center) {
        if (failed) { if (!small) Text(title, Modifier.padding(Space.s), style = Kliq.type.label, color = Color(0xFFD5DAE2), textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis) }
        else AsyncImage(remember(url) { posterUrl(url!!) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}

@Composable
fun PosterCard(row: VodRow, memo: String, onLong: () -> Unit, modifier: Modifier = Modifier.width(PosterWidth), detail: String? = null, onClick: () -> Unit) {
    KSurface(onClick, modifier.semantics { contentDescription = row.title }, memo = memo, outline = true, onLongClick = onLong, color = Kliq.colors.surface, tick = false) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth()) {
                Poster(row.poster, row.title, Modifier.fillMaxWidth().height(if (Kliq.form.isTv) 186.dp else 164.dp))
                if (row.favorite) Icon(KIcons.StarFilled, null, Modifier.align(Alignment.TopEnd).padding(6.dp).clip(Shapes.small).background(Color(0xB3101216)).padding(3.dp).height(16.dp), tint = Kliq.colors.accent)
                if (row.progress > 0) ProgressLine(row.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), 4.dp)
            }
            Column(Modifier.padding(Space.s, 6.dp)) {
                Text(row.title, style = Kliq.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail ?: row.year?.toString().orEmpty(), style = Kliq.type.small, color = mutedColor, maxLines = 1)
            }
        }
    }
}

/** `2x5` as people read it. */
fun episodeLabel(key: String): String = key.substringBefore('#').split('x').let { p -> if (p.size == 2) tr("Season {0}, episode {1}", p[0], p[1]) else key }
fun shortEpisode(key: String): String = key.substringBefore('#').split('x').let { p -> if (p.size == 2) "S${p[0]} E${p[1]}" else key }

/** One row of posters. It keeps its height while it loads, so nothing below it jumps.
 *  @param loaded the screen loads this row itself, because it leaves the row out when it is empty. */
@Composable
fun Shelf(app: AppModel, title: String, kind: VodKind?, filter: VodFilter, side: Dp, onActions: (VodRow) -> Unit, onAll: (() -> Unit)? = null, loaded: Boolean = false) {
    val rows = app.vod.shelf(kind, filter); val watching = filter == VodFilter.Watching
    if (!loaded) LaunchedEffect(app.vod.version) { app.vod.loadShelf(kind, filter) }
    if (rows?.isEmpty() == true) return
    Column(Modifier.heightIn(min = if (Kliq.form.isTv) 272.dp else 248.dp), Arrangement.spacedBy(Space.m)) {
        SectionTitle(title, Modifier.padding(horizontal = side))
        LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            items(rows.orEmpty(), key = { it.id }) { r ->
                PosterCard(r, "$kind:$filter:${r.id}", { onActions(r) }, detail = r.episodeKey?.takeIf { watching && it.isNotEmpty() }?.let(::shortEpisode)) { if (watching) app.vod.play(r.id) else app.push(Page.Title(r.id)) }
            }
            if (onAll != null && (rows?.size ?: 0) >= VodModel.SHELF) item(key = "all") {
                KSurface(onAll, Modifier.width(PosterWidth).height(if (Kliq.form.isTv) 186.dp else 164.dp), memo = "$kind:$filter:all", outline = true, tick = false, color = Kliq.colors.surface) {
                    Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(Space.s), Alignment.CenterHorizontally) { Icon(KIcons.Right, null); Text(tr("See all"), style = Kliq.type.label) }
                }
            }
        }
    }
}

/** The Movies and Series tabs: what somebody is in the middle of, then what is new, then every category. */
@Composable
fun VodScreen(app: AppModel, settings: Settings, kind: VodKind, entry: FocusRequester) {
    val model = app.vod; val playlists by app.graph.playlists.playlists.collectAsState(null); val movies = kind == VodKind.MOVIE
    var actions by remember { mutableStateOf<VodRow?>(null) }; var picking by remember { mutableStateOf(false) }
    val newest = model.shelf(kind, VodFilter.All); val categories = model.categories[kind].orEmpty()
    LaunchedEffect(model.version) { model.loadShelf(kind, VodFilter.Watching); model.loadShelf(kind, VodFilter.Favorites); model.loadShelf(kind, VodFilter.All) }
    val lists = playlists?.filter { it.enabled } ?: return
    if (lists.isEmpty()) return NoChannels(app, entry)
    if (newest == null) return Box(Modifier.fillMaxSize())
    if (newest.isEmpty() && categories.isEmpty()) return NoTitles(app, settings, kind, lists, entry)
    val tv = Kliq.form.isTv; val side = if (tv) 40.dp else Space.l; val name = if (movies) tr("Movies") else tr("Series")
    val allName = if (movies) tr("All movies") else tr("All series")
    FocusScope(entry, Modifier.fillMaxSize()) { TvScroll {
        LazyColumn(Modifier.fillMaxSize().testTag("vod"), rememberLazyListState(), PaddingValues(top = if (tv) 28.dp else Space.m, bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(if (tv) 22.dp else Space.xl)) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(horizontal = side), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f).semantics { heading() }, style = Kliq.type.title, maxLines = 1)
                    KChip(allName, false, { app.push(Page.Titles(kind, null, allName)) })
                    if (categories.isNotEmpty()) KChip(tr("Categories"), false, { picking = true }, icon = KIcons.Category)
                }
            }
            if (!model.shelf(kind, VodFilter.Watching).isNullOrEmpty()) item(key = "watching") { Shelf(app, tr("Continue watching"), kind, VodFilter.Watching, side, { actions = it }, loaded = true) }
            if (!model.shelf(kind, VodFilter.Favorites).isNullOrEmpty()) item(key = "favorites") { Shelf(app, tr("Favorites"), kind, VodFilter.Favorites, side, { actions = it }, loaded = true) }
            if (newest.isNotEmpty()) item(key = "new") { Shelf(app, tr("Newly added"), kind, VodFilter.All, side, { actions = it }, { app.push(Page.Titles(kind, null, allName)) }, loaded = true) }
            // Pictures from adult categories stay off a screen the whole room sees. The category list still has them.
            items(categories.filter { !it.adult }, key = { it.id }) { c -> Shelf(app, c.name, kind, VodFilter.InCategory(c.id), side, { actions = it }, { app.push(Page.Titles(kind, c.id, c.name)) }) }
        }
    } }
    actions?.let { VodActions(app, it) { actions = null } }
    if (picking) KSheet({ picking = false }, tr("Categories"), scroll = false) {
        LazyColumn { items(categories, key = { it.id }) { c -> KRow(c.name, { picking = false; app.push(Page.Titles(kind, c.id, c.name)) }) } }
    }
}

/** Says which of the four reasons it is that nothing can be shown. */
@Composable
private fun NoTitles(app: AppModel, settings: Settings, kind: VodKind, lists: List<tv.kliq.app.data.db.PlaylistEntity>, entry: FocusRequester) = Box(Modifier.fillMaxSize(), Alignment.Center) {

    val movies = kind == VodKind.MOVIE; val failed = lists.firstOrNull { it.vodError != null }; val others = lists.sumOf { if (movies) it.movieCount else it.seriesCount }
    when {
        others > 0 && settings.countryLimit.isNotEmpty() -> Notice(if (movies) tr("No movies from your countries") else tr("No series from your countries"), tr("Your playlist marks all of them for other countries."), icon = KIcons.Globe) {
            KButton(tr("Show other countries"), { app.change { it.copy(showOtherCountries = true) } }, Modifier.focusRequester(entry), primary = true)
        }
        lists.any { it.vodSuccess == null && it.vodError == null } -> Loading(Modifier.padding(Space.xl).focusRequester(entry), if (movies) tr("Getting your movies. A large library takes a few minutes.") else tr("Getting your series. A large library takes a few minutes."))
        failed != null -> Notice(if (movies) tr("Your movies could not be loaded") else tr("Your series could not be loaded"), tr(failed.vodError!!), icon = KIcons.Warning) {
            var working by remember { mutableStateOf(false) }
            KButton(if (working) tr("Trying again") else tr("Try again"), { if (!working) { working = true; app.graph.scope.launch { app.graph.playlists.refreshVod(failed.id); working = false } } }, Modifier.focusRequester(entry), primary = true, icon = KIcons.Refresh)
        }
        else -> Notice(if (movies) tr("No movies here") else tr("No series here"), if (movies) tr("Your provider does not list any movies. Live channels are in Live TV.") else tr("Your provider does not list any series. Live channels are in Live TV."), icon = if (movies) KIcons.Movie else KIcons.Series) {
            KButton(tr("Open Live TV"), { app.open(tv.kliq.app.ui.Tab.LIVE) }, Modifier.focusRequester(entry))
        }
    }
    LaunchedEffect(Unit) { app.vod.hurry() }
    if (Kliq.form.isTv) LaunchedEffect(failed?.vodError, others, lists.map { it.vodSuccess }) { awaitFrame(); runCatching { entry.requestFocus() } }
}

private fun sortName(s: VodSort) = when (s) { VodSort.NEWEST -> tr("Newest"); VodSort.TITLE -> tr("A to Z"); VodSort.RATING -> tr("Top rated") }

/** Every title of a category as a wall of posters, however many there are. */
@Composable
fun TitlesPage(app: AppModel, page: Page.Titles) {
    val list = remember(page) { app.vod.list(page.kind, page.category?.let { VodFilter.InCategory(it) } ?: VodFilter.All) }; var actions by remember { mutableStateOf<VodRow?>(null) }
    LaunchedEffect(app.vod.version) { list.reload() }
    val ids = list.ids ?: return Box(Modifier.fillMaxSize()); val tv = Kliq.form.isTv; val grid = rememberLazyGridState(); val side = if (tv) 40.dp else Space.l
    FocusScope(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(PosterWidth), Modifier.fillMaxSize().testTag("titles"), grid, PaddingValues(start = side, end = side, top = if (tv) 28.dp else Space.s, bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.m), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = Space.xs), Arrangement.spacedBy(Space.s)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!tv) KIconButton(KIcons.Back, tr("Back"), app::pop)
                        Column(Modifier.weight(1f)) {
                            Text(page.name, Modifier.semantics { heading() }, style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (page.kind == VodKind.MOVIE) count(ids.size, "movie") else count(ids.size, "series", "series"), style = Kliq.type.small, color = Kliq.colors.muted)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) { VodSort.entries.forEach { s -> KChip(sortName(s), s == list.sort, { list.sortBy(s) }) } }
                }
            }
            items(ids.size, key = { ids[it] }) { i ->
                val row = list.row(i)
                if (row == null) Box(Modifier.height(if (tv) 240.dp else 216.dp).clip(Shapes.medium).background(Kliq.colors.surface)) else PosterCard(row, "title:${row.id}", { actions = row }, Modifier) { app.push(Page.Title(row.id)) }
            }
        }
    }
    actions?.let { VodActions(app, it) { actions = null } }
}

/** What can be done with a title without opening it. */
@Composable
fun VodActions(app: AppModel, row: VodRow, onClose: () -> Unit) = KSheet(onClose, row.title) {
    val started = row.episodeKey != null && row.finished == false
    KRow(if (started) tr("Continue") else tr("Play"), { app.vod.play(row.id); onClose() }, icon = KIcons.Play, detail = row.episodeKey?.takeIf { started && it.isNotEmpty() }?.let(::episodeLabel))
    KRow(tr("Details"), { app.push(Page.Title(row.id)); onClose() }, icon = KIcons.Info)
    KRow(if (row.favorite) tr("Remove from favorites") else tr("Add to favorites"), { app.vod.setFavorite(row.id, !row.favorite); onClose() }, icon = if (row.favorite) KIcons.StarFilled else KIcons.Star)
    if (started) KRow(tr("Remove from Continue watching"), { app.launch { app.graph.vod.forget(row.id) }; onClose() }, icon = KIcons.Close)
}

/** Rows of titles for the pages that mix them with channels. */
fun LazyListScope.titleRows(rows: List<VodRow>, onActions: (VodRow) -> Unit, onOpen: (VodRow) -> Unit) = items(rows, key = { "vod:${it.id}" }) { r ->
    KRow(r.title, { onOpen(r) }, onLongClick = { onActions(r) }, detail = r.year?.toString()) { Poster(r.poster, r.title, Modifier.width(30.dp).height(44.dp).clip(Shapes.small), small = true) }
}
