package tv.kliq.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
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
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.kliqColors

/** What TalkBack users and people with low vision or unsteady hands depend on. */
@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class AccessibilityTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.PHONE, "a11y") }
    @After fun close() = rig.close()

    private fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return maxOf(x, y) / minOf(x, y) }

    @Test fun `text stands out in every theme and accent`() {
        val problems = ArrayList<String>()
        for (dark in listOf(true, false)) for (accent in Accent.entries) {
            val c = kliqColors(dark, accent)
            fun check(what: String, text: Color, on: Color) { val r = contrast(text, on); if (r < 4.5f) problems += "$what, dark=$dark, $accent: %.2f".format(r) }
            for ((name, back) in listOf("background" to c.background, "surface" to c.surface, "raised" to c.raised)) { check("text on $name", c.text, back); check("muted on $name", c.muted, back) }
            check("accent on background", c.accentText, c.background); check("accent on surface", c.accentText, c.surface); check("text on accent", c.onAccent, c.accent)
            check("focused text", c.onFocus, c.focus); check("focused detail", c.onFocusMuted, c.focus); check("error", c.danger, c.background)
        }
        assertEquals("", problems.joinToString("\n"))
    }

    private fun words(n: SemanticsNode): Boolean = n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.isNotBlank() } == true || n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.isNotBlank() } == true || n.config.contains(SemanticsProperties.EditableText) || n.children.any(::words)

    @Test fun `everything that can be tapped is big enough and has a name`() {
        rig.seed(); rig.start(); rig.waitFor("On now"); val problems = LinkedHashSet<String>(); val density = rule.density.density
        fun check(screen: String) = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            val b = n.touchBoundsInRoot; val name = n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text ?: n.config.getOrNull(SemanticsActions.OnClick)?.label
            // Rows cut off by the edge of a list report only their visible part.
            val cut = b.bottom >= rule.onRootHeight() - 1 || b.top <= 1 || b.left <= 1 || b.right >= rule.onRootWidth() - 1 || n.boundsInRoot.height < n.size.height - 1 || n.boundsInRoot.width < n.size.width - 1
            if (!cut && (b.width / density < 47.5f || b.height / density < 47.5f)) problems += "$screen: $name is ${(b.width / density).toInt()} x ${(b.height / density).toInt()} dp"
            if (!words(n) && name == null) problems += "$screen: unnamed control at $b"
        }
        for (t in Tab.entries) { rule.runOnUiThread { rig.app.open(t) }; rule.waitForIdle(); check(t.name) }
        val id = runBlocking { rig.graph.db.playlists().all().first().id }; val channel = rig.app.live.ids[0]
        for (page in listOf(Page.Playlists, Page.PlaylistDetail(id), Page.PlaylistForm(null), Page.GuideSources, Page.Countries, Page.Playback, Page.Appearance, Page.HomeLayout, Page.FavoriteOrder, Page.Groups, Page.Premium, Page.About, Page.ChannelEditor(channel), Page.GuideMatch(channel))) {
            rule.runOnUiThread { rig.app.push(page) }; rule.waitForIdle(); check(page.toString()); rule.runOnUiThread { rig.app.pop() }; rule.waitForIdle()
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootHeight() = onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().first().size.height
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootWidth() = onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().first().size.width
}
