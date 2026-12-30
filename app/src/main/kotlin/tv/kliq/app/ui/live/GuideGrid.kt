package tv.kliq.app.ui.live

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.kliq.app.data.LogoSize
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.ui.components.ChannelLogo
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.app.ui.util.rememberDayFormat
import tv.kliq.core.guide.GuideAxis
import tv.kliq.core.guide.GuideCell
import tv.kliq.core.guide.GuideRow

private const val HOUR = 3_600_000L

/**
 * The programme guide. Rows are a lazy list. Within a row only the programmes near the visible
 * hours exist as elements, and the horizontal position is read during layout, so scrolling through
 * time re-places elements without recomposing them.
 */
@Composable
fun GuideGrid(
    model: LiveModel, logos: LogoSize, modifier: Modifier = Modifier, focus: FocusRequester? = null, padding: PaddingValues = PaddingValues(),
    onExitUp: () -> Unit = {}, onExitLeft: () -> Unit = {}, onChannel: (Int) -> Unit, onProgramme: (Int, ProgrammeRow) -> Unit, onActions: (ChannelRow) -> Unit,
) {
    val tv = Kliq.form.isTv; val phone = Kliq.form == FormFactor.PHONE
    val channelWidth: Dp = if (phone) 84.dp else if (tv) 176.dp else 180.dp
    val hourWidth: Dp = if (phone) 200.dp else 280.dp
    val rowHeight: Dp = if (tv) 50.dp else 60.dp
    val c = Kliq.colors
    BoxWithConstraints(modifier) {
        val timeWidth = maxWidth - channelWidth
        val span = (timeWidth / hourWidth * HOUR).toLong()
        val pxPerMs = with(LocalDensity.current) { hourWidth.toPx() } / HOUR
        val maxStart = (model.axis.end - span).coerceAtLeast(model.axis.start)
        var focused by remember { mutableStateOf(false) }
        val state = rememberLazyListState((model.cursor - if (tv) 2 else 0).coerceAtLeast(0))
        if (tv) FollowCursor(state, model.cursor, model.ids.size)

        val exitUp by rememberUpdatedState(onExitUp); val exitLeft by rememberUpdatedState(onExitLeft); val channel by rememberUpdatedState(onChannel); val programme by rememberUpdatedState(onProgramme); val actions by rememberUpdatedState(onActions)
        val spanNow by rememberUpdatedState(span); val maxStartNow by rememberUpdatedState(maxStart)
        fun cellAt(index: Int): GuideCell<ProgrammeRow>? = model.row(index)?.let { row -> model.cells(row).let { cells -> cells.getOrNull(GuideRow.indexAt(cells, model.guideTime)) } }
        val keys = remember(model) {
            CursorKeys(
                onMove = { d -> if (d < 0 && model.cursor == 0) exitUp() else model.cursor = (model.cursor + d).coerceIn(0, maxOf(0, model.ids.lastIndex)); true },
                onSide = { right ->
                    val cell = cellAt(model.cursor)
                    // A long empty stretch is crossed one hour at a time, or a gap would skip the evening.
                    if (right) {
                        val next = if (cell == null || cell.programme == null) minOf(cell?.end ?: Long.MAX_VALUE, model.guideTime + HOUR) else cell.end
                        if (next < model.axis.end) { model.guideTime = next; if (next >= model.guideStart + spanNow - HOUR / 4) model.guideStart = GuideAxis.floorSlot(next).coerceAtMost(maxStartNow) }
                    } else if (cell == null || model.now >= cell.start && model.guideTime - HOUR < model.now && cell.contains(model.now) || model.guideTime <= model.now) exitLeft()
                    else {
                        val previous = maxOf(if (cell.programme == null) maxOf(cell.start - 1, model.guideTime - HOUR) else cell.start - 1, model.now)
                        model.guideTime = previous
                        if (previous < model.guideStart) model.guideStart = (GuideAxis.floorSlot(previous) - spanNow / 2).let(GuideAxis::floorSlot).coerceIn(model.axis.start, maxStartNow)
                    }
                },
                onOk = { cellAt(model.cursor)?.programme.let { p -> if (p == null || p.start <= model.now) channel(model.cursor) else programme(model.cursor, p) } },
                onLongOk = { model.row(model.cursor)?.let { actions(it.channel) } },
            )
        }

        val drag = rememberScrollableState { delta ->
            val before = model.guideStart; model.guideStart = (before - (delta / pxPerMs).toLong()).coerceIn(model.axis.start, maxStart)
            -(model.guideStart - before) * pxPerMs
        }
        val selected = if (tv) cellAt(model.cursor) else null
        Column(
            Modifier.fillMaxSize().then(
                if (tv && focus != null) Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused }.onKeyEvent(keys::handle).focusable()
                    .semantics { contentDescription = tr("Guide"); model.row(model.cursor)?.let { stateDescription = it.channel.name + (selected?.programme?.let { p -> ", ${p.title}" } ?: tr(", no listing")) } }
                else Modifier.scrollable(drag, Orientation.Horizontal),
            ).testTag("guide"),
        ) {
            TimeHeader(model, channelWidth, pxPerMs, span)
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), state, contentPadding = padding, userScrollEnabled = !tv) {
                    items(model.ids.size, contentType = { 0 }) { index ->
                        val row = model.row(index); val here = tv && index == model.cursor
                        Row(Modifier.fillMaxWidth().height(rowHeight).padding(vertical = 1.dp)) {
                            GuideChannel(row?.channel, model.playing?.id == row?.channel?.id && row != null, logos, channelWidth, here, onClick = { onChannel(index) }, onLong = { row?.let { onActions(it.channel) } })
                            if (row != null) Cells(model, row, pxPerMs, span, if (here) model.guideTime else null, focused, onCell = { p -> if (p == null || p.start <= model.now && p.stop > model.now) onChannel(index) else onProgramme(index, p) }, onLong = { onActions(row.channel) })
                        }
                    }
                }
                NowLine(model, channelWidth, pxPerMs, c.accent)
            }
        }
    }
}

