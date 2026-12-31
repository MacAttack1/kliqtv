package tv.kliq.app

import android.view.KeyEvent.*
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.db.PlaylistType
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.core.category.Category

/** Every television screen opens, takes focus, and can be left with Back. */
@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class TvPagesTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TV, "tv") }
    @After fun close() = rig.close()

    @Test fun `setup by remote`() {
        rig.start(onboarded = false); rig.waitFor("Get started"); rig.shot("setup-1-welcome"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Which countries do you watch?"); rig.shot("setup-2-countries"); rig.focused("Continue with 1"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Add your playlist"); rig.shot("setup-3-playlist"); rig.focused("M3U address"); rig.press(KEYCODE_BACK); rig.waitFor("Which countries do you watch?")
        rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("Add your playlist"); rig.focused("M3U address"); rig.press(KEYCODE_DPAD_LEFT); rig.focused("Skip for now"); rig.press(KEYCODE_DPAD_CENTER)
        rig.waitFor("Add a TV guide"); rig.waitFor("Use ", exact = false); rig.shot("setup-4-guide"); rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("You are all set"); rig.shot("setup-5-done")
        rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("Add a playlist to start watching"); rig.shot("home-empty"); rig.focused("Add playlist")
    }

    @Test fun `category panel narrows the list and gives focus back`() {
        rig.seed(); rig.start(); rig.go(Tab.LIVE); rig.waitFor("North News"); rig.press(KEYCODE_DPAD_LEFT); rig.waitFor("Show"); rig.shot("filters")
        rig.press(KEYCODE_DPAD_DOWN, 3); rig.press(KEYCODE_DPAD_CENTER); rig.until("a category is on") { rig.app.live.filter == ChannelFilter.Standard(Category.SPORTS) }
        rig.until("only sport") { rig.app.live.ids.size == 8 }; rig.waitFor("Harbour Sport"); rig.press(KEYCODE_DPAD_DOWN); assertEquals("the list has focus again", 1, rig.app.live.cursor)
        rig.press(KEYCODE_DPAD_LEFT); rig.waitFor("Show"); rig.press(KEYCODE_DPAD_LEFT); rig.focused("Live TV"); rig.press(KEYCODE_DPAD_DOWN, 3); rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("No favorites yet")
    }

    @Test fun `hold OK for actions, favorite, hide and edit`() {
        rig.seed(); rig.start(); rig.go(Tab.LIVE); rig.waitFor("North News"); rig.press(KEYCODE_DPAD_CENTER, hold = true); rig.waitFor("Add to favorites"); rig.shot("actions")
        rig.press(KEYCODE_DPAD_DOWN); rig.press(KEYCODE_DPAD_CENTER); rig.until("favorite saved") { rig.app.live.row(0)?.channel?.favorite == true }
        rig.press(KEYCODE_MENU); rig.waitFor("Edit channel"); rig.press(KEYCODE_DPAD_DOWN, 2); rig.press(KEYCODE_DPAD_CENTER); rig.waitFor("TV guide match"); rig.shot("edit-channel"); rig.press(KEYCODE_BACK)
        rig.press(KEYCODE_MENU); rig.waitFor("Hide channel"); rig.press(KEYCODE_DPAD_DOWN, 4); rig.press(KEYCODE_DPAD_CENTER); rig.until("hidden") { rig.app.live.ids.size == 59 }
    }

    @Test fun `an update is offered once and never over full-screen video`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); val updater = rig.graph.updater; val found = tv.kliq.app.update.UpdateState.Available(tv.kliq.app.update.AvailableUpdate("9.0.0", "", "", "x", 1))
        rig.go(Tab.LIVE); rig.waitFor("North News"); rig.press(KEYCODE_DPAD_CENTER); rig.until("playing") { rig.app.live.playing != null }; rig.press(KEYCODE_DPAD_CENTER); rig.until("full screen") { rig.app.live.fullscreen }; updater.state.value = found; rule.waitForIdle(); rule.onNodeWithText("KLIQ TV 9.0.0 is ready").assertDoesNotExist()
        rig.press(KEYCODE_BACK); rig.waitFor("KLIQ TV 9.0.0 is ready"); rig.shot("update"); rig.press(KEYCODE_BACK); rule.waitForIdle(); rule.onNodeWithText("KLIQ TV 9.0.0 is ready").assertDoesNotExist(); assertEquals(null, updater.installed)
        rule.runOnUiThread { rig.app.updateLater = null }; rig.waitFor("Update now"); rig.press(KEYCODE_DPAD_RIGHT); rig.focused("Update now"); rig.press(KEYCODE_DPAD_CENTER); rig.until("installing") { updater.installed == "9.0.0" }; assertEquals(Page.About, rig.app.pages.last())
    }

    @Test fun `rows asked for just before a refresh still arrive`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); val live = rig.app.live; val list = rig.app.live.ids.lastIndex
        // One request each, then only waiting: a screen that has been drawn does not ask again either.
        rule.runOnUiThread { assertEquals(null, live.row(list)); live.onSettings(tv.kliq.app.data.Settings(guideHours = 12)) }
        val until = System.currentTimeMillis() + 1_500; rig.until("time to load") { System.currentTimeMillis() > until }
        rule.runOnUiThread { assertTrue("the row is there", live.row(list) != null) }
    }

    @Test fun `long German texts fit on a TV`() {
        rig.seed(); rig.settings { it.copy(language = "de") }; rig.start(); rig.waitFor("Läuft jetzt"); rig.shot("de-home"); rig.go(Tab.LIVE); rig.waitFor("North News"); rig.shot("de-live"); rig.press(KEYCODE_DPAD_LEFT); rig.waitFor("Anzeigen"); rig.shot("de-filters"); rig.press(KEYCODE_BACK)
        listOf(Page.GuideSources to "Guides jetzt aktualisieren", Page.PlaylistForm(null) to "Playlist-Adresse").forEach { (page, text) -> rule.runOnUiThread { rig.app.push(page) }; rig.waitFor(text); rig.shot("de-${page.toString().substringBefore('(').lowercase()}"); rig.press(KEYCODE_BACK); rig.until("closed") { rig.app.pages.isEmpty() } }
    }

    @Test fun `every settings page opens and closes`() {
        rig.seed(); rig.start(); rig.go(Tab.SETTINGS); rig.waitFor("Playlists"); rig.shot("settings"); rig.focused("Playlists")
        val id = runBlocking { rig.graph.db.playlists().all().first().id }; val channel = rig.app.live.ids[0]
        listOf(Page.Playlists to "Add playlist", Page.PlaylistDetail(id) to "Refresh now", Page.PlaylistForm(null) to "Playlist address", Page.GuideSources to "Update guides now", Page.Countries to "Select all", Page.Playback to "Picture size",
            Page.Appearance to "Theme", Page.HomeLayout to "Rows with nothing in them stay out of the way by themselves.", Page.HiddenChannels to "No channels are hidden", Page.Groups to "New group", Page.About to "Privacy policy", Page.GuideMatch(channel) to "Linked automatically")
            .forEach { (page, text) -> rule.runOnUiThread { rig.app.push(page) }; rig.waitFor(text); rig.anythingFocused(page.toString()); rig.shot("page-${page.toString().substringBefore('(').lowercase()}"); rig.press(KEYCODE_BACK); rig.until("$page closed") { rig.app.pages.isEmpty() } }
        rig.focused("Playlists")
    }

    @Test fun `home fills with favorites and history, and Back returns to it`() {
        rig.seed(); runBlocking { rig.graph.channels.run { val ids = ids(ChannelFilter.All); setFavorite(ids[4], true); setFavorite(ids[9], true); setFavorite(ids[18], true); listOf(12, 7, 2).forEach { recordWatch(ids[it], 60); Thread.sleep(5) } } }
        rig.start(); rig.waitFor("Recently watched"); rig.shot("home"); rig.go(Tab.FAVORITES); rig.waitFor("Change order"); rig.shot("favorites"); rig.press(KEYCODE_BACK); rig.until("home") { rig.app.tab == Tab.HOME }; rig.focused("Continue watching")
        rig.press(KEYCODE_DPAD_CENTER); rig.until("continues the last channel, full screen") { rig.app.live.fullscreen && rig.app.live.playing != null }; rig.press(KEYCODE_BACK); assertTrue(!rig.app.live.fullscreen && rig.app.tab == Tab.LIVE)
    }

    @Test fun `search finds channels, programmes and categories`() {
        rig.seed(); rig.start(); rig.go(Tab.SEARCH); rig.waitFor("Search channels, movies and series"); rig.shot("search-empty"); rig.type("query", "sport"); rig.waitFor("Channels"); rig.waitFor("Categories"); rig.shot("search")
        rig.press(KEYCODE_DPAD_DOWN); rig.press(KEYCODE_DPAD_CENTER); rig.until("result plays") { rig.app.live.playing?.name?.contains("Sport") == true }
    }
}
