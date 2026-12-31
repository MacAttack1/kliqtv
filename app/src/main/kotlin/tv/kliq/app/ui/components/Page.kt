package tv.kliq.app.ui.components

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.kliq.app.ui.util.awaitFrame
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space

/** Remembers which control had focus, so coming back to a screen lands where the person left it. */
class FocusMemory(var last: String? = null) {
    var pending = last != null
    /** When a screen closes, Android hands focus to whatever is nearest on the next one. That is not a choice worth remembering. */
    var settled = false
}

private val MemorySaver = Saver<FocusMemory, String>({ it.last }, { FocusMemory(it) })
val LocalFocusMemory = compositionLocalOf<FocusMemory?> { null }

internal fun Modifier.focusMemo(key: String?): Modifier = if (key == null) this else composed {
    val memory = LocalFocusMemory.current ?: return@composed Modifier
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (memory.pending && memory.last == key) { memory.pending = false; awaitFrame(); runCatching { requester.requestFocus() } } }
    Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused && memory.settled) { memory.last = key; memory.pending = false } }
}

/** Gives a TV screen its starting focus: the last used control, or else the first. */
@Composable
fun FocusScope(entry: FocusRequester = remember { FocusRequester() }, modifier: Modifier = Modifier, start: FocusRequester = entry, content: @Composable () -> Unit) {
    val memory = rememberSaveable(saver = MemorySaver) { FocusMemory() }
    CompositionLocalProvider(LocalFocusMemory provides memory) {
        Box(modifier.focusRequester(entry).focusGroup()) { content() }
        if (Kliq.form.isTv) LaunchedEffect(Unit) {
            val fresh = memory.last == null
            // Give a remembered control a few frames to come back before falling back to the first.
            repeat(if (memory.pending) 6 else 1) { awaitFrame() }
            memory.settled = true
            if (memory.pending || fresh) { memory.pending = false; repeat(300) { if (runCatching { start.requestFocus() }.getOrDefault(false)) return@LaunchedEffect; awaitFrame() } }
        }
    }
}

/** Keeps room around the focused control while a remote scrolls, so the title above a row stays in view. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TvScroll(content: @Composable () -> Unit) {
    if (!Kliq.form.isTv) return content()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val spec = remember(density) { with(density) { val before = 60.dp.toPx(); val after = 28.dp.toPx(); object : androidx.compose.foundation.gestures.BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float { val end = offset + size + after - containerSize; return if (offset < before) offset - before else if (end > 0) minOf(end, offset - before) else 0f }
    } } }
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Settings-style page. A TV shows the title and its explanation beside the list, which keeps rows at
 * a readable width. Touch screens get a title bar with Back.
 */
@Composable
fun PageScaffold(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, detail: String? = null, aside: @Composable (() -> Unit)? = null, actions: @Composable (() -> Unit)? = null, spacing: Dp = 0.dp, entry: FocusRequester = remember { FocusRequester() }, startInList: Boolean = false, content: LazyListScope.() -> Unit) {
    val list = remember { FocusRequester() }
    FocusScope(entry, modifier.fillMaxSize(), if (startInList) list else entry) {
    val state = rememberLazyListState()
    if (Kliq.form.isTv) Row(Modifier.fillMaxSize().padding(start = 40.dp, end = 32.dp), Arrangement.spacedBy(40.dp)) {
        Column(Modifier.width(264.dp).padding(top = 40.dp), Arrangement.spacedBy(Space.m)) {
            Text(title, Modifier.semantics { heading() }, style = Kliq.type.display.copy(fontSize = Kliq.type.title.fontSize * 1.2f, lineHeight = Kliq.type.title.lineHeight * 1.2f))
            if (detail != null) Text(detail, style = Kliq.type.body, color = Kliq.colors.muted)
            aside?.invoke(); actions?.invoke()
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight().imePadding().focusRequester(list).focusGroup(), state, PaddingValues(top = 36.dp, bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = if (onBack != null) Space.s else Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) KIconButton(KIcons.Back, tr("Back"), onBack)
            Text(title, Modifier.padding(start = if (onBack != null) Space.xs else 0.dp, top = Space.s, bottom = Space.s).semantics { heading() }, style = Kliq.type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().imePadding(), state, PaddingValues(start = Space.s, end = Space.s, bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(spacing)) {
            if (detail != null) item(key = "detail") { Text(detail, Modifier.padding(Space.s, 0.dp, Space.s, Space.m), style = Kliq.type.body, color = Kliq.colors.muted) }
            if (aside != null) item(key = "aside") { Box(Modifier.padding(horizontal = Space.s)) { aside() } }
            content()
        }
        // Within reach of a thumb, and in view however long the list is.
        if (actions != null) Box(Modifier.fillMaxWidth().background(Kliq.colors.surface).padding(horizontal = Space.l, vertical = Space.xs), Alignment.Center) { Box(Modifier.widthIn(max = 640.dp).fillMaxWidth()) { actions() } }
    }
    }
}

fun LazyListScope.section(title: String) = item(key = "section:$title") { Text(title, Modifier.padding(Space.l, Space.xl, Space.l, Space.s).semantics { heading() }, style = Kliq.type.label, color = Kliq.colors.accentText) }
fun LazyListScope.note(text: String) = item(key = "note:$text") { Text(text, Modifier.padding(Space.l, Space.s), style = Kliq.type.small, color = Kliq.colors.muted) }

/** A row that opens a short list of choices. */
@Composable
fun <T> KChoiceRow(title: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit, detail: ((T) -> String?)? = null, summary: String? = null, enabled: (T) -> Boolean = { true }) {
    var open by remember { mutableStateOf(false) }
    KRow(title, { open = true }, value = name(selected), detail = summary)
    if (open) KSheet({ open = false }, title) { options.forEach { o -> KRow(name(o), { onPick(o); open = false }, detail = detail?.invoke(o), selected = o == selected, enabled = enabled(o)) } }
}
