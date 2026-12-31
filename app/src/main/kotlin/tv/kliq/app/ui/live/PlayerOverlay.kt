package tv.kliq.app.ui.live

import tv.kliq.app.ui.util.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.kliq.app.ui.util.awaitFrame
import kotlinx.coroutines.delay
import tv.kliq.app.data.AspectMode
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.playback.PlaybackEngine
import tv.kliq.app.playback.PlaybackState
import tv.kliq.app.ui.components.ChannelLogo
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.KliqTheme
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.minutesLeft
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.core.guide.progress
import tv.kliq.core.playback.Failure

enum class PlayerPanel { AUDIO, SUBTITLES, ASPECT, INFO }

fun failureText(f: Failure?): String = when (f) {
    Failure.NETWORK -> tr("The connection to this channel was lost.")
    Failure.TIMEOUT -> tr("This channel is taking too long to start.")
    Failure.SERVER_BUSY -> tr("The provider's server is busy, or your account is already in use on another device.")
    Failure.UNAUTHORIZED -> tr("The provider did not accept this account for this channel.")
    Failure.NOT_FOUND -> tr("This channel is not available from the provider right now.")
    Failure.DECODER -> tr("This device could not decode this channel's video.")
    Failure.UNSUPPORTED -> tr("This channel uses a format that KLIQ TV cannot play.")
    else -> tr("This channel could not be played.")
}

/** Loading, reconnecting and failure messages for a channel. Sits on the picture in both the small and full views. */
@Composable
fun PlaybackStatus(model: LiveModel, engine: PlaybackEngine, compact: Boolean, modifier: Modifier = Modifier) {
    val state by engine.state.collectAsState(); val channel = model.playing ?: return
    StreamStatus(model.problem, state, compact, ::failureText, { retry(model, engine) }, modifier) { if (!compact) ChannelLogo(channel.logo, channel.name, 96.dp) }
}

