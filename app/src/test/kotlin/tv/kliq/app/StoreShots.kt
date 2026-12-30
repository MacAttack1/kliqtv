package tv.kliq.app

import android.graphics.BitmapFactory
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor

/** Phone and tablet pictures for the store listing. Runs only with KLIQ_STORE_MEDIA set. See docs/RELEASE.md. */
@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class)
class StoreShots {
    @get:Rule val rule = createComposeRule()
    private val media = System.getenv("KLIQ_STORE_MEDIA")?.let(::File)
    private lateinit var rig: UiRig

    @OptIn(DelicateCoilApi::class) @Before fun logos() {
        assumeTrue(media != null)
        val pictures = Interceptor { chain -> val n = "logo-" + chain.request.data.toString().substringAfterLast('/'); SuccessResult(BitmapFactory.decodeFile(File(media, n).path)!!.asImage(), chain.request, DataSource.MEMORY) }
        SingletonImageLoader.setUnsafe { ImageLoader.Builder(it).components { add(pictures) }.interceptorCoroutineContext(Dispatchers.Main.immediate).build() }
    }
    @After fun close() { if (::rig.isInitialized) rig.close() }

    private fun open(form: FormFactor, name: String) {
        rig = UiRig(rule, form, "store-$name")
        rig.web.serve("/list", Regex("tvg-chno=\"(\\d+)\"").replace(Demo.playlist(120, rig.web.url("/guide"), rig.web.url(""))) { "${it.value} tvg-logo=\"${rig.web.url("/logo/")}${it.groupValues[1].toInt() % 48}.png\"" }); rig.web.serve("/guide", Demo.guide(120), gzip = true)
        runBlocking {
            rig.graph.playlists.add(PlaylistInput.Url("Home", rig.web.url("/list"))); rig.graph.epg.enabledSources().forEach { rig.graph.epg.refresh(it.id) }
            val ids = rig.graph.channels.ids(ChannelFilter.All); listOf(5, 11, 1, 20, 34).forEach { rig.graph.channels.setFavorite(ids[it], true) }; listOf(18, 9, 32, 27, 3).forEach { rig.graph.channels.recordWatch(ids[it], 600); Thread.sleep(3) }
        }
        rig.settings { it.copy(countries = setOf("US", "GB", "CA")) }; rig.start(); rig.waitFor("On now")
    }
    private fun go(tab: Tab) { rule.runOnUiThread { rig.app.open(tab) }; rule.waitForIdle() }
    /** Logos arrive on the main looper, a little after the rows that hold them. */
    private fun UiRig.pose(name: String) { repeat(8) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); Thread.sleep(40); rule.waitForIdle() }; shot(name) }
    private fun shots() {
        rig.pose("1-home"); go(Tab.LIVE); rig.waitFor("North News"); rig.pose("2-live")
        rule.runOnUiThread { rig.app.live.switchLayout(LiveLayout.GUIDE) }; rig.waitFor("North News"); rig.pose("3-guide"); go(Tab.FAVORITES); rig.waitFor("Change order"); rig.pose("4-favorites")
        go(Tab.SEARCH); rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("night"); rig.waitFor("Night Train North", exact = false); rig.pose("5-search"); rule.runOnUiThread { rig.app.push(Page.Countries) }; rig.waitFor("Search countries", exact = false); rig.pose("6-countries")
    }
    @Test @Config(qualifiers = "w411dp-h731dp-port-420dpi") fun phone() { open(FormFactor.PHONE, "phone"); shots() }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") fun tablet() { open(FormFactor.TABLET, "tablet"); shots() }
}
