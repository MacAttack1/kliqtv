package tv.kliq.app.ui.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlinx.serialization.json.Json

/**
 * The interface languages. English text is the key, and `assets/i18n/<language>.json` maps it to the
 * translation, so a missing entry shows English instead of failing. TranslationsTest keeps every file
 * complete. Android's own per-app language setting needs API 33, which few TVs have, so the choice
 * lives in the app's settings.
 */
object Strings {
    /** Each language in its own words, so people can find theirs from any other. */
    val languages = linkedMapOf("en" to "English", "es" to "Español", "fr" to "Français", "de" to "Deutsch", "pt" to "Português")

    private class Table(val language: String, val locale: Locale, val text: Map<String, String>)
    private var table by mutableStateOf(Table("en", Locale.getDefault(), emptyMap()))

    val language get() = table.language
    val locale get() = table.locale

    fun resolve(choice: String?, device: Locale = Locale.getDefault()) = choice?.takeIf(languages::containsKey) ?: device.language.takeIf(languages::containsKey) ?: "en"

    /** [choice] is null to follow the device. Reads a file, so call it off the main thread. */
    fun use(context: Context, choice: String?) {
        val device = Locale.getDefault(); val language = resolve(choice, device)
        // The device's own region decides date order and number format when the language agrees.
        val locale = if (device.language == language) device else Locale.forLanguageTag(language)
        if (language == table.language && locale == table.locale) return
        table = Table(language, locale, if (language == "en") emptyMap() else runCatching { read(context, language) }.getOrDefault(emptyMap()))
    }

    fun read(context: Context, language: String): Map<String, String> = Json.decodeFromString(context.assets.open("i18n/$language.json").bufferedReader().use { it.readText() })

    fun find(english: String): String = table.text[english] ?: english
}

/** The text in the chosen language, with `{0}`, `{1}` and so on replaced by [values]. */
fun tr(english: String, vararg values: Any?): String {
    val text = Strings.find(english)
    if (values.isEmpty()) return text
    return placeholder.replace(text) { m -> values.getOrNull(m.groupValues[1].toInt())?.toString() ?: m.value }
}
private val placeholder = Regex("\\{(\\d)\\}")
