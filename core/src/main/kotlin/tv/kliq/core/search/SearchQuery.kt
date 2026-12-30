package tv.kliq.core.search

/** Turns typed text into a full-text prefix query. Special characters cannot reach the FTS parser. */
object SearchQuery {
    private val spaces = Regex("\\s+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    fun toFts(text: String): String? {
        val words = separators.split(text.trim()).filter(String::isNotEmpty).take(6)
        if (words.isEmpty() || (words.size == 1 && words[0].length < 2 && !words[0][0].isDigit())) return null
        return words.joinToString(" ") { "$it*" }
    }

    fun forHistory(text: String): String? = text.trim().replace(spaces, " ").takeIf { it.length in 2..80 }
}