/** @param soundOnly shown while there is sound and no picture. */
@Composable
fun StreamStatus(problem: String?, state: PlaybackState, compact: Boolean, text: (Failure?) -> String, onRetry: () -> Unit, modifier: Modifier = Modifier, soundOnly: @Composable () -> Unit = {}) = Box(modifier.fillMaxSize(), Alignment.Center) {
    when {
        problem != null || state.phase == PlayPhase.FAILED -> Column(
            Modifier.fillMaxSize().background(Color(0xD9101216)).padding(if (compact) Space.m else Space.xl).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(Space.m, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Text(problem ?: text(state.failure), Modifier.widthIn(max = 420.dp), style = if (compact) Kliq.type.small else Kliq.type.heading, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (!compact || Kliq.form.isTouch) // On TV the player itself holds focus, and OK means this button.
                KButton(tr("Try again"), onRetry, icon = KIcons.Refresh, forceFocused = Kliq.form.isTv)
        }
        state.phase == PlayPhase.LOADING || state.phase == PlayPhase.RECOVERING -> Column(if (compact) Modifier else Modifier.clip(Shapes.large).background(Color(0x99101216)).padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
            CircularProgressIndicator(Modifier.size(if (compact) 24.dp else 40.dp), Kliq.colors.accent, strokeWidth = 3.dp)
            if (state.phase == PlayPhase.RECOVERING && !compact) Text(tr("Reconnecting"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Kliq.type.label, color = Color.White)
        }
        state.phase == PlayPhase.PLAYING && !state.hasVideo -> soundOnly()
    }
}

private fun failed(model: LiveModel, engine: PlaybackEngine) = model.problem != null || engine.state.value.phase == PlayPhase.FAILED
private fun retry(model: LiveModel, engine: PlaybackEngine) { model.playing?.let { if (model.problem != null) model.tune(it.id) else engine.retry() } }

/** Full-screen player. Controls show on interaction and leave by themselves. */
@Composable
fun FullscreenPlayer(model: LiveModel, engine: PlaybackEngine, settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onExit: () -> Unit, onPip: (() -> Unit)?, onActions: (ChannelRow) -> Unit) {
    // Controls sit on video, so they are always the dark theme.
    KliqTheme(tv.kliq.app.data.ThemeMode.DARK, settings.accent, Kliq.form) {
        val tv = Kliq.form.isTv
        val state by engine.state.collectAsState()
        var controls by remember { mutableStateOf(false) }; var list by remember { mutableStateOf(false) }; var panel by remember { mutableStateOf<PlayerPanel?>(null) }
        var banner by remember { mutableStateOf(true) }; var activity by remember { mutableIntStateOf(0) }
        val base = remember { FocusRequester() }; val first = remember { FocusRequester() }; val listFocus = remember { FocusRequester() }
        val channel = model.playing

        androidx.activity.compose.BackHandler(controls || list) { controls = false; list = false }
        LaunchedEffect(channel?.id) { banner = true; delay(BANNER_TIME); banner = false }
        LaunchedEffect(controls, activity, panel) { if (controls && panel == null) { delay(CONTROLS_TIME); controls = false } }
        if (tv) LaunchedEffect(controls, list) { awaitFrame(); runCatching { if (list) listFocus.requestFocus() else if (controls) first.requestFocus() else base.requestFocus() } }

        Box(
            Modifier.fillMaxSize().testTag("fullscreen").onPreviewKeyEvent { activity++; false }
                .then(if (tv) Modifier.focusRequester(base).onKeyEvent { e ->
                    // Handled here because Compose would otherwise spend Back on moving focus outwards.
                    if (e.key == Key.Back) { if (e.type == KeyEventType.KeyUp) { if (controls || list) { controls = false; list = false } else onExit() }; return@onKeyEvent true }
                    if (controls || list) return@onKeyEvent false
                    val down = e.type == KeyEventType.KeyDown
                    when (e.key) {
                        Key.DirectionUp -> { if (down) model.zap(-1); true }
                        Key.DirectionDown -> { if (down) model.zap(1); true }
                        Key.DirectionLeft -> { if (!down) { list = true }; true }
                        Key.DirectionRight -> { if (!down) controls = true; true }
                        Key.DirectionCenter, Key.Enter, Key.Menu -> { if (!down) { if (e.key != Key.Menu && failed(model, engine)) retry(model, engine) else controls = true }; true }
                        else -> false
                    }
                }.focusable() else Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onSettings { it.copy(aspect = AspectMode.entries[(it.aspect.ordinal + 1) % 3]) } }) { if (list) list = false else controls = !controls } }
                    .pointerInput(Unit) { var total = 0f; detectVerticalDragGestures({ total = 0f }, { if (total > 140.dp.toPx()) onExit() else if (total < -140.dp.toPx()) list = true }) { _, d -> total += d } }),
        ) {
            PlaybackStatus(model, engine, compact = false)

            AnimatedVisibility(controls || banner && !list, Modifier.align(Alignment.BottomCenter), fadeIn(), fadeOut()) {
                Column(Modifier.fillMaxWidth().coversPicture(64.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6101216)))).safeDrawingPadding().padding(horizontal = if (tv) 48.dp else Space.l).padding(top = 64.dp, bottom = if (tv) 32.dp else Space.m), Arrangement.spacedBy(Space.m)) {
                    if (channel != null) NowBanner(model, channel)
                    if (controls) Controls(model, engine, settings, first, onList = { controls = false; list = true }, onPanel = { panel = it }, onExit = onExit, onPip = onPip)
                }
            }

            if (!tv) AnimatedVisibility(controls, Modifier.align(Alignment.TopStart), fadeIn(), fadeOut()) { Box(Modifier.safeDrawingPadding().padding(Space.s)) { KIconButton(KIcons.Back, tr("Leave full screen"), onExit) } }
            if (!tv) AnimatedVisibility(controls && state.phase in setOf(PlayPhase.PLAYING, PlayPhase.PAUSED), Modifier.align(Alignment.Center), fadeIn(), fadeOut()) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
                    KIconButton(KIcons.Previous, tr("Previous channel"), { model.zap(-1) }, size = 56.dp)
                    KIconButton(if (state.phase == PlayPhase.PAUSED) KIcons.Play else KIcons.Pause, if (state.phase == PlayPhase.PAUSED) tr("Play") else tr("Pause"), engine::togglePlay, Modifier.clip(Shapes.large).background(Color(0x66101216)), size = 72.dp)
                    KIconButton(KIcons.Next, tr("Next channel"), { model.zap(1) }, size = 56.dp)
                }
            }

            AnimatedVisibility(list, Modifier.align(Alignment.CenterStart), fadeIn(), fadeOut()) {
                Column(Modifier.width(if (tv) 480.dp else 340.dp).fillMaxHeight().background(Color(0xF214171C)).safeDrawingPadding().padding(Space.m)
                    .onPreviewKeyEvent { if (it.key == Key.Back && it.type == KeyEventType.KeyUp) { list = false; true } else it.key == Key.Back }) {
                    Text(filterName(model.filter, model.choices), Modifier.padding(Space.m), style = Kliq.type.heading)
                    if (tv) TvChannelList(model, settings.logoSize, listFocus, Modifier.fillMaxSize(), onExitUp = {}, onExitLeft = { list = false }, onExitRight = { list = false }, onSelect = { model.tuneIndex(it); list = false }, onActions = onActions)
                    else TouchChannelList(model, settings.logoSize, Modifier.fillMaxSize(), onSelect = { model.tuneIndex(it); list = false }, onActions = onActions)
                }
            }
            if (model.typedNumber.isNotEmpty()) Text(model.typedNumber, Modifier.align(Alignment.TopEnd).padding(48.dp).clip(Shapes.medium).background(Color(0xD9101216)).padding(horizontal = Space.xl, vertical = Space.m), style = Kliq.type.display, color = Color.White)
        }
        panel?.let { PlayerPanelSheet(it, engine, settings, onSettings) { panel = null } }
    }
}

