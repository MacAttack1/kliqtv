package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.Notice
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.live.ChannelActions
import tv.kliq.app.ui.live.filterName
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.data.VodFilter
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.ui.vod.Shelf
import tv.kliq.app.ui.vod.VodActions
import tv.kliq.core.vod.VodKind

/** Favorite channels in the person's own order, with the categories they pinned. */
@Composable
fun FavoritesScreen(app: AppModel, settings: Settings, entry: FocusRequester) {
    val changes by app.graph.channels.changes.collectAsState(0)
    var list by remember { mutableStateOf<List<ChannelNow>?>(null) }; var actions by remember { mutableStateOf<ChannelRow?>(null) }; var title by remember { mutableStateOf<VodRow?>(null) }
    val vod = app.vod; LaunchedEffect(vod.version) { VodKind.entries.forEach { vod.loadShelf(it, VodFilter.Favorites) } }; val saved = VodKind.entries.filter { !vod.shelf(it, VodFilter.Favorites).isNullOrEmpty() }
    LaunchedEffect(changes, app.live.now) { val c = app.graph.channels; list = app.withGuide(c.rows(c.ids(ChannelFilter.Favorites).asList())) }
    val items = list?.takeIf { VodKind.entries.all { vod.shelf(it, VodFilter.Favorites) != null } } ?: return Box(Modifier.fillMaxSize())
    val tv = Kliq.form.isTv; val pinned = settings.favoriteFilters.map(ChannelFilter::parse)
    FocusScope(entry, Modifier.fillMaxSize()) {
        if (items.isEmpty() && pinned.isEmpty() && saved.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Notice(tr("No favorites yet"), if (tv) tr("Hold OK on any channel, movie or series, then choose Add to favorites.") else tr("Press and hold any channel, movie or series, then choose Add to favorites."), icon = KIcons.Star) { KButton(tr("Browse channels"), { app.browse(ChannelFilter.All) }, primary = true) }
        } else LazyVerticalGrid(GridCells.Adaptive(if (tv) 176.dp else 150.dp), Modifier.fillMaxSize(), rememberLazyGridState(), PaddingValues(start = if (tv) 40.dp else Space.l, end = if (tv) 32.dp else Space.l, top = if (tv) 32.dp else Space.m, bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.m), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = Space.s), Arrangement.spacedBy(Space.m)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(tr("Favorites"), Modifier.semantics { heading() }, style = Kliq.type.title)
                        if (items.size > 1) KButton(tr("Change order"), { app.push(Page.FavoriteOrder) }, icon = KIcons.Edit)
                    }
                    if (pinned.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) { pinned.take(6).forEach { f -> KChip(filterName(f, app.live.choices), false, { app.browse(f) }, icon = KIcons.Pin) } }
                }
            }
            items(items, key = { it.channel.id }) { ChannelCard(it, app.live.now, "favorite:${it.channel.id}", { actions = it.channel }, Modifier) { app.live.choose(ChannelFilter.Favorites); app.watch(it.channel.id, true) } }
            saved.forEach { kind -> item(key = kind, span = { GridItemSpan(maxLineSpan) }) { Shelf(app, if (kind == VodKind.MOVIE) tr("Movies") else tr("Series"), kind, VodFilter.Favorites, 0.dp, { title = it }, loaded = true) } }
        }
    }
    actions?.let { ChannelActions(app, it) { actions = null } }
    title?.let { VodActions(app, it) { title = null } }
}

/** Reordering that works the same with a remote, a finger or a screen reader: pick, then move. */
@Composable
fun OrderPage(app: AppModel, title: String, filter: ChannelFilter, save: suspend (List<Long>) -> Unit) {
    var rows by remember { mutableStateOf<List<ChannelRow>?>(null) }; var moving by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { rows = app.graph.channels.rows(app.graph.channels.ids(filter).asList()) }
    fun move(id: Long, to: (Int, Int) -> Int) {
        val list = rows?.toMutableList() ?: return; val from = list.indexOfFirst { it.id == id }; val target = to(from, list.lastIndex).coerceIn(0, list.lastIndex)
        if (from < 0 || from == target) return
        list.add(target, list.removeAt(from)); rows = list; app.launch { save(list.map { it.id }) }
    }
    PageScaffold(title, app::pop, detail = tr("Choose a channel, then move it.")) {
        val list = rows ?: return@PageScaffold
        itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
            if (Kliq.form.isTv) KRow("${i + 1}   ${c.name}", { moving = c.id })
            else KRow("${i + 1}   ${c.name}", { moving = c.id }) { KIconButton(KIcons.Up, tr("Move {0} up", c.name), { move(c.id) { f, _ -> f - 1 } }); KIconButton(KIcons.Down, tr("Move {0} down", c.name), { move(c.id) { f, _ -> f + 1 } }) }
        }
    }
    moving?.let { id ->
        val list = rows.orEmpty(); val at = list.indexOfFirst { it.id == id }
        KSheet({ moving = null }, tr("{0}, number {1}", list.getOrNull(at)?.name, at + 1)) {
            KRow(tr("Move up"), { move(id) { f, _ -> f - 1 } }, icon = KIcons.Up, enabled = at > 0); KRow(tr("Move down"), { move(id) { f, _ -> f + 1 } }, icon = KIcons.Down, enabled = at < list.lastIndex)
            KRow(tr("Move to the top"), { move(id) { _, _ -> 0 } }); KRow(tr("Move to the end"), { move(id) { _, last -> last } }); KRow(tr("Done"), { moving = null }, icon = KIcons.Check)
        }
    }
}
