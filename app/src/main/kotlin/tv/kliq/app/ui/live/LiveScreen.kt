package tv.kliq.app.ui.live

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.kliq.app.ui.util.awaitFrame
import kotlinx.coroutines.delay
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.ProgrammeEntity
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.Notice
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.count
import tv.kliq.core.guide.GuideRow

/** The one place for live television. List, guide and player are layouts of the same screen. */
@Composable
fun LiveScreen(app: AppModel, settings: Settings, rail: FocusRequester?, entry: FocusRequester) {
    val model = app.live; val leftOut by app.graph.channels.leftOut.collectAsState(0)
    var actions by remember { mutableStateOf<ChannelRow?>(null) }; var details by remember { mutableStateOf<Pair<ChannelRow, ProgrammeRow>?>(null) }
    when {
        !model.ready -> Box(Modifier.fillMaxSize(), Alignment.Center) { Loading() }
        model.ids.isEmpty() && model.choices.groups.isEmpty() && model.playing == null -> if (leftOut > 0) OtherCountries(app, entry) else NoChannels(app, entry)
        Kliq.form.isTv -> TvLive(app, settings, rail, entry, { actions = it }) { c, p -> details = c to p }
        else -> TouchLive(app, settings, { actions = it }) { c, p -> details = c to p }
    }
    actions?.let { ChannelActions(app, it) { actions = null } }
    details?.let { (c, p) -> ProgrammeDetails(app, c, p) { details = null } }
}

@Composable
fun NoChannels(app: AppModel, entry: FocusRequester) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Notice(tr("Add a playlist to start watching"), tr("KLIQ TV plays the channels you already have. Add an M3U playlist or an Xtream login from your provider."), icon = KIcons.Playlist) {
        KButton(tr("Add playlist"), { app.push(Page.PlaylistForm(null)) }, Modifier.focusRequester(entry), primary = true, icon = KIcons.Add)
    }
    if (Kliq.form.isTv) LaunchedEffect(Unit) { awaitFrame(); runCatching { entry.requestFocus() } }
}

/** Every channel is marked for a country that was not chosen. */
@Composable
fun OtherCountries(app: AppModel, entry: FocusRequester) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Notice(tr("No channels from your countries"), tr("Your playlist marks all of its channels for other countries."), icon = KIcons.Globe) {
        KButton(tr("Change countries"), { app.push(Page.Countries) }, Modifier.focusRequester(entry), primary = true); KButton(tr("Show other countries"), { app.change { it.copy(showOtherCountries = true) } })
    }
    if (Kliq.form.isTv) LaunchedEffect(Unit) { awaitFrame(); runCatching { entry.requestFocus() } }
}

