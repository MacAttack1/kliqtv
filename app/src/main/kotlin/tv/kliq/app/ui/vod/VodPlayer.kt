package tv.kliq.app.ui.vod

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import tv.kliq.app.data.Settings
import tv.kliq.app.data.ThemeMode
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.playback.PlaybackEngine
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.live.PlayerPanel
import tv.kliq.app.ui.live.PlayerPanelSheet
import tv.kliq.app.ui.live.coversPicture
import tv.kliq.app.ui.live.StreamStatus
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.KliqTheme
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.awaitFrame
import tv.kliq.app.ui.util.tr
import tv.kliq.core.playback.Failure

fun vodFailureText(f: Failure?): String = when (f) {
    Failure.NETWORK -> tr("The connection was lost.")
    Failure.TIMEOUT -> tr("This is taking too long to start.")
    Failure.SERVER_BUSY -> tr("The provider's server is busy, or your account is already in use on another device.")
    Failure.UNAUTHORIZED -> tr("The provider did not accept this account.")
    Failure.NOT_FOUND -> tr("The provider no longer has this video.")
    Failure.DECODER -> tr("This device could not decode this video.")
    Failure.UNSUPPORTED -> tr("This video uses a format that KLIQ TV cannot play.")
    else -> tr("This video could not be played.")
}

