package tv.kliq.app.ui.live

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import tv.kliq.app.data.AspectMode
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.playback.PlaybackEngine

/** Where the picture belongs right now. Screens place a [VideoSlot], and the one player view moves there. */
@Stable
class VideoPlacement { var slot by mutableStateOf<IntRect?>(null); internal var owner: Any? = null }

val LocalVideoPlacement = compositionLocalOf<VideoPlacement> { error("No video placement") }

@Composable
fun VideoSlot(modifier: Modifier = Modifier) {
    val placement = LocalVideoPlacement.current; val me = remember { Any() }
    Box(modifier.background(Color.Black).onGloballyPositioned { placement.owner = me; placement.slot = it.boundsInRoot().roundToIntRect() })
    DisposableEffect(me) { onDispose { if (placement.owner === me) { placement.owner = null; placement.slot = null } } }
}

/**
 * The only video surface in the app, created once at the root. Going full screen changes its size
 * and nothing else, so the stream, decoder and picture carry straight on.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoHost(engine: PlaybackEngine, placement: VideoPlacement, fullscreen: Boolean, aspect: AspectMode, modifier: Modifier = Modifier, overlay: @Composable () -> Unit = {}) {
    val player by engine.player.collectAsState(); val state by engine.state.collectAsState()
    if (player == null) return
    val bounds = if (fullscreen) null else placement.slot
    if (!fullscreen && bounds == null) return
    Box(modifier.layout { measurable, constraints ->
        val w = bounds?.width ?: constraints.maxWidth; val h = bounds?.height ?: constraints.maxHeight
        val p = measurable.measure(Constraints.fixed(w.coerceAtLeast(1), h.coerceAtLeast(1)))
        layout(constraints.maxWidth, constraints.maxHeight) { p.place(bounds?.left ?: 0, bounds?.top ?: 0) }
    }.background(Color.Black)) {
        AndroidView(
            factory = { context -> PlayerView(context).apply { useController = false; isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS; setShutterBackgroundColor(android.graphics.Color.BLACK); setKeepContentOnPlayerReset(true) } },
            update = { view ->
                if (view.player !== player) view.player = player
                view.keepScreenOn = state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.LOADING || state.phase == PlayPhase.RECOVERING
                view.resizeMode = when (aspect) { AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT; AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL; AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM }
            },
            onRelease = { it.player = null }, modifier = Modifier.fillMaxSize(),
        )
        if (!fullscreen) overlay()
    }
}
