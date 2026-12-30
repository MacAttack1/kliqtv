package tv.kliq.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.Locale
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.kliq.app.data.net.Problem
import tv.kliq.app.ui.util.Strings
import tv.kliq.app.ui.util.count
import tv.kliq.app.ui.util.tr

@RunWith(AndroidJUnit4::class)
class TranslationsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val slots = Regex("\\{\\d\\}")
    @After fun english() = Strings.use(context, "en")

    /** Every text in the source, found by reading it, so a new one cannot be forgotten. */
    private fun used(): Set<String> {
        val call = Regex("""\btr\("((?:[^"\\]|\\.)*)""""); val note = Regex("""const val \w+_NOTE = "([^"]*)""""); val sentence = Regex(""""([A-Z][^"$]*\.)"""")
        fun find(dir: String, vararg r: Regex) = File(dir).walk().filter { it.extension == "kt" }.flatMap { f -> f.readText().let { t -> r.flatMap { it.findAll(t) } } }.map { it.groupValues[1].replace("\\\"", "\"") }
        return (find("src/main/kotlin", call, note) + find("src/play/kotlin", sentence) + find("src/direct/kotlin", sentence) + Problem.entries.map { it.message } + listOf("channel", "channels", "source", "sources", "guide", "guides", "film or episode", "films and episodes", "Software", "Hardware when available")).toSet()
    }

    @Test fun `every language has every text with its slots`() {
        val used = used(); assertTrue("only ${used.size} texts found", used.size > 400)
        for (language in Strings.languages.keys - "en") {
            val table = Strings.read(context, language)
            assertEquals("$language misses", emptySet<String>(), used - table.keys); assertEquals("$language has leftovers", emptySet<String>(), table.keys - used)
            table.forEach { (english, text) -> assertEquals("$language: $english", slots.findAll(english).map { it.value }.sorted().toList(), slots.findAll(text).map { it.value }.sorted().toList()); assertTrue("$language: $english", text.isNotBlank()) }
        }
    }

    @Test fun `follows the device, then the choice, and never fails`() {
        assertEquals("de", Strings.resolve(null, Locale.GERMANY)); assertEquals("en", Strings.resolve(null, Locale.JAPAN)); assertEquals("fr", Strings.resolve("fr", Locale.GERMANY)); assertEquals("en", Strings.resolve("xx", Locale.US))
        Strings.use(context, "es"); assertEquals("Ajustes", tr("Settings")); assertEquals("10.000 canales", count(10_000, "channel")); assertEquals("not a known text", tr("not a known text"))
        assertEquals("values are not translated or expanded", "Ver {1} News", tr("Watch {0}", "{1} News"))
    }
}