fun clockTime(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

private const val BACK_STEP = 10_000L
private const val AHEAD_STEP = 30_000L
private const val SETTLE = 450L
private const val CONTROLS_TIME = 4_000L
private const val NEXT_COUNTDOWN = 8

/** How far one press moves. Holding the button speeds up, and more so in a long film. */
internal fun scrubStep(repeats: Int, durationMs: Long): Long = when { repeats < 4 -> 10_000L; repeats < 14 -> 30_000L; else -> (durationMs / 60).coerceIn(30_000L, 120_000L) }

/** Full-screen player for movies and episodes: a timeline, skips, and the next episode when one ends. */
@Composable
fun VodPlayer(model: VodModel, engine: PlaybackEngine, settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onPip: (() -> Unit)?) = KliqTheme(ThemeMode.DARK, settings.accent, Kliq.form) {
    val playing = model.playing ?: return@KliqTheme; val tv = Kliq.form.isTv; val state by engine.state.collectAsState()
    var controls by remember { mutableStateOf(true) }; var panel by remember { mutableStateOf<PlayerPanel?>(null) }; var activity by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(0) }; var duration by remember { mutableLongStateOf(0) }; var buffered by remember { mutableLongStateOf(0) }
    /** Where the timeline points while somebody is moving through it. The video follows once they stop. */
    var target by remember { mutableStateOf<Long?>(null) }; var repeats by remember { mutableIntStateOf(0) }; var dragging by remember { mutableStateOf(false) }
    val base = remember { FocusRequester() }; val bar = remember { FocusRequester() }
    val failed = model.problem != null || state.phase == PlayPhase.FAILED; val paused = state.phase == PlayPhase.PAUSED; val ended = state.phase == PlayPhase.ENDED
    val key = playing.episode?.key

    fun read() { position = engine.positionMs; duration = engine.durationMs; buffered = engine.bufferedMs }
    fun seek(to: Long) { engine.seekTo(to); read() }
    fun skip(by: Long) { activity++; seek((target ?: engine.positionMs) + by); target = null }
    fun scrub(forward: Boolean) { if (duration <= 0) return; repeats++; val step = scrubStep(repeats, duration); target = ((target ?: engine.positionMs) + if (forward) step else -step).coerceIn(0, duration); activity++ }

    LaunchedEffect(key, playing.item.id) { controls = true; target = null }
    LaunchedEffect(Unit) { while (true) { read(); delay(if (controls || target != null) 250 else 1_000) } }
    LaunchedEffect(target, dragging) { val t = target ?: return@LaunchedEffect; if (dragging) return@LaunchedEffect; delay(SETTLE); seek(t); target = null; repeats = 0 }
    LaunchedEffect(controls, activity, panel, paused, dragging, target) { if (controls && panel == null && !paused && !dragging && target == null) { delay(CONTROLS_TIME); controls = false } }
    LaunchedEffect(ended) { if (ended && playing.next == null) model.stop() }
    if (tv) LaunchedEffect(controls, ended) { if (!ended) { awaitFrame(); runCatching { if (controls) bar.requestFocus() else base.requestFocus() } } }
    androidx.activity.compose.BackHandler(controls && !tv && !failed) { model.stop() }

    /** The same on the bare picture and on the timeline, so nobody has to look for the controls first. */
    fun timelineKey(e: KeyEvent): Boolean {
        val down = e.type == KeyEventType.KeyDown
        when (e.key) {
            Key.DirectionLeft, Key.MediaRewind -> if (down) { controls = true; scrub(false) } else repeats = 0
            Key.DirectionRight, Key.MediaFastForward -> if (down) { controls = true; scrub(true) } else repeats = 0
            Key.DirectionCenter, Key.Enter -> if (!down) { if (failed) model.retry() else { target?.let(::seek); target = null; engine.togglePlay(); controls = true } }
            else -> return false
        }
        return true
    }

    Box(
        Modifier.fillMaxSize().testTag("vodPlayer").onPreviewKeyEvent { activity++; vodKeys(model, engine, it, ::skip) }
            .then(if (tv) Modifier.focusRequester(base).onKeyEvent { e ->
                if (e.key == Key.Back) { if (e.type == KeyEventType.KeyUp) { if (controls && !failed && !paused && !ended) controls = false else model.stop() }; return@onKeyEvent true }
                if (controls || ended) return@onKeyEvent false
                if (e.key == Key.DirectionUp || e.key == Key.DirectionDown || e.key == Key.Menu) { if (e.type == KeyEventType.KeyUp) controls = true; return@onKeyEvent true }
                timelineKey(e)
            }.focusable() else Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { at -> if (at.x < size.width / 3f) skip(-BACK_STEP) else if (at.x > size.width * 2 / 3f) skip(AHEAD_STEP) else engine.togglePlay() }) { controls = !controls } }),
    ) {
        if (failed || !ended) StreamStatus(model.problem, state, compact = false, text = ::vodFailureText, onRetry = model::retry)

        val shown = target ?: position
        if (!failed) AnimatedVisibility(controls && !ended, Modifier.align(Alignment.BottomCenter), fadeIn(), fadeOut()) {
            CompositionLocalProvider(LocalContentColor provides Kliq.colors.text) {
                Column(Modifier.fillMaxWidth().coversPicture(72.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6101216)))).safeDrawingPadding().padding(horizontal = if (tv) 48.dp else Space.l).padding(top = 72.dp, bottom = if (tv) 28.dp else Space.s), Arrangement.spacedBy(if (tv) Space.m else Space.xs)) {
                    if (playing.episode != null) Text(playing.item.title, style = Kliq.type.label, color = Kliq.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (playing.episode == null) playing.item.title else listOfNotNull(shortEpisode(playing.episode.key), episodeTitle(playing.episode)).joinToString("  "), style = Kliq.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
                        Text(clockTime(shown), style = Kliq.type.time)
                        Timeline(shown, buffered, duration, Modifier.weight(1f).testTag("timeline").then(if (tv) Modifier.focusRequester(bar).onKeyEvent(::timelineKey) else Modifier), onDrag = { dragging = true; target = it }, onDrop = { dragging = false; target?.let(::seek); target = null }, onSet = ::seek)
                        Text(if (duration > 0) clockTime(duration) else "", style = Kliq.type.time, color = Kliq.colors.muted)
                    }
                    Row(Modifier.fillMaxWidth().focusGroup(), Arrangement.spacedBy(if (tv) Space.s else 2.dp), Alignment.CenterVertically) {
                        if (tv) {
                            KIconButton(if (paused) KIcons.Play else KIcons.Pause, if (paused) tr("Play") else tr("Pause"), engine::togglePlay)
                            KIconButton(KIcons.Rewind, tr("Back 10 seconds"), { skip(-BACK_STEP) }); KIconButton(KIcons.Forward, tr("Forward 30 seconds"), { skip(AHEAD_STEP) })
                        }
                        KIconButton(KIcons.Restart, tr("Start over"), { activity++; seek(0) })
                        if (playing.next != null) KIconButton(KIcons.Next, tr("Next episode"), model::next)
                        Spacer(Modifier.weight(1f))
                        if (state.audio.size > 1) KIconButton(KIcons.Audio, tr("Audio track"), { panel = PlayerPanel.AUDIO })
                        if (state.subtitles.isNotEmpty()) KIconButton(KIcons.Captions, tr("Subtitles"), { panel = PlayerPanel.SUBTITLES }, selected = state.subtitlesOn)
                        KIconButton(KIcons.Aspect, tr("Picture size"), { panel = PlayerPanel.ASPECT })
                        KIconButton(KIcons.Info, tr("Playback information"), { panel = PlayerPanel.INFO })
                        if (onPip != null) KIconButton(KIcons.Pip, tr("Picture in picture"), onPip)
                    }
                }
            }
        }
        if (!tv && (controls || failed)) Box(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(Space.s)) { KIconButton(KIcons.Back, tr("Back"), model::stop) }
        if (!tv && !failed) AnimatedVisibility(controls && !ended && state.phase in setOf(PlayPhase.PLAYING, PlayPhase.PAUSED), Modifier.align(Alignment.Center), fadeIn(), fadeOut()) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
                KIconButton(KIcons.Rewind, tr("Back 10 seconds"), { skip(-BACK_STEP) }, size = 56.dp)
                KIconButton(if (paused) KIcons.Play else KIcons.Pause, if (paused) tr("Play") else tr("Pause"), { activity++; engine.togglePlay() }, Modifier.clip(Shapes.large).background(Color(0x66101216)), size = 72.dp)
                KIconButton(KIcons.Forward, tr("Forward 30 seconds"), { skip(AHEAD_STEP) }, size = 56.dp)
            }
        }
        if (ended && playing.next != null) UpNext(model, playing, Modifier.align(Alignment.BottomEnd))
    }
    panel?.let { PlayerPanelSheet(it, engine, settings, onSettings) { panel = null } }
}

