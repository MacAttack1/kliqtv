package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.SearchResults
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.ProgrammeHit
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.ui.components.ChannelLogo
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KTextField
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.live.ChannelActions
import tv.kliq.app.ui.live.ProgrammeDetails
import tv.kliq.app.ui.live.categoryName
import tv.kliq.app.ui.live.filterName
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.app.ui.util.rememberDayFormat
import tv.kliq.app.ui.vod.VodActions
import tv.kliq.app.ui.vod.titleRows
import tv.kliq.core.vod.VodKind

/** One field for channels, programmes, categories and playlists. Results use the full-text index. */
@Composable
fun SearchScreen(app: AppModel, entry: FocusRequester) {
    val c = app.graph.channels; var query by rememberSaveable { mutableStateOf("") }; var results by remember { mutableStateOf<SearchResults?>(null) }; var titles by remember { mutableStateOf<List<VodRow>>(emptyList()) }; var title by remember { mutableStateOf<VodRow?>(null) }
    val recent by c.recentSearches.collectAsState(emptyList()); val playlists by app.graph.playlists.playlists.collectAsState(emptyList())
    var actions by remember { mutableStateOf<ChannelRow?>(null) }; var details by remember { mutableStateOf<Pair<ChannelRow, ProgrammeRow>?>(null) }
    LaunchedEffect(query) { if (query.isBlank()) { results = null; titles = emptyList(); return@LaunchedEffect }; delay(220); titles = app.graph.vod.search(query); results = c.search(query) }
    val clock = rememberClockFormat(); val day = rememberDayFormat(); val tv = Kliq.form.isTv; val choices = app.live.choices
    fun remember() = app.launch { c.rememberSearch(query) }
    fun open(hit: ProgrammeHit) { remember(); app.launch { c.row(hit.channelId)?.let { row -> details = row to ProgrammeRow(hit.programmeId, row.epgChannelId ?: 0, hit.start, hit.stop, hit.title, null, null, null) } } }

    FocusScope(entry, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = if (tv) 32.dp else Space.s).padding(top = if (tv) 28.dp else Space.m).imePadding(), horizontalAlignment = if (tv) Alignment.Start else Alignment.CenterHorizontally) {
            KTextField(query, { query = it }, "", Modifier.widthIn(max = 720.dp).padding(horizontal = Space.s).testTag("query"), hint = tr("Search channels, movies and series"), leading = KIcons.Search, imeAction = ImeAction.Search, onDone = ::remember)
            LazyColumn(Modifier.weight(1f).widthIn(max = 720.dp), rememberLazyListState(), PaddingValues(top = Space.s, bottom = Space.xxl), verticalArrangement = Arrangement.Top) {
                val r = results; val q = query.trim()
                if (q.isEmpty()) {
                    if (recent.isNotEmpty()) { section(tr("Recent searches")); items(recent, key = { "recent:$it" }) { s -> KRow(s, { query = s }, icon = KIcons.Clock, onLongClick = { app.launch { c.forgetSearch(s) } }) }; item(key = "clear") { KRow(tr("Clear recent searches"), { app.launch { c.clearSearches() } }, icon = KIcons.Delete, detail = if (tv) tr("Or hold OK on one to remove it") else tr("Or press and hold one to remove it")) } }
                    if (choices.categories.isNotEmpty()) { section(tr("Browse channels")); items(choices.categories.sortedBy { it.category.ordinal }, key = { "cat:${it.category}" }) { KRow(categoryName(it.category), { app.browse(ChannelFilter.Standard(it.category)) }, value = "%,d".format(it.count)) } }
                    return@LazyColumn
                }
                if (r == null) return@LazyColumn
                val filters = (choices.categories.map { ChannelFilter.Standard(it.category) } + choices.countries.map { ChannelFilter.InCountry(it.country) } + choices.custom.map { ChannelFilter.Custom(it.id) } + choices.groups.map { ChannelFilter.Group(it.name) })
                    .filter { filterName(it, choices).contains(q, true) }.take(6)
                val lists = playlists.filter { it.enabled && it.name.contains(q, true) }
                if (r.isEmpty && titles.isEmpty() && filters.isEmpty() && lists.isEmpty()) note(tr("Nothing matches \"{0}\".", q))
                if (r.channels.isNotEmpty()) { section(tr("Channels")); items(r.channels, key = { "ch:${it.id}" }) { ch -> KRow(ch.name, { remember(); app.watch(ch.id, true) }, detail = ch.groupTitle, onLongClick = { actions = ch }) { ChannelLogo(ch.logo, ch.name, 32.dp) } } }
                VodKind.entries.forEach { kind -> val found = titles.filter { it.kind == kind }; if (found.isNotEmpty()) { section(if (kind == VodKind.MOVIE) tr("Movies") else tr("Series")); titleRows(found, { title = it }) { remember(); app.push(Page.Title(it.id)) } } }
                if (r.onNow.isNotEmpty()) { section(tr("On now")); items(r.onNow, key = { "now:${it.channelId}:${it.programmeId}" }) { h -> KRow(h.title, { open(h) }, detail = tr("{0}, until {1}", h.channelName, clock(h.stop))) } }
                if (r.later.isNotEmpty()) { section(tr("Coming up")); items(r.later, key = { "later:${it.channelId}:${it.programmeId}" }) { h -> KRow(h.title, { open(h) }, detail = tr("{0}, {1} at {2}", h.channelName, day(h.start).let { if (it == tr("Today")) tr("today") else it }, clock(h.start))) } }
                if (filters.isNotEmpty()) { section(tr("Categories")); items(filters, key = { "f:${it.key}" }) { f -> KRow(filterName(f, choices), { app.browse(f) }, icon = KIcons.Folder) } }
                if (lists.isNotEmpty()) { section(tr("Playlists")); items(lists, key = { "p:${it.id}" }) { p -> KRow(p.name, { app.browse(ChannelFilter.Playlist(p.id)) }, icon = KIcons.Playlist) } }
            }
        }
    }
    actions?.let { ChannelActions(app, it) { actions = null } }
    title?.let { VodActions(app, it) { title = null } }
    details?.let { (ch, p) -> ProgrammeDetails(app, ch, p) { details = null } }
}