private fun GuideCell<*>.contains(time: Long) = time in start until end

@Composable
private fun GuideChannel(channel: ChannelRow?, playing: Boolean, logos: LogoSize, width: Dp, here: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val c = Kliq.colors; val narrow = Kliq.form == FormFactor.PHONE
    Row(
        Modifier.width(width).fillMaxHeight().padding(end = 2.dp).clip(Shapes.small).background(if (here) c.raised else c.surface).focusProperties { canFocus = false }
            .combinedClickable(onLongClick = onLong, onClick = onClick).drawWithContent { drawContent(); if (playing) drawRect(c.accent, Offset.Zero, Size(3.dp.toPx(), size.height)) }.padding(horizontal = Space.s),
        Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
    ) {
        if (channel == null) return@Row
        if (narrow) Column(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            ChannelLogo(channel.logo, channel.name, 28.dp)
            Text(channel.name, style = Kliq.type.small.copy(fontSize = Kliq.type.small.fontSize * 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.muted)
        } else {
            ChannelLogo(channel.logo, channel.name, minOf(logoHeight(logos, true), 34.dp))
            Text(channel.name, style = Kliq.type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Cells(model: LiveModel, row: LiveRow, pxPerMs: Float, span: Long, cursorTime: Long?, focused: Boolean, onCell: (ProgrammeRow?) -> Unit, onLong: () -> Unit) {
    val c = Kliq.colors
    val cells = remember(row, model.axis) { model.cells(row) }
    // Which programmes exist changes only when the view crosses an hour.
    val block by remember(span) { derivedStateOf { Math.floorDiv(model.guideStart, HOUR) * HOUR } }
    val near = remember(cells, block, span) { cells.filter { it.end > block && it.start < block + span + 2 * HOUR } }
    val now = model.now
    Layout(
        content = {
            for (cell in near) {
                val here = cursorTime != null && cell.contains(cursorTime); val lit = here && focused; val live = cell.contains(now)
                Box(
                    Modifier.fillMaxSize().padding(end = 2.dp).clip(Shapes.small).background(if (lit) c.focus else if (here) c.line else if (live) c.raised else c.surface).focusProperties { canFocus = false }
                        .combinedClickable(onLongClick = onLong) { onCell(cell.programme) }.padding(horizontal = 10.dp),
                    Alignment.CenterStart,
                ) {
                    val p = cell.programme
                    if (p == null) Text(tr("No listing"), style = Kliq.type.small, color = if (lit) c.onFocusMuted else c.muted, maxLines = 1, softWrap = false)
                    else Column(Modifier.unlessSliver()) {
                        Text(p.title, style = Kliq.type.label, color = if (lit) c.onFocus else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val clock = rememberClockFormat()
                        Text(tr("{0} to {1}", clock(p.start), clock(p.stop)), style = Kliq.type.time, color = if (lit) c.onFocusMuted else c.muted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize().clipToBounds(),
    ) { measurables, constraints ->
        val start = model.guideStart; val width = constraints.maxWidth; val height = constraints.maxHeight
        // Clipping each block to the visible part keeps its title readable once its start has scrolled away.
        val placed = measurables.mapIndexedNotNull { i, m ->
            val left = ((near[i].start - start) * pxPerMs).toInt().coerceAtLeast(0); val right = ((near[i].end - start) * pxPerMs).toInt().coerceAtMost(width)
            if (right - left < 2) null else m.measure(Constraints.fixed(right - left, height)) to left
        }
        layout(width, height) { placed.forEach { (p, x) -> p.place(x, 0) } }
    }
}

@Composable
private fun TimeHeader(model: LiveModel, channelWidth: Dp, pxPerMs: Float, span: Long) {
    val c = Kliq.colors; val clock = rememberClockFormat(); val day = rememberDayFormat()
    val block by remember { derivedStateOf { GuideAxis.floorSlot(model.guideStart) } }
    val slots = remember(block, span) { generateSequence(block) { it + GuideAxis.SLOT }.takeWhile { it < block + span + 2 * GuideAxis.SLOT }.toList() }
    Row(Modifier.fillMaxWidth().height(28.dp)) {
        Text(if (Kliq.form == FormFactor.PHONE) day(block).substringBefore(",") else day(block), Modifier.width(channelWidth).align(Alignment.CenterVertically).padding(start = Space.s), style = Kliq.type.label, maxLines = 1)
        Layout({ slots.forEach { Text(clock(it), style = Kliq.type.time, color = c.muted, maxLines = 1, softWrap = false) } }, Modifier.weight(1f).fillMaxHeight().clipToBounds()) { items, constraints ->
            val placed = items.map { it.measure(Constraints()) }
            layout(constraints.maxWidth, constraints.maxHeight) { placed.forEachIndexed { i, p -> p.place(((slots[i] - model.guideStart) * pxPerMs).toInt() + 4, (constraints.maxHeight - p.height) / 2) } }
        }
    }
}

/** The tuner needle: the present moment, drawn over every row. */
@Composable
private fun NowLine(model: LiveModel, channelWidth: Dp, pxPerMs: Float, color: Color) {
    Box(Modifier.fillMaxSize().padding(start = channelWidth).clipToBounds().drawWithContent {
        val x = (model.now - model.guideStart) * pxPerMs
        if (x >= 0 && x <= size.width) drawRect(color, Offset(x, 0f), Size(2.dp.toPx(), size.height))
    })
}

/** A few minutes of a programme leave no room for words, so none are drawn there. */
private fun Modifier.unlessSliver() = layout { m, c -> if (c.maxWidth < 26.dp.roundToPx()) layout(0, 0) {} else m.measure(c).let { p -> layout(p.width, p.height) { p.place(0, 0) } } }
