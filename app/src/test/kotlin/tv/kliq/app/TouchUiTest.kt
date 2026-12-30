package tv.kliq.app

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.Accent
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.data.ThemeMode
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.core.entitlement.Entitlement
import tv.kliq.core.entitlement.Plan

@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class PhoneUiTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.PHONE, "phone") }
    @After fun close() = rig.close()
    private fun tap(text: String) { rig.waitFor(text); val byText = rule.onAllNodesWithText(text); if (byText.fetchSemanticsNodes().isNotEmpty()) byText.onFirst().performClick() else rule.onAllNodes(hasContentDescription(text)).onFirst().performClick(); rule.waitForIdle() }

    private fun tapPart(text: String) { rig.waitFor(text, exact = false); rule.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).onFirst().performClick(); rule.waitForIdle() }

    @Test fun `setup with a wrong and then a right address`() {
        rig.web.serve("/list", Demo.playlist(40, rig.web.url("/guide"), rig.web.url(""))); rig.web.serve("/guide", Demo.guide(40), gzip = true); rig.web.serve("/page", "<html>Not here</html>")
        rig.start(onboarded = false); rig.waitFor("Get started"); rig.shot("setup-1-welcome"); tap("Get started"); rig.shot("setup-2-countries"); tapPart("United Kingdom"); tap("Continue with 2")
        rig.waitFor("Add your playlist"); rig.shot("setup-3-playlist")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(rig.web.url("/page")); tap("Add playlist"); rig.waitFor("did not return a playlist", exact = false); rig.shot("setup-3-error")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(rig.web.url("/list")); rule.onAllNodesWithText("Add playlist").onFirst().performClick(); rig.waitFor("Your playlist is ready"); tap("Continue")
        rig.waitFor("Comes with your playlist and is already on"); rig.shot("setup-4-guide"); tap("Skip for now"); rig.waitFor("You are all set"); rig.shot("setup-5-done"); tap("Go to Home"); rig.waitFor("Browse"); assertEquals(setOf("US", "GB"), rig.app.settings.value!!.countries)
    }

    @Test fun `browse, play, guide, details and mini player`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); rig.shot("home"); tap("Live TV"); rig.waitFor("North News"); rig.shot("live-list")
        tap("North Sport"); rig.until("playing") { rig.app.live.playing?.name == "North Sport" }; assertTrue(!rig.app.live.fullscreen); rig.shot("live-playing")
        tap("Guide"); assertEquals(LiveLayout.GUIDE, rig.app.live.layout); rig.waitFor("The Cartographer", exact = false); rig.shot("guide"); tapPart("The Cartographer"); rig.waitFor("Watch North Cinema"); rig.shot("guide-details")
        rig.back(); tap("Settings"); rig.waitFor("Playlists"); assertEquals("keeps playing while using settings", "North Sport", rig.app.live.playing?.name); rig.shot("mini-player")
        tap("Stop"); assertEquals(null, rig.app.live.playing)
    }

    @Test fun `light theme and another accent`() { rig.seed(); rig.settings { it.copy(theme = ThemeMode.LIGHT, accent = Accent.TIDE) }; rig.start(); rig.waitFor("On now"); rig.shot("light-home"); tap("Live TV"); rig.waitFor("North News"); rig.shot("light-live"); tap("Settings"); rig.shot("light-settings") }

    @Test fun `premium shows prices, buys, unlocks and explains a failed payment`() {
        rig.seed(); rig.start(); rule.runOnUiThread { rig.app.push(Page.Premium) }; rig.waitFor("$2.99 a month"); rig.waitFor("$19.99 a year"); rig.waitFor("$49.99 once"); rig.waitFor("Free for 7 days", exact = false); rig.shot("premium")
        rig.graph.fake.owned = listOf(purchase()); rig.graph.fake.purchaseUpdates.tryEmit(Unit); rig.waitFor("Subscription active"); rig.shot("premium-active"); assertEquals(Int.MAX_VALUE, rig.graph.entitlements.limits.playlists)
        rig.graph.fake.owned = listOf(purchase(suspended = true)); rig.graph.fake.purchaseUpdates.tryEmit(Unit); rig.waitFor("Your last payment did not go through", exact = false); assertEquals(1, rig.graph.entitlements.limits.playlists)
        rig.graph.fake.owned = listOf(purchase(Plan.LIFETIME)); tap("Restore purchases"); rig.waitFor("Lifetime access"); rig.graph.fake.owned = null; runBlocking { rig.graph.entitlements.sync() }; assertEquals("offline keeps the last answer", Entitlement.Premium(Plan.LIFETIME, renews = false, offline = true), rig.graph.entitlements.entitlement.value)
        rig.graph.fake.owned = emptyList(); runBlocking { rig.graph.entitlements.sync() }; assertEquals("the store has the last word", Entitlement.Free, rig.graph.entitlements.entitlement.value)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi") fun `a phone on its side shows video beside the list`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); rig.shot("side-home"); tap("Live TV"); tap("North Sport"); rig.until("playing") { rig.app.live.playing != null }; rig.waitFor("North News"); rig.shot("side-live"); tap("Guide"); rig.waitFor("The Cartographer", exact = false); rig.shot("side-guide"); tap("Settings"); rig.shot("side-settings")
    }

    @Test fun `the language changes at once and fits`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); tap("Settings"); tapPart("Language"); rig.waitFor("Español"); tap("Español"); rig.waitFor("Ajustes"); rig.waitFor("Listas"); assertEquals("es", rig.app.settings.value?.language)
        rig.settings { it.copy(language = "de") }; rig.waitFor("Einstellungen"); rig.shot("de-settings"); rule.runOnUiThread { rig.app.open(tv.kliq.app.ui.Tab.HOME) }; rig.waitFor("Läuft jetzt"); rig.shot("de-home"); rule.runOnUiThread { rig.app.open(tv.kliq.app.ui.Tab.LIVE) }; rig.waitFor("North News"); rig.shot("de-live"); rule.runOnUiThread { rig.app.push(Page.Premium) }; rig.waitFor("$2.99 pro Monat"); rig.shot("de-premium")
        rig.settings { it.copy(language = null) }; rig.waitFor("What Premium adds")
    }

    @Test fun `the legal pages open`() {
        rig.seed(); rig.start(); tap("Settings"); rig.waitFor("Playlists"); rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText("About")); tapPart("About")
        listOf("Privacy policy" to "What stays on your device", "Terms of service" to "What KLIQ TV is", "Open-source licenses" to "Apache License 2.0").forEach { (row, heading) -> tap(row); rig.waitFor(heading); rig.shot("legal-" + row.substringBefore(' ').lowercase()); rig.back(); rig.waitFor("Privacy policy") }
    }

    @Test fun `a second playlist asks for premium on the free version`() { rig.seed(); rig.start(); rule.runOnUiThread { rig.app.push(Page.Playlists) }; tap("Add playlist"); rig.waitFor("What Premium adds"); assertEquals(Page.Premium, rig.app.pages.last()) }

    @Test fun `favorites can be reordered`() {
        rig.seed(); runBlocking { rig.graph.channels.run { val ids = ids(ChannelFilter.All); (0..2).forEach { setFavorite(ids[it], true) } } }; rig.start(); rule.runOnUiThread { rig.app.open(tv.kliq.app.ui.Tab.FAVORITES) }; tap("Change order"); rig.shot("order"); tap("Move North News up")
        rig.until("saved") { runBlocking { rig.graph.channels.rows(rig.graph.channels.ids(ChannelFilter.Favorites).asList()).map { it.name } } == listOf("North News", "North One", "North Sport") }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w1280dp-h800dp-land-hdpi")
class TabletUiTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TABLET, "tablet") }
    @After fun close() = rig.close()

    @Test fun `two panes while watching`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); rig.shot("home"); rig.go(Tab.LIVE); rig.waitFor("North News"); rule.onAllNodesWithText("North Sport").onFirst().performClick(); rig.until("playing") { rig.app.live.playing != null }; rig.shot("live")
        rule.onAllNodesWithText("Guide").onFirst().performClick(); rig.waitFor("Business Hour", exact = false); rig.shot("guide"); rig.go(Tab.SETTINGS); rig.shot("settings")
    }
}
