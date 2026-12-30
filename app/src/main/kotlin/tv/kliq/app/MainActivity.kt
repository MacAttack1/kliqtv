package tv.kliq.app
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import tv.kliq.app.ui.components.Wordmark
import tv.kliq.app.ui.theme.KliqTheme
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { KliqTheme(tv.kliq.app.data.ThemeMode.DARK, tv.kliq.app.data.Accent.AMBER) { Wordmark() } } }
}
