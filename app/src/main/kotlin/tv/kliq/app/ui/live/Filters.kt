package tv.kliq.app.ui.live

import tv.kliq.app.ui.shown
import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import tv.kliq.app.ui.util.awaitFrame
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.Settings
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.core.category.Category
import tv.kliq.core.country.Countries

fun categoryName(c: Category) = when (c) { Category.ENTERTAINMENT -> tr("Entertainment"); Category.MOVIES -> tr("Movies"); Category.SPORTS -> tr("Sports"); Category.NEWS -> tr("News"); Category.DOCUMENTARY -> tr("Documentary"); Category.KIDS -> tr("Kids"); Category.MUSIC -> tr("Music") }

fun filterName(f: ChannelFilter, choices: FilterChoices): String = when (f) {
    ChannelFilter.All -> tr("All channels"); ChannelFilter.Favorites -> tr("Favorites"); ChannelFilter.Recent -> tr("Recently watched"); ChannelFilter.Added -> tr("Recently added"); ChannelFilter.Hidden -> tr("Hidden channels")
    is ChannelFilter.Standard -> categoryName(f.category); is ChannelFilter.InCountry -> Countries[f.code]?.shown() ?: f.code; is ChannelFilter.Group -> f.name
    is ChannelFilter.Custom -> choices.custom.find { it.id == f.id }?.name ?: tr("Group"); is ChannelFilter.Playlist -> tr("Playlist")
}

class FilterItem(val filter: ChannelFilter, val name: String, val count: Int?, val flag: String? = null)
private class FilterSection(val title: String?, val items: List<FilterItem>)

private fun sections(c: FilterChoices, s: Settings, showHidden: Boolean): List<FilterSection> {
    fun item(f: ChannelFilter, n: Int? = null, flag: String? = null) = FilterItem(f, filterName(f, c), n, flag)
    val main = listOfNotNull(item(ChannelFilter.All), item(ChannelFilter.Favorites).takeIf { c.hasFavorites }, item(ChannelFilter.Recent).takeIf { c.hasRecent }) + c.custom.map { item(ChannelFilter.Custom(it.id)) }
    val categories = c.categories.sortedBy { it.category.ordinal }.map { item(ChannelFilter.Standard(it.category), it.count) }
    // One country is not a choice.
    val countries = if (c.countries.size > 1) c.countries.map { item(ChannelFilter.InCountry(it.country), it.count, Countries[it.country]?.flag) } else emptyList()
    val groups = c.groups.map { item(ChannelFilter.Group(it.name), it.count) }
    val pinned = (main + categories + countries + groups).filter { it.filter.key in s.favoriteFilters }
    fun List<FilterItem>.shown() = filter { it.filter.key !in s.favoriteFilters && (showHidden || it.filter.key !in s.hiddenFilters) }
    return listOf(FilterSection(null, main.filter { it.filter == ChannelFilter.All } + pinned + main.filter { it.filter != ChannelFilter.All }.shown()), FilterSection(tr("Categories"), categories.shown()), FilterSection(tr("Countries"), countries.shown()), FilterSection(tr("From your playlists"), groups.shown())).filter { it.items.isNotEmpty() }
}

/** Filters most people reach for, one tap away on touch screens. */
@Composable
fun FilterChips(model: LiveModel, settings: Settings, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val all = remember(model.choices, settings.favoriteFilters, settings.hiddenFilters) { sections(model.choices, settings, false) }
    val quick = (all.firstOrNull()?.items.orEmpty() + all.find { it.title == tr("Categories") }?.items.orEmpty()).let { list -> if (list.any { it.filter == model.filter }) list else listOf(FilterItem(model.filter, filterName(model.filter, model.choices), null)) + list }
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.s)) {
        quick.forEach { KChip(it.name, it.filter == model.filter, { model.choose(it.filter) }) }
        KChip(tr("More"), false, onMore, icon = KIcons.Tune)
    }
}

@Composable
fun FilterList(model: LiveModel, settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, selectedFocus: FocusRequester? = null) {
    var showHidden by rememberSaveable { mutableStateOf(false) }; var managing by remember { mutableStateOf<FilterItem?>(null) }
    val all = remember(model.choices, settings.favoriteFilters, settings.hiddenFilters, showHidden) { sections(model.choices, settings, showHidden) }
    val start = remember { var n = 0; var at = 0; for (s in all) { if (s.title != null) n++; for (i in s.items) { if (i.filter == model.filter) at = n; n++ } }; (at - 3).coerceAtLeast(0) }
    LazyColumn(modifier.focusGroup().testTag("filters"), rememberLazyListState(start), contentPadding = PaddingValues(bottom = Space.xl)) {
        for (section in all) {
            if (section.title != null) item(key = "s:${section.title}") { Text(section.title, Modifier.padding(Space.l, Space.l, Space.l, Space.s), style = Kliq.type.label, color = Kliq.colors.muted) }
            items(section.items, key = { it.filter.key }) { f ->
                val selected = f.filter == model.filter
                KRow(f.name, { model.choose(f.filter); onDone() }, if (selected && selectedFocus != null) Modifier.focusRequester(selectedFocus) else Modifier, value = listOfNotNull(f.flag, f.count?.let { "%,d".format(it) }).joinToString("  ").ifEmpty { null }, selected = selected,
                    detail = if (f.filter.key in settings.hiddenFilters) tr("Hidden") else null, onLongClick = if (f.filter == ChannelFilter.All) null else ({ managing = f }))
            }
        }
        if (settings.hiddenFilters.isNotEmpty()) item(key = "hidden") { KRow(if (showHidden) tr("Do not show hidden") else tr("Show hidden"), { showHidden = !showHidden }, icon = if (showHidden) KIcons.Hide else KIcons.Show) }
    }
    managing?.let { f ->
        val key = f.filter.key; val pinned = key in settings.favoriteFilters; val hidden = key in settings.hiddenFilters
        KSheet({ managing = null }, f.name) {
            KRow(if (pinned) tr("Unpin") else tr("Pin to the top"), { onSettings { it.copy(favoriteFilters = if (pinned) it.favoriteFilters - key else it.favoriteFilters + key, hiddenFilters = it.hiddenFilters - key) }; managing = null }, icon = KIcons.Pin)
            KRow(if (hidden) tr("Show again") else tr("Hide"), { onSettings { it.copy(hiddenFilters = if (hidden) it.hiddenFilters - key else it.hiddenFilters + key, favoriteFilters = it.favoriteFilters - key) }; managing = null }, detail = if (hidden) null else tr("Its channels stay in All channels"), icon = KIcons.Hide)
        }
    }
}

/** Category panel for TV. Opens with Left from the list or the guide, over the left edge. */
@Composable
fun TvFilterPanel(model: LiveModel, settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onClose: () -> Unit, onExitLeft: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        Modifier.width(320.dp).fillMaxHeight().background(Kliq.colors.surface).padding(horizontal = Space.s).padding(top = 28.dp).onPreviewKeyEvent {
            when (it.key) {
                Key.DirectionRight, Key.Back -> { if (it.type == KeyEventType.KeyUp) onClose(); true }
                Key.DirectionLeft -> { if (it.type == KeyEventType.KeyDown) onExitLeft(); true }
                else -> false
            }
        },
    ) {
        Text(tr("Show"), Modifier.padding(Space.l, 0.dp, Space.l, Space.s), style = Kliq.type.title)
        FilterList(model, settings, onSettings, onClose, selectedFocus = focus)
    }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
}