@Composable
private fun TvLive(app: AppModel, settings: Settings, rail: FocusRequester?, entry: FocusRequester, onActions: (ChannelRow) -> Unit, onDetails: (ChannelRow, ProgrammeRow) -> Unit) {
    val model = app.live; val guide = model.layout == LiveLayout.GUIDE
    val header = remember { FocusRequester() }; val side = remember { FocusRequester() }
    var filters by remember { mutableStateOf(false) }; var inList by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) { if (model.playing == null) settings.lastChannel?.let { id -> if (app.graph.channels.ids(tv.kliq.app.data.ChannelFilter.All).contains(id)) model.tune(id) } }
    LaunchedEffect(model.layout, filters) { if (!filters) { awaitFrame(); runCatching { entry.requestFocus() } } }

    fun select(index: Int) { val id = model.ids.getOrNull(index) ?: return; if (model.playing?.id == id) model.fullscreen = true else model.tune(id) }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
        if (e.key == Key.Guide && e.type == KeyEventType.KeyUp) { model.switchLayout(if (guide) LiveLayout.LIST else LiveLayout.GUIDE); return@onPreviewKeyEvent true }
        // Back climbs one level at a time: back to now, then the header, then the rail.
        if (e.key == Key.Back && inList && !filters) { if (e.type == KeyEventType.KeyUp) { if (guide && !model.atNow) model.jumpToNow() else runCatching { header.requestFocus() } }; return@onPreviewKeyEvent true }
        false
    }) {
        val focusedRow = model.row(model.cursor)
        val focusedProgramme = focusedRow?.let { row -> if (guide) model.cells(row).let { it.getOrNull(GuideRow.indexAt(it, model.guideTime)) }?.programme else row.nowNext(model.now).now }
        val head: @Composable () -> Unit = { LiveHeader(model, header, onFilters = { filters = true }) }
        if (guide) Column(Modifier.fillMaxSize().padding(start = Space.xl, end = 32.dp, top = 24.dp)) {
            Row(Modifier.height(184.dp), Arrangement.spacedBy(Space.xl)) {
                Column(Modifier.weight(1f)) { head(); Spacer(Modifier.height(Space.m)); FocusedInfo(app, focusedRow?.channel, focusedProgramme, 3) }
                Preview(app, Modifier.fillMaxHeight().aspectRatio(16f / 9f))
            }
            Spacer(Modifier.height(Space.m))
            GuideGrid(model, settings.logoSize, Modifier.weight(1f).fillMaxWidth().focusTracked { inList = it }, entry, onExitUp = { header.requestFocus() }, onExitLeft = { filters = true }, onChannel = ::select, onProgramme = { i, p -> model.row(i)?.let { onDetails(it.channel, p) } }, onActions = onActions)
        } else Row(Modifier.fillMaxSize().padding(start = Space.xl, end = 32.dp, top = 24.dp), Arrangement.spacedBy(Space.xl)) {
            Column(Modifier.weight(1f)) {
                head(); Spacer(Modifier.height(Space.m))
                if (model.ids.isEmpty()) Notice(tr("Nothing here"), tr("No channels match this choice.")) else
                    TvChannelList(model, settings.logoSize, entry, Modifier.weight(1f).fillMaxWidth().focusTracked { inList = it }, onExitUp = { header.requestFocus() }, onExitLeft = { filters = true }, onExitRight = { runCatching { side.requestFocus() } }, onSelect = ::select, onActions = onActions)
            }
            Column(Modifier.width(352.dp), Arrangement.spacedBy(Space.m)) {
                Preview(app, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Row(Modifier.onPreviewKeyEvent { it.key == Key.DirectionDown }, Arrangement.spacedBy(Space.s)) {
                    KButton(tr("Full screen"), { if (model.playing == null) select(model.cursor); model.fullscreen = true }, Modifier.focusRequester(side), icon = KIcons.Expand)
                    focusedRow?.channel?.let { ch -> KIconButton(if (ch.favorite) KIcons.StarFilled else KIcons.Star, if (ch.favorite) tr("Remove from favorites") else tr("Add to favorites"), { model.toggleFavorite(ch.id, !ch.favorite) }); KIconButton(KIcons.More, tr("More for {0}", ch.name), { onActions(ch) }) }
                }
                FocusedInfo(app, focusedRow?.channel, focusedProgramme, 7)
            }
        }
        if (filters) TvFilterPanel(model, settings, app::change, onClose = { filters = false }, onExitLeft = { rail?.let { runCatching { it.requestFocus() } } })
    }
}

private fun Modifier.focusTracked(change: (Boolean) -> Unit) = onFocusChanged { change(it.hasFocus) }

@Composable
private fun LiveHeader(model: LiveModel, focus: FocusRequester, onFilters: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
        KSurface(onFilters, Modifier.weight(1f, false).focusRequester(focus)) {
            Column(Modifier.padding(horizontal = Space.m, vertical = 2.dp)) {
                Text(filterName(model.filter, model.choices), style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(count(model.ids.size, "channel"), style = Kliq.type.small, color = tv.kliq.app.ui.components.mutedColor)
            }
        }
        Spacer(Modifier.weight(0.01f))
        if (model.layout == LiveLayout.GUIDE && !model.atNow) KChip(tr("Go to now"), false, model::jumpToNow, icon = KIcons.Clock)
        LayoutSwitch(model)
    }
}

@Composable
private fun LayoutSwitch(model: LiveModel) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    KChip(tr("List"), model.layout == LiveLayout.LIST, { model.switchLayout(LiveLayout.LIST) }, icon = KIcons.List)
    KChip(tr("Guide"), model.layout == LiveLayout.GUIDE, { model.switchLayout(LiveLayout.GUIDE) }, icon = KIcons.Guide)
}

@Composable
private fun Preview(app: AppModel, modifier: Modifier) = Box(modifier.clip(Shapes.medium)) {
    if (app.live.playing == null) Box(Modifier.fillMaxSize().background(Kliq.colors.surface), Alignment.Center) { Text(tr("Choose a channel to watch"), style = Kliq.type.body, color = Kliq.colors.muted) }
    else VideoSlot(Modifier.fillMaxSize())
}

