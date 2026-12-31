package tv.kliq.core.vod

import tv.kliq.core.category.ChannelCountry

enum class VodKind { MOVIE, SERIES }

/** A provider's name for a movie or series, taken apart. */
data class VodTitle(val title: String, val year: Int?, val country: String?)

/** `Show S02E05 The Return`, taken apart. */
data class EpisodeName(val show: String, val season: Int, val number: Int, val title: String?)

/** Reads the names playlists give to movies and episodes. Runs for every title, so checks come before regexes. */
object VodTitles {
    private val language = setOf("EN", "ENG", "LAT", "LATINO", "MULTI", "SUB", "DUB", "VO", "VOSTFR", "4K", "UHD", "FHD", "HD", "VIP", "EU", "ML", "NF", "AMZ", "DSNP")
    /** Films really are called these. */
    private val words = setOf("IT", "ET", "AI", "US", "ME", "MY", "NO", "IN")
    private val episode = Regex("(?i)^(.*?)[\\s._-]*\\b(?:S(\\d{1,2})[\\s._-]*E(\\d{1,4})|(\\d{1,2})x(\\d{2,3}))\\b[\\s._:|-]*(.*)$")

    /** [home] is the country of the title's category, which settles what a prefix means. */
    fun parse(raw: String, home: String? = null): VodTitle {
        var text = raw.trim(); var country: String? = null
        // Twice, for names such as "4K | FR - Title".
        repeat(2) {
            val end = prefixEnd(text); if (end < 0) return@repeat
            val word = text.substring(0, end).trim { !it.isLetterOrDigit() }; val rest = text.substring(end).trimStart { !it.isLetterOrDigit() && it !in "([\"'¿¡#" }
            if (rest.isEmpty()) return@repeat
            val firm = text.substring(0, end + 1).any { it in "|]┃│" }
            val found = ChannelCountry.marker("$word| x")
            when {
                word in language -> text = rest
                found != null && (firm || word !in words || found == home) -> { country = country ?: found; text = rest }
            }
        }
        var year: Int? = null
        if (text.length > 6) {
            val last = text.last()
            if (last == ')' || last == ']') text.substring(text.length - 5, text.length - 1).let { y -> if (text[text.length - 6] in "([" ) year = year(y); if (year != null) text = cut(text, text.length - 6) }
            else if (last.isDigit() && text.length > 7 && text[text.length - 5] == ' ' && text[text.length - 6] == '-') { year = year(text.takeLast(4)); if (year != null) text = cut(text, text.length - 6) }
        }
        return VodTitle(text.take(200), year, home ?: country)
    }

    private fun cut(text: String, at: Int) = text.substring(0, at).trimEnd(' ', '-').ifEmpty { text }
    private fun year(text: String) = text.takeIf { it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in 1900..2100 }

    /** Where a short upper-case prefix ends, or -1. `EN - `, `|FR| `, `[DE] ` and `4K: ` count, `X-Men` does not. */
    private fun prefixEnd(text: String): Int {
        var i = 0
        while (i < text.length && !text[i].isLetterOrDigit()) i++
        val start = i
        while (i < text.length && text[i].isLetterOrDigit()) { if (text[i].isLowerCase()) return -1; i++ }
        if (i - start !in 2..6) return -1
        var next = i
        while (next < text.length && text[next] == ' ') next++
        val c = text.getOrNull(next) ?: return -1
        return if (c in "|:])┃│▎•✦★" || c == '-' && text.getOrNull(next + 1) == ' ' || c == '–') next else -1
    }

    fun episode(raw: String): EpisodeName? {
        if (!mayBeEpisode(raw)) return null
        val m = episode.find(raw) ?: return null; val g = m.groupValues
        val show = g[1].trim(' ', '-', '_', '.', ':', '|').ifEmpty { return null }
        return EpisodeName(show, (g[2] + g[4]).toInt(), (g[3] + g[5]).toInt(), g[6].trim(' ', '-', '_', '.').ifEmpty { null })
    }

    private fun mayBeEpisode(raw: String): Boolean { for (i in 1 until raw.length - 1) if ((raw[i] == 'E' || raw[i] == 'e' || raw[i] == 'x' || raw[i] == 'X') && raw[i + 1].isDigit() && !raw[i - 1].isLetter()) return true; return false }

    private val adultWords = Regex("(?i)(?<![\\p{L}\\p{N}])(xxx|adults?|porn\\w*|erotic\\w*|hentai|18\\s?\\+|\\+\\s?18)(?![\\p{L}\\p{N}])")
    /** Such categories stay reachable, but their pictures never appear on a screen everybody sees. */
    fun isAdult(category: String) = adultWords.containsMatchIn(category)
}
