package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.KliqMark
import tv.kliq.app.ui.live.VideoSlot
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space

fun tabName(t: Tab) = when (t) { Tab.HOME -> tr("Home"); Tab.LIVE -> tr("Live TV"); Tab.MOVIES -> tr("Movies"); Tab.SERIES -> tr("Series"); Tab.FAVORITES -> tr("Favorites"); Tab.SEARCH -> tr("Search"); Tab.SETTINGS -> tr("Settings") }
private fun tabIcon(t: Tab): ImageVector = when (t) { Tab.HOME -> KIcons.Home; Tab.LIVE -> KIcons.Live; Tab.MOVIES -> KIcons.Movie; Tab.SERIES -> KIcons.Series; Tab.FAVORITES -> KIcons.Star; Tab.SEARCH -> KIcons.Search; Tab.SETTINGS -> KIcons.Settings }

val RailWidth = 64.dp

/** Icons at rest. Names appear while the remote is on the rail, drawn over the screen so nothing shifts. */
@Composable
fun TvRail(selected: Tab, onSelect: (Tab) -> Unit, focus: FocusRequester, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }; val current = remember { FocusRequester() }
    val width by animateDpAsState(if (open) 200.dp else RailWidth, androidx.compose.animation.core.tween(120), label = "rail")
    Column(
        modifier.width(width).fillMaxHeight().background(if (open) Kliq.colors.surface else Kliq.colors.background).padding(horizontal = Space.s, vertical = 28.dp)
            .onFocusChanged { open = it.hasFocus }.focusRequester(focus).focusProperties { onEnter = { current.requestFocus() } }.focusGroup(),
        Arrangement.spacedBy(Space.s),
    ) {
        KliqMark(24.dp, Modifier.padding(start = 0.dp).align(Alignment.Start).padding(horizontal = 12.dp).size(24.dp))
        Spacer(Modifier.weight(1f))
        Tab.entries.forEach { t ->
            KSurface({ onSelect(t) }, Modifier.fillMaxWidth().then(if (t == selected) Modifier.focusRequester(current) else Modifier).semantics { contentDescription = tabName(t) }, selected = t == selected, role = Role.Tab) {
                Row(Modifier.height(48.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(Space.l), Alignment.CenterVertically) { Icon(tabIcon(t), null, Modifier.size(24.dp)); if (open) Text(tabName(t), style = Kliq.type.item, maxLines = 1, softWrap = false) }
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

/** Seven tabs do not fit a thumb on a narrow phone. Favorites and Settings open from the top of Home instead. */
val PhoneTabs = listOf(Tab.HOME, Tab.LIVE, Tab.MOVIES, Tab.SERIES, Tab.SEARCH)

@Composable
fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) = Row(Modifier.fillMaxWidth().background(Kliq.colors.surface).navigationBarsPadding().height(64.dp)) {
    PhoneTabs.forEach { t -> TouchTab(t, t == selected || t == Tab.HOME && selected !in PhoneTabs, Modifier.weight(1f).fillMaxHeight()) { onSelect(t) } }
}

@Composable
fun TabletRail(selected: Tab, onSelect: (Tab) -> Unit) {
    val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
    Column(Modifier.width(if (short) 76.dp else 88.dp).fillMaxHeight().background(Kliq.colors.surface).padding(vertical = if (short) Space.xs else Space.xl), Arrangement.spacedBy(if (short) 0.dp else Space.s), Alignment.CenterHorizontally) {
        if (!short) { KliqMark(28.dp); Spacer(Modifier.height(Space.l)) }
        Tab.entries.forEach { t -> TouchTab(t, t == selected, Modifier.fillMaxWidth().then(if (short) Modifier.weight(1f) else Modifier.height(64.dp))) { onSelect(t) } }
    }
}

@Composable
private fun TouchTab(t: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = KSurface(onClick, modifier, tick = false, role = Role.Tab, color = Kliq.colors.surface, contentColor = if (selected) Kliq.colors.accentText else Kliq.colors.muted, selected = selected) {
    Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) { Icon(tabIcon(t), null, Modifier.size(24.dp)); Text(tabName(t), style = Kliq.type.small, maxLines = 1, autoSize = TextAutoSize.StepBased(9.sp, 12.sp, 0.5.sp)) }
}

/** Keeps the channel in view while using the rest of the app on a touch screen. */
@Composable
fun MiniPlayer(app: AppModel) {
    val channel = app.live.playing ?: return; val state by app.graph.player.state.collectAsState(); val paused = state.phase == PlayPhase.PAUSED
    KSurface({ app.open(Tab.LIVE) }, Modifier.fillMaxWidth().semantics { contentDescription = tr("Now playing {0}. Open Live TV", channel.name) }, tick = false, color = Kliq.colors.raised, shape = androidx.compose.ui.graphics.RectangleShape) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
            Box(Modifier.height(60.dp).aspectRatio(16f / 9f).background(Color.Black)) { VideoSlot(Modifier.fillMaxWidth().height(60.dp)) }
            Column(Modifier.weight(1f)) { Text(app.live.playingGuide.now?.title ?: channel.name, style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis); if (app.live.playingGuide.now != null) Text(channel.name, style = Kliq.type.small, color = Kliq.colors.muted, maxLines = 1) }
            KIconButton(if (paused) KIcons.Play else KIcons.Pause, if (paused) tr("Play") else tr("Pause"), app.graph.player::togglePlay); KIconButton(KIcons.Close, tr("Stop"), app.live::stop)
        }
    }
}