/** Buttons on fuller remotes. They work whatever has focus. */
private fun vodKeys(model: VodModel, engine: PlaybackEngine, e: KeyEvent, skip: (Long) -> Unit): Boolean {
    val down = e.type == KeyEventType.KeyDown
    when (e.key) {
        Key.MediaPlayPause -> if (down) engine.togglePlay()
        Key.MediaPlay -> if (down && engine.state.value.phase == PlayPhase.PAUSED) engine.togglePlay()
        Key.MediaPause -> if (down) engine.pause()
        Key.MediaStop -> if (!down) model.stop()
        Key.MediaNext -> if (down) model.next()
        Key.MediaPrevious -> if (down) skip(-BACK_STEP)
        else -> return false
    }
    return true
}

@Composable
private fun UpNext(model: VodModel, playing: VodPlaying, modifier: Modifier) {
    val next = playing.next ?: return; var left by remember { mutableIntStateOf(NEXT_COUNTDOWN) }; val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() }; while (left > 0) { delay(1_000); left-- }; model.next() }
    Column(modifier.safeDrawingPadding().padding(if (Kliq.form.isTv) 48.dp else Space.l).widthIn(max = 420.dp).clip(Shapes.large).background(Kliq.colors.surface).padding(Space.xl).focusGroup(), Arrangement.spacedBy(Space.m)) {
        CompositionLocalProvider(LocalContentColor provides Kliq.colors.text) {
            Text(tr("Next episode in {0} s", left), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Kliq.type.label, color = Kliq.colors.muted)
            Text(listOfNotNull(shortEpisode(next.key), episodeTitle(next)).joinToString("  "), style = Kliq.type.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) { KButton(tr("Play now"), model::next, Modifier.focusRequester(focus), icon = KIcons.Play, primary = true); KButton(tr("Close"), model::stop) }
        }
    }
}

/** Played, buffered and total time. Drag it, or use Left and Right on a remote. */
@Composable
private fun Timeline(position: Long, buffered: Long, duration: Long, modifier: Modifier, onDrag: (Long) -> Unit, onDrop: () -> Unit, onSet: (Long) -> Unit) {
    var focused by remember { mutableStateOf(false) }; val c = Kliq.colors; val length = duration.coerceAtLeast(1).toFloat(); val total by rememberUpdatedState(duration); val tv = Kliq.form.isTv
    val drag by rememberUpdatedState(onDrag); val drop by rememberUpdatedState(onDrop); val name = tr("Position"); val said = tr("{0} of {1}", clockTime(position), clockTime(duration))
    Box(
        modifier.height(if (tv) 28.dp else 44.dp).semantics { contentDescription = name; stateDescription = said; progressBarRangeInfo = ProgressBarRangeInfo(position / length, 0f..1f); setProgress { onSet((it * total).toLong()); true } }
            .onFocusChanged { focused = it.isFocused }
            .then(if (tv) Modifier.focusable() else Modifier.pointerInput(Unit) { detectTapGestures { at -> if (total > 0) { drag((at.x / size.width * total).toLong().coerceIn(0, total)); drop() } } }
                .pointerInput(Unit) { detectHorizontalDragGestures({ at -> if (total > 0) drag((at.x / size.width * total).toLong().coerceIn(0, total)) }, { drop() }, { drop() }) { change, _ -> change.consume(); if (total > 0) drag((change.position.x / size.width * total).toLong().coerceIn(0, total)) } })
            .drawBehind {
                val h = (if (focused || !tv) 6.dp else 4.dp).toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2)
                drawRoundRect(Color(0x40FFFFFF), Offset(0f, y), Size(size.width, h), r)
                if (duration > 0) {
                    drawRoundRect(Color(0x55FFFFFF), Offset(0f, y), Size(size.width * (buffered / length).coerceIn(0f, 1f), h), r)
                    val x = size.width * (position / length).coerceIn(0f, 1f); drawRoundRect(c.accent, Offset(0f, y), Size(x, h), r)
                    val knob = (if (focused) 10.dp else 7.dp).toPx(); if (focused || !tv) drawCircle(if (focused) c.focus else c.accent, knob, Offset(x, size.height / 2))
                }
            },
    )
}
