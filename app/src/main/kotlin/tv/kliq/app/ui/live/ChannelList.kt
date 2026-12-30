package tv.kliq.app.ui.live

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import tv.kliq.app.data.LogoSize
import tv.kliq.app.data.NowNext
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.ui.components.ChannelLogo
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.components.mutedColor
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.core.guide.progress

fun logoHeight(size: LogoSize, tv: Boolean): Dp = when (size) { LogoSize.SMALL -> 26.dp; LogoSize.MEDIUM -> if (tv) 34.dp else 38.dp; LogoSize.LARGE -> if (tv) 40.dp else 48.dp }

/**
 * Remote-control handling shared by the list and the guide. One element holds focus and moves a
 * cursor kept in [LiveModel], so ten thousand rows cost one focus target, the position survives
 * anything that happens to the screen, and holding a direction can speed up.
 */
class CursorKeys(private val onMove: (rows: Int) -> Boolean, private val onSide: (right: Boolean) -> Unit, private val onOk: () -> Unit, private val onLongOk: () -> Unit) {
    private var okDown = false
    private var longDone = false

    fun handle(e: KeyEvent): Boolean {
        val down = e.type == KeyEventType.KeyDown
        when (e.key) {
            Key.DirectionUp, Key.DirectionDown -> {
                if (!down) return true
                val repeat = e.nativeKeyEvent.repeatCount
                val step = when { repeat < 12 -> 1; repeat < 40 -> 3; else -> 8 }
                return onMove(if (e.key == Key.DirectionUp) -step else step)
            }
            Key.PageUp -> { if (down) onMove(-7); return true }
            Key.PageDown -> { if (down) onMove(7); return true }
            Key.DirectionLeft -> { if (down) onSide(false); return true }
            Key.DirectionRight -> { if (down) onSide(true); return true }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                if (down) { if (e.nativeKeyEvent.repeatCount == 0) { okDown = true; longDone = false } else if (okDown && !longDone && e.nativeKeyEvent.isLongPress) { longDone = true; onLongOk() } }
                // Only a press that began here counts, not the release of the press that moved focus here.
                else { if (okDown && !longDone) onOk(); okDown = false }
                return true
            }
            Key.Menu -> { if (!down) onLongOk(); return true }
            else -> return false
        }
    }
}

