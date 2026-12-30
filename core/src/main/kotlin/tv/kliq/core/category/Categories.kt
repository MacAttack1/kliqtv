package tv.kliq.core.category

enum class Category { ENTERTAINMENT, MOVIES, SPORTS, NEWS, DOCUMENTARY, KIDS, MUSIC }

/**
 * Sorts a channel into a standard category. The provider's own group wins because it was assigned by
 * a person. The channel name is consulted only when the group says nothing useful.
 */
object CategoryClassifier {
    private val rules: List<Pair<Category, Regex>> = listOf(
        Category.KIDS to words("kids?|children|cartoons?|junior|family|enfants?|kinder|infantil|bambini|nick(elodeon)?|disney( channel| jr| xd)?|boomerang|cbeebies|cbbc|pbs kids|baby"),
        Category.SPORTS to words("sports?|deportes?|esportes?|football|soccer|futbol|fußball|nfl|nba|mlb|nhl|ufc|wwe|boxing|golf|tennis|cricket|racing|espn|dazn|bein|eurosport|f1|rugby|bundesliga"),
        Category.NEWS to words("news|noticias|noticiero|notícias|nachrichten|actualités|infos?|notizie|cnn|msnbc|cnbc|al jazeera|weather|business|bloomberg"),
        Category.DOCUMENTARY to words("documentar(y|ies)|documentales?|documentaires?|doku|docu|discovery|nat(ional)? geo(graphic)?|history|science|nature|animal planet|wildlife|smithsonian"),
        Category.MUSIC to words("music|música|musica|musique|musik|mtv|vevo|radio|hits|vh1|concerts?"),
        Category.MOVIES to words("movies?|cinema|cine|films?|kino|películas|peliculas|filmes|hbo|cinemax|showtime|starz|tcm|hallmark"),
        Category.ENTERTAINMENT to words("entertainment|entretenimiento|entretenimento|divertissement|unterhaltung|intrattenimento|general|series|comedy|drama|lifestyle|reality|variety|généraliste|locals?|broadcast|network"),
    )

    fun classify(group: String?, name: String): Category? =
        group?.let { byGroup.get(it) { find(group) } } ?: find(name)

    private val byGroup = GroupCache<Category>()

    private fun find(text: String) = rules.firstOrNull { it.second.containsMatchIn(text) }?.first
    private fun words(pattern: String) = Regex("(?iu)(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])")
}

/** Finds the country a channel belongs to. Used for guide matching and filters, never to hide channels. */
object ChannelCountry {
    fun detect(name: String, group: String?, tvgId: String?, tvgCountry: String?): String? {
        tvgCountry?.split(';', ',', ' ')?.firstNotNullOfOrNull { code(it) }?.let { return it }
        tvgId?.substringBefore('@')?.substringAfterLast('.', "")?.takeIf { it.length == 2 }?.let(::code)?.let { return it }
        tv.kliq.core.epg.ChannelNames.countryOf(name)?.let { return it }
        return group?.let { byGroup.get(it) { fromGroup(group) } }
    }

    private fun fromGroup(group: String): String? {
        tv.kliq.core.epg.ChannelNames.countryOf(group)?.let { return it }
        val lower = group.lowercase()
        // Longest first, so "South Sudan" is not read as "Sudan".
        return names.firstOrNull { (name, _) -> lower.hasWord(name) }?.second
            ?: group.split(' ', '|', '-', ':', '/').firstOrNull()?.trim()?.takeIf { it.length in 2..3 && it == it.uppercase() }?.let(::code)
    }

    private fun String.hasWord(word: String): Boolean {
        var at = indexOf(word)
        while (at >= 0) {
            if (getOrNull(at - 1)?.isLetter() != true && getOrNull(at + word.length)?.isLetter() != true) return true
            at = indexOf(word, at + 1)
        }
        return false
    }

    private val byGroup = GroupCache<String>()

    private fun code(value: String) = value.trim().takeIf { it.length in 2..3 }?.let(tv.kliq.core.epg.ChannelNames::toCountry)

    private val names by lazy {
        (tv.kliq.core.country.Countries.all.map { it.name.lowercase() to it.code } + listOf("usa" to "US", "deutschland" to "DE", "españa" to "ES", "italia" to "IT", "brasil" to "BR", "méxico" to "MX", "turkey" to "TR"))
            .sortedByDescending { it.first.length }
    }
}

/** Thousands of channels share a few dozen groups, so each group is worked out once. */
private class GroupCache<T : Any> {
    private val known = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<T>>()
    fun get(group: String, find: () -> T?): T? {
        known[group]?.let { return it.orElse(null) }
        if (known.size > 2_000) known.clear()
        return find().also { known[group] = java.util.Optional.ofNullable(it) }
    }
}
