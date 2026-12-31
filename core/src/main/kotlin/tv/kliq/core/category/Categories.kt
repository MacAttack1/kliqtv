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

/**
 * Finds the country a channel or a group belongs to. Live TV leaves out channels of countries nobody
 * chose, so this returns a country only when there is a clear marker, and null for anything doubtful.
 */
object ChannelCountry {
    fun detect(name: String, group: String?, tvgId: String?, tvgCountry: String?): String? {
        val marked = marker(name)
        // "(CA)" on a channel from an American group is California.
        if (marked != null && marked in usStates && (byId(tvgId) == "US" || group?.let(::ofGroup) == "US")) return "US"
        return marked
            ?: tvgCountry?.split(';', ',', ' ')?.firstNotNullOfOrNull { code(it) }
            ?: byId(tvgId)
            ?: (suffix(name) ?: elsewhere(name))?.let { if (it in usStates && group?.let(::ofGroup) == "US") "US" else it }
            ?: group?.let(::ofGroup)
    }

    /** The country a provider's group or category is about, such as `FR| SPORTS` or `Germany HD`. */
    fun ofGroup(group: String): String? = byGroup.get(group) { fromGroup(group) }

    /** The chosen countries as they appear in playlists, where `AR` nearly always means Arabic, not Argentina. */
    fun wanted(chosen: Set<String>): Set<String> = buildSet {
        addAll(chosen)
        if (chosen.any(arab::contains)) add("AR")
        if (chosen.any(balkan::contains)) add("RS")
        if (chosen.any(nordic::contains)) add("SE")
    }

    /**
     * Reads a country in the middle or at the end: `VIP | FR | TF1`, `TF1 (FR) HD`, `TF1 - FR`, `TF1 HD FR`, `TF1 France`, `France: TF1`.
     * Stricter than [marker], because words in these places are more often part of the name.
     */
    private fun elsewhere(name: String): String? {
        var start = 0; var before: Char? = null; var last: String? = null; var lastAlone = false
        while (start < name.length) {
            if (!name[start].isLetterOrDigit()) { if (name[start] != ' ') before = name[start]; start++; continue }
            var end = start; while (end < name.length && name[end].isLetterOrDigit()) end++
            val word = name.substring(start, end)
            var next = end; while (next < name.length && name[next] == ' ') next++
            val after = name.getOrNull(next)
            if (word.length in 2..3 && word.all { it in 'A'..'Z' }) {
                val closed = before != null && before in SIDES && (after == null || after in SIDES) && (before != '-' || start > 1 && name[start - 1] == ' ')
                if (closed) code(word)?.let { return it }
            }
            if (word.lowercase() !in quality) { last = word; lastAlone = start > 0 && name[start - 1] == ' ' }
            before = null; start = end
        }
        if (lastAlone && last in atEnd) return code(last!!)
        val lower = name.lowercase().trimEnd()
        // "France: TF1" and "Germany | ARD".
        val mark = lower.indexOfFirst { it in "|:┃│║" }
        if (mark > 3) exact(lower.substring(0, mark))?.let { return it }
        return trailingName(lower)
    }

    private fun exact(text: String) = names.firstOrNull { it.first == text.trim { c -> !c.isLetter() } }?.second?.ifEmpty { null }
    private fun trailingName(lower: String): String? {
        var text = lower.trimEnd { !it.isLetter() }
        while (true) { val word = text.takeLastWhile { it.isLetterOrDigit() }; if (word.isEmpty() || word !in quality || word.length == text.length) break; text = text.dropLast(word.length).trimEnd { !it.isLetterOrDigit() } }
        val end = text.lastOrNull() ?: return null
        for ((n, code) in names) if (n.last() == end && text.length > n.length && text.endsWith(n) && !text[text.length - n.length - 1].isLetter()) return if (n in alsoNames) null else code.ifEmpty { null }
        return null
    }

