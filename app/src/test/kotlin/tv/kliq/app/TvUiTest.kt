package tv.kliq.app

import android.view.KeyEvent.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.ui.Tab
import tv.kliq.app.ui.theme.FormFactor

/** The television interface, used only through remote-control keys. */
@RunWith(AndroidJUnit4::class)
@Config(application = UiTestApplication::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class TvUiTest {
    @get:Rule val rule = createComposeRule()
    private val rig by lazy { UiRig(rule, FormFactor.TV, "tv") }
    @After fun close() = rig.close()

    @Test fun `home, live list, guide and full screen by remote`() {
        rig.seed(); rig.start(); rig.waitFor("Browse channels"); rig.shot("home-first")
        rig.press(KEYCODE_DPAD_LEFT); rig.shot("rail"); rig.press(KEYCODE_DPAD_DOWN); rig.press(KEYCODE_DPAD_CENTER)
        rig.until("Live TV open") { rig.app.tab == Tab.LIVE }; rig.waitFor("North News"); rig.shot("live-list")
        rig.press(KEYCODE_DPAD_DOWN); rig.press(KEYCODE_DPAD_DOWN); assertEquals(2, rig.app.live.cursor)
        rig.press(KEYCODE_DPAD_CENTER); rig.until("playing") { rig.app.live.playing?.name == "North Sport" }; assertFalse(rig.app.live.fullscreen); rig.shot("live-playing")
        rig.press(KEYCODE_DPAD_CENTER); assertTrue(rig.app.live.fullscreen); rig.shot("full"); rig.press(KEYCODE_DPAD_CENTER); rig.shot("full-controls")
        rig.press(KEYCODE_BACK); rig.press(KEYCODE_BACK);rig.until("left full screen") { !rig.app.live.fullscreen }; assertEquals("back at the same channel", 2, rig.app.live.cursor); assertEquals("North Sport", rig.app.live.playing?.name)
        rig.press(KEYCODE_GUIDE); assertEquals(LiveLayout.GUIDE, rig.app.live.layout); rig.waitFor("Live Football: City v Rovers", exact = false); rig.shot("guide")
        assertEquals("the guide opens on the same channel", 2, rig.app.live.cursor); assertEquals("and playback carries on", "North Sport", rig.app.live.playing?.name)
        rig.press(KEYCODE_DPAD_RIGHT); rig.press(KEYCODE_DPAD_RIGHT); rig.press(KEYCODE_DPAD_CENTER); rig.shot("guide-details")
    }
}
