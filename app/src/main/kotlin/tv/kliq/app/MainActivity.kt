package tv.kliq.app

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tv.kliq.app.data.ThemeMode
import tv.kliq.app.playback.PlayPhase
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.KliqApp
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.KliqTheme
import tv.kliq.app.ui.theme.isTelevision
import tv.kliq.app.ui.theme.rememberFormFactor

class MainActivity : ComponentActivity() {
    private val app: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { app.settings.value == null }
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent {
            val settings by app.settings.collectAsStateWithLifecycle()
            val s = settings ?: return@setContent
            val form = rememberFormFactor()
            val dark = s.theme == ThemeMode.DARK || s.theme == ThemeMode.SYSTEM && isSystemInDarkTheme()
            LaunchedEffect(dark) { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } }
            LaunchedEffect(app.live.fullscreen, form) { showFullscreen(app.live.fullscreen, form) }
            KliqTheme(s.theme, s.accent, form) { KliqApp(app, s, this, if (pictureInPictureAllowed()) ::enterSmallWindow else null) }
        }
    }

    private fun showFullscreen(on: Boolean, form: FormFactor) {
        if (form.isTv) return
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        // Video is wide. A tablet is large enough either way up, so only a phone turns.
        if (form == FormFactor.PHONE) requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun pictureInPictureAllowed() = Build.VERSION.SDK_INT >= 26 && !isTelevision(this) && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
        app.settings.value?.pictureInPicture == true && app.graph.entitlements.limits.pictureInPicture

    private fun enterSmallWindow() {
        if (Build.VERSION.SDK_INT < 26) return
        val ratio = app.graph.player.state.value.videoAspect.coerceIn(0.42f, 2.38f)
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000)).build()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pictureInPictureAllowed() && app.graph.player.state.value.phase in setOf(PlayPhase.PLAYING, PlayPhase.LOADING)) enterSmallWindow()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        app.pictureInPicture = isInPictureInPictureMode
    }

    override fun onStart() { super.onStart(); app.graph.player.resume(); app.onForeground() }

    /** Nothing plays unseen, so the decoder, network and wake lock are released. */
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) app.graph.player.suspendPlayback() }
}