    /**
     * Reads a country put in front of a name: `FR: `, `|FR|`, `[FR]`, `FR - `, `FR ✦ `, `🇫🇷 ` or plain `FR `.
     * Runs for every channel, so it is a loop and not a regex.
     */
    fun marker(name: String): String? {
        flag(name)?.let { return it }
        var start = 0
        while (start < name.length && !name[start].isLetter()) { if (name[start].isDigit()) return null; start++ }
        var end = start
        while (end < name.length && name[end].isLetter()) end++
        val decorated = start > 0 && name[start - 1] != ' ' || start > 1
        val length = end - start
        // Playlists put headings such as "##### FRANCE #####" between their channels.
        if (length > 3) return if (decorated) names.firstOrNull { it.first == name.trim { c -> !c.isLetter() }.lowercase() }?.second else null
        if (length < 2) return null
        val word = name.substring(start, end); val upper = word.all(Char::isUpperCase)
        var next = end
        while (next < name.length && name[next] == ' ') next++
        val spaced = next > end
        val mark = name.getOrNull(next) ?: return if (decorated && upper) code(word) else null
        val isMark = !mark.isLetterOrDigit() && mark !in NOT_A_MARK
        return when {
            isMark && mark in FIRM_MARKS -> code(word)
            isMark && (mark != '-' || spaced || name.getOrNull(next + 1) == ' ') -> if (upper) code(word) else null
            upper && word in plain && !(mark.isDigit() && word == "CH") && !(word == "DE" && spanish.any { name.startsWith(it, next, true) }) -> code(word)
            else -> null
        }
    }

    private fun flag(name: String): String? {
        val at = name.indexOf('\uD83C'); if (at < 0 || at + 3 >= name.length) return null
        // A flag is a pair of regional indicators, each a surrogate pair from D83C DDE6 for A.
        val a = name[at + 1].code - 0xDDE6; val b = name[at + 3].code - 0xDDE6
        if (a !in 0..25 || b !in 0..25 || name[at + 2] != '\uD83C') return null
        return code("${'A' + a}${'A' + b}")
    }

    private fun suffix(name: String) = tv.kliq.core.epg.ChannelNames.countryOf(name)?.takeIf { it !in notCountries }
    private fun byId(tvgId: String?) = tvgId?.substringBefore('@')?.substringAfterLast('.', "")?.takeIf { it.length == 2 && it.uppercase() !in domains }?.let(::code)

