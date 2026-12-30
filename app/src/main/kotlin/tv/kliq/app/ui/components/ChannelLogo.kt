package tv.kliq.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import tv.kliq.app.ui.theme.Archivo
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.core.epg.ChannelNames

/** Logo on a dark plate in both themes, because most channel logos are drawn for dark backgrounds. */
@Composable
fun ChannelLogo(url: String?, name: String, height: Dp, modifier: Modifier = Modifier) {
    var failed by remember(url) { mutableStateOf(url == null) }
    Box(modifier.size(height * 1.5f, height).clip(Shapes.small).background(Plate), Alignment.Center) {
        if (failed) Text(remember(name) { initials(name) }, style = Kliq.type.label.copy(fontFamily = Archivo), color = Color(0xFFD5DAE2), maxLines = 1)
        else AsyncImage(url, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit, onError = { failed = true })
    }
}

private val Plate = Color(0xFF2B313B)

internal fun initials(name: String): String {
    val n = ChannelNames.normalize(name)
    val letters = when { n.tokens.isEmpty() -> ""; n.tokens.size == 1 -> n.tokens[0].take(if (n.tokens[0].length <= 4) 4 else 2); else -> n.tokens.take(3).joinToString("") { it.take(1) } }
    return (letters.uppercase() + n.numbers.firstOrNull().orEmpty().removePrefix("+")).take(5)
}