/** Keeps the cursor on screen with one row of context, without animating through thousands of rows. */
@Composable
fun FollowCursor(state: LazyListState, cursor: Int, count: Int) {
    LaunchedEffect(state, cursor, count) {
        if (count == 0) return@LaunchedEffect
        val info = snapshotFlow { state.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val whole = info.visibleItemsInfo.filter { it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset }
        val first = whole.firstOrNull()?.index ?: 0; val last = whole.lastOrNull()?.index ?: 0
        val fits = (last - first + 1).coerceAtLeast(1)
        when {
            cursor <= first && first > 0 -> state.scrollToItem((cursor - 1).coerceAtLeast(0))
            cursor >= last && last < count - 1 -> state.scrollToItem((cursor - fits + 2).coerceAtLeast(0))
        }
    }
}

/** Channel list driven by a remote. */
@Composable
fun TvChannelList(model: LiveModel, logos: LogoSize, focus: FocusRequester, modifier: Modifier = Modifier, onExitUp: () -> Unit, onExitLeft: () -> Unit, onExitRight: () -> Unit, onSelect: (Int) -> Unit, onActions: (ChannelRow) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val state = rememberLazyListState((model.cursor - 3).coerceAtLeast(0))
    FollowCursor(state, model.cursor, model.ids.size)
    val up by rememberUpdatedState(onExitUp); val left by rememberUpdatedState(onExitLeft); val right by rememberUpdatedState(onExitRight); val select by rememberUpdatedState(onSelect); val actions by rememberUpdatedState(onActions)
    val keys = remember(model) {
        CursorKeys(
            onMove = { d -> if (d < 0 && model.cursor == 0) up() else model.cursor = (model.cursor + d).coerceIn(0, maxOf(0, model.ids.lastIndex)); true },
            onSide = { if (it) right() else left() }, onOk = { select(model.cursor) }, onLongOk = { model.row(model.cursor)?.let { actions(it.channel) } },
        )
    }
    val current = model.row(model.cursor)
    LazyColumn(
        modifier.testTag("channel-list").focusRequester(focus).onFocusChanged { focused = it.isFocused }.onKeyEvent(keys::handle).focusable()
            .semantics { contentDescription = tr("Channels"); if (current != null) stateDescription = spoken(current, model.now) },
        state, userScrollEnabled = false,
    ) {
        items(model.ids.size, contentType = { 0 }) { index ->
            val row = model.row(index)
            val here = index == model.cursor
            Box(Modifier.fillMaxWidth().height(58.dp).padding(vertical = 1.dp)) {
                if (row == null) RowPlaceholder(here && focused) else KSurface({ onSelect(index) }, Modifier.fillMaxSize().unfocusable(), selected = here, forceFocused = here && focused) {
                    ChannelRowContent(row.channel, row.nowNext(model.now), model.now, model.playing?.id == row.channel.id, logos, wide = true)
                }
            }
        }
    }
}

/** The list itself holds focus, so its rows stay out of focus search. */
private fun Modifier.unfocusable() = focusProperties { canFocus = false }

private fun spoken(row: LiveRow, now: Long) = row.channel.name + (row.nowNext(now).now?.let { tr(", now {0}", it.title) } ?: "")

@Composable
private fun RowPlaceholder(focused: Boolean) {
    Box(Modifier.fillMaxSize().clip(Shapes.medium).background(if (focused) Kliq.colors.focus else Kliq.colors.background)) {
        Box(Modifier.align(Alignment.CenterStart).padding(start = 16.dp).size(180.dp, 12.dp).clip(Shapes.small).background(Kliq.colors.raised))
    }
}

/** Logo, name, what is on with its progress, and what comes next. */
@Composable
fun ChannelRowContent(channel: ChannelRow, guide: NowNext, now: Long, playing: Boolean, logos: LogoSize, wide: Boolean, modifier: Modifier = Modifier) {
    val clock = rememberClockFormat()
    Row(modifier.fillMaxSize().padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
        ChannelLogo(channel.logo, channel.name, logoHeight(logos, Kliq.form.isTv))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f), Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playing) { Icon(KIcons.Play, tr("Playing"), Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                Text(channel.name, Modifier.weight(1f, fill = false), style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (channel.favorite) { Spacer(Modifier.width(6.dp)); Icon(KIcons.StarFilled, tr("Favorite"), Modifier.size(14.dp), tint = mutedColor) }
            }
            guide.now?.let {
                Text(it.title, style = Kliq.type.small, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ProgressLine(progress(it.start, it.stop, now), Modifier.fillMaxWidth(if (wide) 0.9f else 1f).padding(top = 4.dp))
            }
            if (!wide) guide.next?.let { Text("${clock(it.start)}  ${it.title}", Modifier.padding(top = 3.dp), style = Kliq.type.time, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (wide) guide.next?.let {
            Spacer(Modifier.width(Space.m))
            Column(Modifier.width(150.dp)) {
                Text(clock(it.start), style = Kliq.type.time, color = mutedColor)
                Text(it.title, style = Kliq.type.small, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Channel list for touch: native scrolling, tap to play, hold for actions. */
@Composable
fun TouchChannelList(model: LiveModel, logos: LogoSize, modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(), onSelect: (Int) -> Unit, onActions: (ChannelRow) -> Unit) {
    val state = rememberLazyListState((model.cursor - 2).coerceAtLeast(0))
    LazyColumn(modifier.testTag("channel-list"), state, contentPadding = padding) {
        items(model.ids.size, key = { model.ids.getOrElse(it) { _ -> -it.toLong() } }, contentType = { 0 }) { index ->
            val row = model.row(index)
            Box(Modifier.fillMaxWidth().height(if (logos == LogoSize.LARGE) 88.dp else 80.dp)) {
                if (row == null) RowPlaceholder(false) else KSurface({ onSelect(index) }, Modifier.fillMaxSize(), onLongClick = { onActions(row.channel) }, selected = model.playing?.id == row.channel.id) {
                    ChannelRowContent(row.channel, row.nowNext(model.now), model.now, model.playing?.id == row.channel.id, logos, wide = false)
                }
            }
        }
    }
}