    private fun fromGroup(group: String): String? {
        marker(group)?.let { return it }
        // A group called just "FR" or "UK HD".
        group.trim().split(' ').filter { it.lowercase() !in quality }.singleOrNull()?.takeIf { w -> w.all { it in 'A'..'Z' } }?.let(::code)?.let { return it }
        val lower = group.lowercase()
        // Longest first, so "South Sudan" is not read as "Sudan".
        return names.firstOrNull { (name, _) -> lower.hasWord(name) }?.second?.ifEmpty { null }
            ?: suffix(group) ?: elsewhere(group)
            ?: languages.firstOrNull { (word, _) -> lower.hasWord(word) }?.second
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

    private fun code(value: String) = value.trim().takeIf { it.length in 2..3 && it.uppercase() !in notCountries }?.let(tv.kliq.core.epg.ChannelNames::toCountry)

    private const val FIRM_MARKS = "|:]┃│║"
    private const val NOT_A_MARK = "&'’.,+!?"
    /** Country codes that in a playlist nearly always mean something else: television, standard definition, Latin America. */
    private val notCountries = setOf("TV", "SD", "LA")
    /** Web addresses used as guide ids end in these far more often than channels of those countries do. */
    private val domains = setOf("TV", "SD", "IO", "FM", "CC", "WS", "TO", "TK", "AI")
    /** Codes that are safe to read without any separator after them. Leaves out words such as IN, NO, BE, IT and AL. */
    private val plain = setOf("FR", "DE", "ES", "UK", "GB", "US", "USA", "CA", "PT", "NL", "PL", "TR", "RO", "GR", "RU", "SE", "DK", "FI", "CZ", "HU", "BG", "HR", "RS", "BR", "MX", "IE", "CH", "AR", "UA", "PK", "FRA", "GER", "ESP", "ITA", "TUR", "POL", "SWE", "BRA", "MEX")
    /** Codes read at the end of a name with only a space before them. PT is also Pacific time, and US and CA end American names. */
    private val atEnd = plain - setOf("US", "USA", "CA", "PT", "SE", "CH", "AR")
    private const val SIDES = "|[](){}:┃│║▎•✦★-"
    private val quality = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hq", "lq", "hevc", "h265", "h264", "raw", "vip", "backup", "50fps", "60fps", "1080p", "720p", "tv")
    /** Countries that end a title for other reasons: people, birds and places in America. */
    private val alsoNames = setOf("jordan", "chad", "turkey", "guinea", "lebanon", "peru", "cuba", "panama", "mexico", "jersey", "america", "georgia")
    /** Languages and regions providers use as groups. French, Spanish and English are left out, since Canada and the United States have their own. */
    private val languages = listOf("arabic" to "AR", "arab" to "AR", "arabe" to "AR", "turkish" to "TR", "german" to "DE", "italian" to "IT", "portuguese" to "PT", "polish" to "PL", "greek" to "GR", "russian" to "RU", "dutch" to "NL", "romanian" to "RO", "albanian" to "AL",
        "bulgarian" to "BG", "hungarian" to "HU", "ukrainian" to "UA", "persian" to "IR", "farsi" to "IR", "afghan" to "AF", "kurdish" to "IQ", "urdu" to "PK", "pakistani" to "PK", "indian" to "IN", "hindi" to "IN", "punjabi" to "IN", "tamil" to "IN", "telugu" to "IN", "malayalam" to "IN",
        "bangla" to "BD", "bengali" to "BD", "filipino" to "PH", "pinoy" to "PH", "vietnamese" to "VN", "chinese" to "CN", "korean" to "KR", "japanese" to "JP", "israeli" to "IL", "hebrew" to "IL", "somali" to "SO", "british" to "GB",
        "ex-yu" to "RS", "exyu" to "RS", "ex yu" to "RS", "balkan" to "RS", "nordic" to "SE", "scandinavia" to "SE", "scandinavian" to "SE")
    private val balkan = setOf("RS", "HR", "BA", "ME", "MK", "SI", "XK")
    private val nordic = setOf("SE", "NO", "DK", "FI", "IS")
    private val spanish = listOf("pel", "la ", "todo")
    private val arab = setOf("AE", "SA", "EG", "IQ", "JO", "KW", "LB", "LY", "MA", "OM", "PS", "QA", "SD", "SY", "TN", "YE", "BH", "DZ")
    private val usStates = setOf("CA", "DE", "IN", "GA", "AL", "AR", "CO", "MA", "MD", "ME", "MN", "MO", "MS", "MT", "NC", "NE", "PA", "SC", "TN", "VA", "ID", "IL", "KY", "AZ")

    private val names by lazy {
        // An empty code marks places that share a name with a country, or that several countries share.
        val exceptions = listOf("georgia" to "", "new mexico" to "US", "new jersey" to "US", "usa" to "US", "united states of america" to "US", "england" to "GB", "scotland" to "GB", "wales" to "GB", "great britain" to "GB",
            "deutschland" to "DE", "españa" to "ES", "espana" to "ES", "italia" to "IT", "brasil" to "BR", "méxico" to "MX", "turkey" to "TR", "türkiye" to "TR", "holland" to "NL", "nederland" to "NL", "polska" to "PL", "suisse" to "CH", "schweiz" to "CH", "österreich" to "AT", "belgique" to "BE", "sverige" to "SE", "norge" to "NO", "danmark" to "DK", "suomi" to "FI")
        val taken = exceptions.map { it.first }.toSet()
        (tv.kliq.core.country.Countries.all.map { it.name.lowercase() to it.code }.filter { it.first !in taken } + exceptions).sortedByDescending { it.first.length }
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