@Composable
private fun NowBanner(model: LiveModel, channel: ChannelRow) {
    val clock = rememberClockFormat(); val g = model.playingGuide; val c = Kliq.colors
    CompositionLocalProvider(LocalContentColor provides c.text) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.l), Alignment.CenterVertically) {
            ChannelLogo(channel.logo, channel.name, if (Kliq.form.isTv) 64.dp else 44.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Text(listOfNotNull(channel.number?.toString(), channel.name).joinToString("  "), style = Kliq.type.label, color = c.muted, maxLines = 1)
                Text(g.now?.title ?: channel.name, style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                g.now?.let {
                    ProgressLine(progress(it.start, it.stop, model.now), Modifier.fillMaxWidth().padding(vertical = 4.dp), 4.dp)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Text(tr("{0} to {1}, {2}", clock(it.start), clock(it.stop), minutesLeft(it.stop, model.now)), style = Kliq.type.time, color = c.muted, maxLines = 1)
                        g.next?.let { n -> Text(tr("Next at {0}: {1}", clock(n.start), n.title), Modifier.weight(1f, false).padding(start = Space.l), style = Kliq.type.time, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Controls(model: LiveModel, engine: PlaybackEngine, settings: Settings, first: FocusRequester, onList: () -> Unit, onPanel: (PlayerPanel) -> Unit, onExit: () -> Unit, onPip: (() -> Unit)?) {
    val state by engine.state.collectAsState(); val channel = model.playing ?: return; val tv = Kliq.form.isTv
    Row(Modifier.fillMaxWidth().focusGroup(), Arrangement.spacedBy(if (tv) Space.s else 2.dp), Alignment.CenterVertically) {
        if (tv) {
            KIconButton(if (state.phase == PlayPhase.PAUSED) KIcons.Play else KIcons.Pause, if (state.phase == PlayPhase.PAUSED) tr("Play") else tr("Pause"), engine::togglePlay, Modifier.focusRequester(first))
            KIconButton(KIcons.Previous, tr("Previous channel"), { model.zap(-1) }); KIconButton(KIcons.Next, tr("Next channel"), { model.zap(1) })
        }
        KIconButton(KIcons.List, tr("Channel list"), onList)
        KIconButton(if (channel.favorite) KIcons.StarFilled else KIcons.Star, if (channel.favorite) tr("Remove from favorites") else tr("Add to favorites"), { model.toggleFavorite(channel.id, !channel.favorite) }, tint = if (channel.favorite) Kliq.colors.accent else Color.Unspecified)
        Spacer(Modifier.weight(1f))
        if (state.audio.size > 1) KIconButton(KIcons.Audio, tr("Audio track"), { onPanel(PlayerPanel.AUDIO) })
        if (state.subtitles.isNotEmpty()) KIconButton(KIcons.Captions, tr("Subtitles"), { onPanel(PlayerPanel.SUBTITLES) }, selected = state.subtitlesOn)
        KIconButton(KIcons.Aspect, tr("Picture size"), { onPanel(PlayerPanel.ASPECT) })
        KIconButton(KIcons.Info, tr("Playback information"), { onPanel(PlayerPanel.INFO) })
        if (onPip != null) KIconButton(KIcons.Pip, tr("Picture in picture"), onPip)
        KIconButton(KIcons.Collapse, tr("Leave full screen"), onExit)
    }
}

@Composable
internal fun PlayerPanelSheet(panel: PlayerPanel, engine: PlaybackEngine, settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onClose: () -> Unit) {
    val state by engine.state.collectAsState()
    KSheet(onClose, when (panel) { PlayerPanel.AUDIO -> tr("Audio"); PlayerPanel.SUBTITLES -> tr("Subtitles"); PlayerPanel.ASPECT -> tr("Picture size"); PlayerPanel.INFO -> tr("Playback information") }) {
        when (panel) {
            PlayerPanel.AUDIO -> state.audio.forEach { t -> KRow(t.label, { engine.selectAudio(t.id); onClose() }, selected = t.selected) }
            PlayerPanel.SUBTITLES -> { KRow(tr("Off"), { engine.selectSubtitle(null); onClose() }, selected = !state.subtitlesOn); state.subtitles.forEach { t -> KRow(t.label, { engine.selectSubtitle(t.id); onClose() }, detail = if (t.closedCaptions) tr("Appear only while the channel sends them") else null, selected = t.selected && state.subtitlesOn) } }
            PlayerPanel.ASPECT -> AspectMode.entries.forEach { m -> KRow(aspectName(m), { onSettings { it.copy(aspect = m) }; onClose() }, detail = aspectDetail(m), selected = settings.aspect == m) }
            PlayerPanel.INFO -> {
                var info by remember { mutableStateOf(engine.info()) }
                LaunchedEffect(Unit) { while (true) { info = engine.info(); delay(1000) } }
                val i = info
                KRow(tr("Video"), {}, value = i?.video ?: tr("None")); KRow(tr("Audio"), {}, value = i?.audio ?: tr("None")); KRow(tr("Stream type"), {}, value = i?.format ?: tr("Unknown")); KRow(tr("Decoder"), {}, value = i?.decoder?.let { tr(it) } ?: tr("Unknown"))
                KRow(tr("Buffered"), {}, value = tr("{0} seconds", "%.1f".format(tv.kliq.app.ui.util.Strings.locale, (i?.bufferedMs ?: 0) / 1000f))); KRow(tr("Dropped frames"), {}, value = (i?.droppedFrames ?: 0).toString())
            }
        }
    }
}

fun aspectName(m: AspectMode) = when (m) { AspectMode.FIT -> tr("Fit"); AspectMode.FILL -> tr("Stretch"); AspectMode.ZOOM -> tr("Zoom") }
fun aspectDetail(m: AspectMode) = when (m) { AspectMode.FIT -> tr("Shows the whole picture"); AspectMode.FILL -> tr("Fills the screen and may distort the picture"); AspectMode.ZOOM -> tr("Fills the screen and trims the edges") }

private const val CONTROLS_TIME = 5_000L
private const val BANNER_TIME = 4_000L
