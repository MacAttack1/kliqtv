package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import tv.kliq.app.ui.util.awaitFrame
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.kliq.app.CrashLog
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space

/** Shows a bundled text. Blank lines separate paragraphs and "# " starts a heading, and the document's own title is left to the page. Up and Down scroll it on TV. */
@Composable
fun DocumentPage(app: AppModel, title: String, asset: String) {
    val paragraphs by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { (if (asset == CrashLog.PAGE) CrashLog.read(app.getApplication()) else app.graph.context.assets.open(asset).bufferedReader().use { it.readText() }).split(Regex("\n\\s*\n")).map(String::trim).filter(String::isNotEmpty).let { if (it.firstOrNull()?.startsWith("# KLIQ TV") == true) it.drop(1) else it } } }
    val list = rememberLazyListState(); val scope = rememberCoroutineScope(); val focus = remember { FocusRequester() }; val tv = Kliq.form.isTv
    Column(Modifier.fillMaxSize().padding(horizontal = if (tv) 40.dp else 0.dp), horizontalAlignment = if (tv) Alignment.Start else Alignment.CenterHorizontally) {
        Row(Modifier.padding(horizontal = if (tv) 0.dp else Space.s, vertical = if (tv) 0.dp else Space.s).padding(top = if (tv) 32.dp else 0.dp).align(Alignment.Start), verticalAlignment = Alignment.CenterVertically) {
            if (!tv) KIconButton(KIcons.Back, tr("Back"), app::pop)
            Text(title, Modifier.padding(start = Space.xs, bottom = Space.s).semantics { heading() }, style = Kliq.type.title)
        }
        LazyColumn(
            Modifier.weight(1f).widthIn(max = 680.dp).then(if (tv) Modifier.focusRequester(focus).onKeyEvent { e ->
                val step = when (e.key) { Key.DirectionDown -> 260f; Key.DirectionUp -> -260f; else -> return@onKeyEvent false }
                if (e.type == KeyEventType.KeyDown) scope.launch { list.animateScrollBy(step) }; true
            }.focusable() else Modifier), list, PaddingValues(start = if (tv) Space.xs else Space.l, end = Space.l, bottom = Space.xxl),
        ) {
            items(paragraphs) { p -> if (p.startsWith("# ")) Text(p.drop(2), Modifier.padding(top = Space.l, bottom = Space.s).semantics { heading() }, style = Kliq.type.heading) else Text(p, Modifier.padding(bottom = Space.m), style = Kliq.type.body) }
        }
    }
    if (tv) LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
}
