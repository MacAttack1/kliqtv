package tv.kliq.core

import java.text.Normalizer
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertEquals
import tv.kliq.core.epg.ChannelNames
import tv.kliq.core.playlist.ChannelIdentity

/** The matcher takes shortcuts around slow regexes. These compare it with the plain regex definitions on odd names. */
class NameSpeedTest {
    private val prefix = Regex("^\\s*[\\[(|]?\\s*([A-Za-z]{2,3})\\s*[])|:┃-]+\\s*(?=\\S)")
    private val suffix = Regex("[(\\[]\\s*([A-Za-z]{2,3})\\s*[)\\]]\\s*$|\\.([a-z]{2})$")
    private val parts = listOf("US", "UK:", "|FR|", "(DE)", "[ES]", ".it", "ESPN", "ESPN2", "BBC One", "HD", "1080p", "720 p", "50fps", "h.265", "★", "é", "ñandú", "²", "Ⅳ", "+1", "A&E", "WABC-TV", "KTLA", "  ", "-", ":", "日本", "4K", "😀", "\u00A0", "x", "7", "Канал", "ᴴᴰ", "tv", "Ünited", "３")
    private fun samples() = Random(7).let { r -> List(20_000) { List(r.nextInt(1, 6)) { parts[r.nextInt(parts.size)] }.joinToString(if (r.nextBoolean()) " " else "") } }

    private fun slowCountry(raw: String): String? {
        prefix.find(raw)?.let { m -> ChannelNames.toCountry(m.groupValues[1])?.let { return it } }
        suffix.find(raw)?.let { m -> ChannelNames.toCountry(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { return it } }
        return null
    }

    private fun slowWords(raw: String): String {
        var text = raw
        if (slowCountry(raw) != null) {
            text = prefix.replace(text) { if (ChannelNames.toCountry(it.groupValues[1]) != null) "" else it.value }
            text = suffix.replace(text) { if (ChannelNames.toCountry(it.groupValues[1].ifEmpty { it.groupValues[2] }) != null) "" else it.value }
        }
        text = Regex("(?i)\\b(2160|1440|1080|720|576|540|480|360)\\s*[pi]\\b|\\b(50|60|25|30)\\s*fps\\b|\\bh\\.?26[45]\\b").replace(text, " ")
        text = Regex("\\p{M}+").replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "").lowercase()
        return Regex("[^\\p{L}\\p{N}]+").replace(text, "").toList().sorted().joinToString("")
    }

    @Test fun `country markers match the definition`() = samples().forEach { assertEquals("[$it]", slowCountry(it), ChannelNames.countryOf(it)) }

    @Test fun `no letters are lost or invented`() = samples().filter { s -> listOf("hd", "tv", "4k", "one", "+", "&").none { it in Normalizer.normalize(s, Normalizer.Form.NFKD).lowercase() } }.forEach { s ->
        val n = ChannelNames.normalize(s); assertEquals("[$s]", slowWords(s), (n.tokens + n.numbers).joinToString("").toList().sorted().joinToString(""))
    }

    @Test fun `identity ignores spacing`() { val a = ChannelIdentity().keyFor(null, null, " BBC \t One "); assertEquals(a, ChannelIdentity().keyFor(null, null, "bbc one")); assertEquals("n:x\u00A0y".length, ChannelIdentity().keyFor(null, null, "x\u00A0y").length) }
}
