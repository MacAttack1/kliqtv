package tv.kliq.app

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent.*
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.kliq.app.data.PlayableStream
import tv.kliq.app.data.Settings
import tv.kliq.app.data.net.Http
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.playback.PlaybackEngine
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.live.keepSubtitlesOnScreen
import tv.kliq.app.ui.theme.FormFactor

/** Plays real streams through the app's own player and reads what it puts on the screen. Made by tools/build_caption_samples.py. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class CaptionsTest {
    private val rig = DataRig(System.currentTimeMillis()); private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine = PlaybackEngine(ApplicationProvider.getApplicationContext(), Http.client(), scope) { _, _ -> }
    private val on = Settings(subtitlesOn = true)
    @After fun close() { engine.stop(); scope.cancel(); rig.close() }

    private fun serve(vararg names: String) = names.forEach { n -> val bytes = javaClass.getResource("/captions/$n")!!.readBytes(); rig.routes["/$n"] = { MockResponse.Builder().body(Buffer().write(bytes)).build() } }
    private fun live(name: String, id: Long = 1) = PlayableStream(id, "Test", rig.url("/$name"), null, null, null)
    private fun film(name: String, id: Long = 1) = live(name, id).copy(onDemand = true)
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!done()) { if (System.nanoTime() > end) throw AssertionError("$what never happened. ${engine.state.value}, shown: ${shown()}"); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(4) }
    }
    private fun pass(ms: Long) { val end = SystemClock.elapsedRealtime() + ms; until("time") { SystemClock.elapsedRealtime() >= end } }
    private fun shown() = engine.player.value?.currentCues?.cues.orEmpty().joinToString(" ") { it.text?.toString().orEmpty().trim() }
    private fun shows(text: String) = until("\"$text\"") { text in shown() }
    private fun tracks() = engine.state.value.subtitles
    private fun play(stream: PlayableStream, settings: Settings = on, subtitle: String? = null) { engine.applySettings(settings); engine.play(stream, null, subtitle); until("tracks") { tracks().isNotEmpty() } }

    @Test fun `closed captions inside a live channel, declared nowhere`() { serve("cc.ts"); play(live("cc.ts")); shows("HELLO FROM CAPTIONS"); shows("SECOND CAPTION HERE") }

    @Test fun `closed captions inside an HLS channel`() { serve("cc.m3u8", "cc0.ts", "cc1.ts", "cc2.ts"); play(live("cc.m3u8")); shows("CAPTION") }

    @Test fun `captions stay off until asked for, and turn on and off while watching`() {
        serve("cc.ts"); play(live("cc.ts"), Settings()); assertFalse(engine.state.value.subtitlesOn); pass(1_000); assertEquals("", shown())
        engine.selectSubtitle(tracks().single().id); shows("CAPTION"); engine.selectSubtitle(null); until("gone") { shown().isEmpty() }
    }

    private val hls = arrayOf("subs.m3u8", "cc.m3u8", "cc0.ts", "cc1.ts", "cc2.ts", "en.m3u8", "es.m3u8", "en.vtt", "es.vtt")

    @Test fun `subtitle files beside an HLS channel, in the preferred language`() { serve(*hls); play(live("subs.m3u8"), on.copy(subtitleLanguage = "es")); shows("LINEA ESPANOLA") }

    @Test fun `subtitles inside an MKV and an MP4 movie, and the next one starts in the language picked`() {
        serve("movie.mkv", "movie.mp4"); play(film("movie.mkv"), on.copy(subtitleLanguage = "es")); shows("LINEA ESPANOLA"); assertEquals(listOf("English", "Spanish"), tracks().map { it.label })
        engine.selectSubtitle(tracks().first { it.language == "en" }.id); shows("ENGLISH LINE")
        play(film("movie.mp4", 2), on.copy(subtitleLanguage = "es")); shows("ENGLISH LINE"); assertEquals(2, tracks().size); engine.selectSubtitle(null); until("gone") { shown().isEmpty() }
        engine.play(film("movie.mkv", 3)); until("tracks") { tracks().isNotEmpty() && engine.state.value.channelId == 3L }; pass(500); assertEquals("off stays off", "", shown())
    }

    @Test fun `subtitles stay on the screen when the picture is zoomed, and above the controls`() {
        val view = PlayerView(ApplicationProvider.getApplicationContext()); view.measure(android.view.View.MeasureSpec.makeMeasureSpec(1600, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(900, android.view.View.MeasureSpec.EXACTLY)); view.layout(0, 0, 1600, 900)
        val text = view.subtitleView!!; val picture = text.parent
        view.keepSubtitlesOnScreen(true, 0); assertTrue(text.parent === view.overlayFrameLayout); view.keepSubtitlesOnScreen(false, 0); assertTrue(text.parent === picture)
        view.keepSubtitlesOnScreen(false, 240); assertEquals(240, text.paddingBottom); view.keepSubtitlesOnScreen(false, 0); assertEquals(0, text.paddingBottom)
    }

    @Test fun `closed captions are called that`() { serve("cc.ts"); play(live("cc.ts")); assertEquals("Closed captions", tracks().single().label); assertTrue(tracks().single().closedCaptions) }

    @Test fun `without a preferred language the device's own is used`() { serve("movie.mkv"); play(film("movie.mkv")); shows("ENGLISH LINE") }

    @Test fun `a channel's own language wins, survives other settings and does not follow to the next channel`() {
        serve("movie.mkv"); play(live("movie.mkv"), on.copy(subtitleLanguage = "en"), "es"); shows("LINEA ESPANOLA")
        engine.applySettings(on.copy(subtitleLanguage = "en", lastChannel = 1)); pass(500); shows("LINEA ESPANOLA"); assertFalse("ENGLISH" in shown())
        play(live("movie.mkv", 2), on); shows("ENGLISH LINE")
    }

    @Test fun `a choice made while watching survives other settings`() {
        serve("movie.mkv"); play(film("movie.mkv")); shows("ENGLISH LINE"); engine.selectSubtitle(tracks().first { it.language == "es" }.id); shows("LINEA ESPANOLA")
        engine.applySettings(on.copy(guideHours = 12)); pass(500); shows("LINEA ESPANOLA")
    }

    @Test fun `the switch in Settings works at once`() {
        serve("movie.mkv"); play(film("movie.mkv"), Settings()); pass(300); assertEquals("", shown()); engine.applySettings(on); shows("ENGLISH LINE"); assertTrue(engine.state.value.subtitlesOn); engine.applySettings(Settings()); until("gone") { shown().isEmpty() }
    }
}

/** The same from the sofa: a remote, the captions button and the text on the picture. */
@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CaptionsTvTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TV, "tv-captions") }
    @After fun close() = rig.close()
    private fun shown() = rig.graph.player.player.value?.currentCues?.cues.orEmpty().joinToString(" ") { it.text?.toString().orEmpty().trim() }
    private fun serve(path: String, name: String) { val bytes = javaClass.getResource("/captions/$name")!!.readBytes(); rig.web.routes[path] = { MockResponse.Builder().body(Buffer().write(bytes)).build() } }

    @Test fun `closed captions by remote, on the next channel too`() {
        rig.seed(20); serve("/live/0.ts", "cc.ts"); serve("/live/1.ts", "cc.ts"); rig.start(); rig.go(Tab.LIVE); rig.waitFor("North News")
        rig.press(KEYCODE_DPAD_CENTER); rig.until("the button can appear") { rig.graph.player.state.value.subtitles.isNotEmpty() }; rig.press(KEYCODE_DPAD_CENTER); rig.until("full screen") { rig.app.live.fullscreen }
        rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("Subtitles"); rig.shot("controls"); rig.press(KEYCODE_DPAD_RIGHT, 5); rig.focused("Subtitles"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Closed captions"); rig.shot("choices"); rig.press(KEYCODE_DPAD_DOWN); rig.focused("Closed captions"); rig.press(KEYCODE_DPAD_CENTER); rig.until("captions") { "CAPTION" in shown() }; rig.shot("on-controls"); rig.press(KEYCODE_BACK); rig.until("controls gone") { rule.onAllNodesWithText("Second Floor").fetchSemanticsNodes().isEmpty() }; rig.until("captions") { "CAPTION" in shown() }; rig.shot("on")
        rule.runOnUiThread { rig.app.change { it.copy(aspect = tv.kliq.app.data.AspectMode.ZOOM) } }; rig.until("captions") { "CAPTION" in shown() }; rig.shot("zoomed")
        rule.runOnUiThread { rig.app.live.zap(1) }; rig.until("the next channel") { rig.graph.player.state.value.run { channelId == rig.app.live.playing?.id && phase == PlayPhase.PLAYING } && rig.app.live.playing?.name == "North News" && "CAPTION" in shown() }
    }
}
