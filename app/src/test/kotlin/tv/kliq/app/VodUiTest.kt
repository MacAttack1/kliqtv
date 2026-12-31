package tv.kliq.app

import android.view.KeyEvent.*
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.VodFilter
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.core.vod.VodKind

@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class VodTvTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TV, "tv-vod") }
    @After fun close() = rig.close()

    @Test fun `a movie by remote, from the rail to resuming`() {
        rig.seed(); rig.seedVod(); rig.settings { it.copy(countries = setOf("US")) }; rig.start(); rig.waitFor("Browse channels"); rig.press(KEYCODE_DPAD_LEFT); rig.shot("rail"); rig.press(KEYCODE_DPAD_DOWN, 2); rig.focused("Movies"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Newly added"); rig.waitFor("The Glass Harbour"); assertTrue("another country's shelf stays out", rig.app.vod.categories[VodKind.MOVIE]!!.none { "FR" in it.name }); rig.shot("movies")
        rig.focused("The Glass Harbour"); rig.press(KEYCODE_DPAD_DOWN); rig.focused("The Glass Harbour"); rig.shot("movies-focus"); rig.press(KEYCODE_DPAD_UP); rig.shot("movies-up"); rig.press(KEYCODE_DPAD_RIGHT); rig.focused("Night Train North"); rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("A mapmaker", exact = false); rig.focused("Play"); rig.shot("movie")
        rig.press(KEYCODE_DPAD_CENTER); rig.until("the film plays") { rig.app.vod.playing?.item?.title == "Night Train North" }; assertTrue(rig.app.fullscreen); rig.waitFor("Position"); rig.shot("player")
        val id = rig.app.vod.playing!!.item.id; runBlocking { rig.graph.vod.saveProgress(id, "", 2_400_000, 6_480_000, null) }
        rig.app.run { rule.runOnUiThread { back() } }; rig.until("stopped") { rig.app.vod.playing == null }; rig.waitFor("Continue"); assertEquals(Page.Title(id), rig.app.pages.last()); rig.shot("movie-resume"); rig.focused("Continue")
        rig.press(KEYCODE_BACK); rig.focused("Night Train North"); rig.waitFor("Continue watching"); rig.shot("movies-watching")
        rig.go(Tab.HOME); rig.waitFor("Continue movies and series"); rig.shot("home")
    }

    @Test fun `a series, its seasons and episodes`() {
        rig.seed(20); rig.seedVod(); rig.start(); rig.go(Tab.SERIES); rig.waitFor("House on Mill Lane"); rig.shot("series"); rig.press(KEYCODE_DPAD_DOWN); rig.focused("House on Mill Lane"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Season 2"); rig.waitFor("Three families", exact = false); rig.shot("series-page"); rig.press(KEYCODE_DPAD_DOWN); rig.focused("Season"); rig.press(KEYCODE_DPAD_DOWN); rig.focused("Season 1, episode"); rig.shot("episodes"); rig.press(KEYCODE_DPAD_CENTER)
        rig.until("an episode plays") { rig.app.vod.playing?.episode != null }; val first = rig.app.vod.playing!!; assertNotNull(first.next); rule.runOnUiThread { rig.app.vod.next() }; rig.until("the next one") { rig.app.vod.playing?.episode?.key == first.next!!.key }; rig.waitFor(first.item.title); rig.shot("episode-player")
        rule.runOnUiThread { rig.app.back() }; rig.until("back on its page") { rig.app.vod.playing == null && rig.app.pages.isNotEmpty() }; rig.anythingFocused("series page")
        rig.press(KEYCODE_BACK); rig.until("closed") { rig.app.pages.isEmpty() }; rig.focused("House on Mill Lane")
    }

    @Test fun `the wall of posters sorts and scrolls, and hold OK adds a favorite`() {
        rig.seed(20); rig.seedVod(); rig.start(); rig.go(Tab.MOVIES); rig.waitFor("Newly added"); rule.runOnUiThread { rig.app.push(Page.Titles(VodKind.MOVIE, null, "All movies")) }; rig.waitFor("96 movies"); rig.shot("wall"); rig.press(KEYCODE_DPAD_RIGHT); rig.focused("A to Z"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("A Quiet Orbit"); rig.press(KEYCODE_DPAD_DOWN); rig.press(KEYCODE_DPAD_DOWN, 4); rig.anythingFocused("the wall"); rig.shot("wall-scrolled"); rig.press(KEYCODE_DPAD_CENTER, hold = true); assertTrue("holding opens the menu, not the film", rig.app.vod.playing == null); rig.waitFor("Add to favorites"); rig.shot("title-actions"); rig.press(KEYCODE_DPAD_DOWN, 2); rig.press(KEYCODE_DPAD_CENTER)
        rig.until("favorite saved") { runBlocking { rig.graph.vod.ids(VodKind.MOVIE, VodFilter.Favorites).size == 1 } }; rig.go(Tab.FAVORITES); rig.waitFor("Movies"); rig.shot("favorites")
        rig.go(Tab.SEARCH); rig.type("query", "bridge"); rig.waitFor("Seven Bridges"); rig.waitFor("The Bridge Builders"); rig.shot("search")
    }

    @Test fun `each empty state says what is going on`() {
        rig.seed(20); rig.start(); rig.go(Tab.MOVIES); rig.waitFor("Getting your movies", exact = false); rig.shot("loading")
        val id = runBlocking { rig.graph.db.playlists().all().single().id }; runBlocking { rig.graph.db.playlists().markVodFailed(id, 1, tv.kliq.app.data.net.Problem.SERVER.message, 0, 0) }; rig.waitFor("Your movies could not be loaded"); rig.focused("Try again"); rig.shot("failed")
        runBlocking { rig.graph.db.playlists().markVodSuccess(id, 2, 0, 0) }; rig.waitFor("No movies here"); rig.shot("none"); rig.focused("Open Live TV")
    }
}

@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class VodPhoneTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.PHONE, "phone-vod") }
    @After fun close() = rig.close()
    private fun tap(text: String) { rig.waitFor(text); val byText = rule.onAllNodesWithText(text); (if (byText.fetchSemanticsNodes().isNotEmpty()) byText else rule.onAllNodes(hasContentDescription(text))).onFirst().performClick(); rule.waitForIdle() }

    @Test fun `movies and series by touch`() {
        rig.seed(); rig.seedVod(); rig.start(); rig.waitFor("Browse channels"); rig.shot("home"); rule.onAllNodesWithText("Movies").onLast().performClick(); rule.waitForIdle(); assertEquals(Tab.MOVIES, rig.app.tab); rig.waitFor("The Glass Harbour"); rig.shot("movies"); tap("The Glass Harbour"); rig.waitFor("A mapmaker", exact = false); rig.shot("movie")
        tap("Play"); rig.until("plays") { rig.app.vod.playing != null }; rig.waitFor("Position"); rig.shot("player"); rig.back(); rig.until("stopped") { rig.app.vod.playing == null }; assertTrue(rig.app.pages.isNotEmpty())
        rig.back(); tap("Categories"); rig.waitFor("Adventure"); rig.shot("categories"); rig.back()
        tap("Series"); rig.waitFor("House on Mill Lane"); tap("House on Mill Lane"); rig.waitFor("Season 2"); tap("Season 2"); rig.shot("series-page"); rig.back(); tap("Home"); tap("Settings"); assertEquals(Tab.SETTINGS, rig.app.tab)
    }

    @Test fun `channels of other countries stay out until asked for`() {
        rig.seedVod(); rig.settings { it.copy(countries = setOf("US")) }; rig.start(); rig.go(Tab.LIVE); rig.waitFor("Beacon News", exact = false); assertEquals(1, rig.app.live.ids.size); rig.shot("live-us")
        rig.go(Tab.SETTINGS); rig.waitFor("1 channel left out now"); rig.shot("settings"); tap("Show other countries"); rig.until("all channels") { rig.app.live.ids.size == 2 }
        rig.settings { it.copy(countries = setOf("JP"), showOtherCountries = false) }; rig.go(Tab.LIVE); rig.waitFor("No channels from your countries"); rig.shot("live-none")
    }
}

@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w1280dp-h800dp-land-hdpi")
class VodTabletTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TABLET, "tablet-vod") }
    @After fun close() = rig.close()

    @Test fun `movies, a series and the player`() {
        rig.seed(20); rig.seedVod(); rig.start(); rig.go(Tab.MOVIES); rig.waitFor("The Glass Harbour"); rig.shot("movies"); val show = runBlocking { rig.graph.vod.ids(VodKind.SERIES, VodFilter.All).first() }
        rule.runOnUiThread { rig.app.push(Page.Title(show)) }; rig.waitFor("Season 2"); rig.shot("series-page"); rule.runOnUiThread { rig.app.vod.play(show) }; rig.until("plays") { rig.app.vod.playing != null }; rig.waitFor("Position"); rig.shot("player")
    }
}