/** What the cursor is on. The description loads after a short rest, so scrolling stays free of queries. */
@Composable
private fun FocusedInfo(app: AppModel, channel: ChannelRow?, programme: ProgrammeRow?, lines: Int) {
    if (channel == null) return
    val full by produceState<ProgrammeEntity?>(null, programme?.id) { value = null; if (programme != null) { delay(250); value = app.graph.channels.programme(programme.id) } }
    Column(Modifier.padding(horizontal = Space.m), Arrangement.spacedBy(4.dp)) {
        Text(programme?.title ?: channel.name, style = Kliq.type.heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (programme != null) ProgrammeText(programme, full, app.live.now, channelName = channel.name, lines = lines)
        else Text(if (channel.epgChannelId == null) tr("No listings for this channel. Hold OK to match it to the guide.") else tr("No listing for this time."), style = Kliq.type.body, color = Kliq.colors.muted)
    }
}

@Composable
private fun TouchLive(app: AppModel, settings: Settings, onActions: (ChannelRow) -> Unit, onDetails: (ChannelRow, ProgrammeRow) -> Unit) {
    val model = app.live; val tablet = Kliq.form == FormFactor.TABLET; var filters by remember { mutableStateOf(false) }
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    fun select(index: Int) { val id = model.ids.getOrNull(index) ?: return; if (model.playing?.id == id) model.fullscreen = true else model.tune(id) }

    val browser: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(filterName(model.filter, model.choices), style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(count(model.ids.size, "channel"), style = Kliq.type.small, color = Kliq.colors.muted)
                }
                LayoutSwitch(model)
            }
            FilterChips(model, settings, { filters = true })
            Spacer(Modifier.height(Space.s))
            if (model.ids.isEmpty()) Notice(tr("Nothing here"), tr("No channels match this choice."))
            else if (model.layout == LiveLayout.GUIDE) Box(Modifier.weight(1f)) {
                GuideGrid(model, settings.logoSize, Modifier.fillMaxSize().padding(start = Space.s), onChannel = ::select, onProgramme = { i, p -> model.row(i)?.let { onDetails(it.channel, p) } }, onActions = onActions, padding = PaddingValues(bottom = 72.dp))
                if (!(model.now >= model.guideStart && model.now < model.guideStart + 3_600_000)) KButton(tr("Go to now"), model::jumpToNow, Modifier.align(Alignment.BottomEnd).padding(Space.l), icon = KIcons.Clock, primary = true)
            } else TouchChannelList(model, settings.logoSize, Modifier.weight(1f), PaddingValues(horizontal = Space.s, vertical = Space.xs), ::select, onActions)
        }
    }
    val player: @Composable (Modifier) -> Unit = { m -> TouchPlayer(app, m, onActions) }

    if (tablet && landscape && model.layout == LiveLayout.LIST) Row(Modifier.fillMaxSize()) {
        browser(Modifier.weight(1f)); if (model.playing != null) player(Modifier.width(420.dp).padding(Space.l))
    } else if (!tablet && landscape && model.playing != null) Row(Modifier.fillMaxSize()) {
        player(Modifier.weight(0.42f)); browser(Modifier.weight(0.58f))
    } else if (tablet && model.playing != null) Column(Modifier.fillMaxSize()) {
        Row(Modifier.height(220.dp).padding(Space.l), Arrangement.spacedBy(Space.l)) { TouchVideo(app, Modifier.fillMaxHeight().aspectRatio(16f / 9f)); TouchPlayerInfo(app, onActions, Modifier.weight(1f)) }
        browser(Modifier.weight(1f))
    } else Column(Modifier.fillMaxSize()) { if (model.playing != null) player(Modifier.fillMaxWidth()); browser(Modifier.weight(1f)) }

    if (filters) KSheet({ filters = false }, tr("Show"), scroll = false) { FilterList(model, settings, app::change, { filters = false }) }
}

@Composable
private fun TouchVideo(app: AppModel, modifier: Modifier) = Box(modifier) { VideoSlot(Modifier.fillMaxSize()) }

@Composable
private fun TouchPlayer(app: AppModel, modifier: Modifier, onActions: (ChannelRow) -> Unit) = Column(modifier) {
    TouchVideo(app, Modifier.fillMaxWidth().aspectRatio(16f / 9f)); TouchPlayerInfo(app, onActions, Modifier.padding(Space.l, Space.m, Space.s, 0.dp))
}

@Composable
private fun TouchPlayerInfo(app: AppModel, onActions: (ChannelRow) -> Unit, modifier: Modifier) {
    val ch = app.live.playing ?: return; val now = app.live.playingGuide.now
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(now?.title ?: ch.name, style = Kliq.type.heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (now != null) ProgrammeText(now, null, app.live.now, channelName = ch.name)
        }
        KIconButton(if (ch.favorite) KIcons.StarFilled else KIcons.Star, if (ch.favorite) tr("Remove from favorites") else tr("Add to favorites"), { app.live.toggleFavorite(ch.id, !ch.favorite) }, tint = if (ch.favorite) Kliq.colors.accentText else androidx.compose.ui.graphics.Color.Unspecified)
        KIconButton(KIcons.More, tr("More for {0}", ch.name), { onActions(ch) })
        KIconButton(KIcons.Close, tr("Stop"), app.live::stop)
    }
}
