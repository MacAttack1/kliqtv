package tv.kliq.core.epg

import java.text.Normalizer

/** A channel name reduced to what identifies the channel. */
data class NormalizedName(
    /** Sorted-insensitive content words, without quality, country and decoration. */
    val tokens: List<String>,
    /** Numbers are identity: ESPN 2 is not ESPN. Kept apart so fuzzy matching can never blur them. */
    val numbers: List<String>,
    /** ISO code found as a prefix or suffix, such as `US:` or `(UK)`. */
    val country: String?,
    val compact: String,
)

object ChannelNames {
    private val decoration = Regex("[\\p{So}\\p{Sk}★●◉▶|│┃•#*=~_\\[\\](){}\"]+")
    private val marks = Regex("\\p{M}+")
    private val prefix = Regex("^\\s*[\\[(|]?\\s*([A-Za-z]{2,3})\\s*[])|:┃-]+\\s*(?=\\S)")
    private val suffix = Regex("[(\\[]\\s*([A-Za-z]{2,3})\\s*[)\\]]\\s*$|\\.([a-z]{2})$")
    private val nonWord = Regex("[^\\p{L}\\p{N}+&]+")
    private val letterDigit = Regex("(?<=\\p{L})(?=\\p{N})|(?<=\\p{N})(?=\\p{L})")
    private val resolution = Regex("(?i)\\b(2160|1440|1080|720|576|540|480|360)\\s*[pi]\\b|\\b(50|60|25|30)\\s*fps\\b|\\bh\\.?26[45]\\b")
    private val callSign = Regex("\\b([KW][A-Z]{2,3})(?:-?(?:TV|DT|CD|LD|HD))?\\d?\\b")

    private val noise = setOf(
        "hd", "fhd", "uhd", "sd", "4k", "8k", "hq", "lq", "hevc", "avc", "raw", "vip", "backup", "bkp", "alt", "feed", "channel",
        "tv", "hdr", "60fps", "50fps", "ppv", "live", "the", "stream", "multi", "dolby", "low", "high", "full", "ultra",
    )
    private val numberWords = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
        "uno" to "1", "due" to "2", "deux" to "2", "zwei" to "2", "dos" to "2",
    )
    private val countryAliases = mapOf("UK" to "GB", "USA" to "US", "ENG" to "GB", "CAN" to "CA", "AUS" to "AU", "GER" to "DE", "FRA" to "FR", "ESP" to "ES", "ITA" to "IT", "MEX" to "MX", "BRA" to "BR", "IND" to "IN")

    fun normalize(raw: String): NormalizedName {
        val country = countryOf(raw)
        var text = raw
        if (country != null) {
            text = prefix.replace(text) { if (toCountry(it.groupValues[1]) != null) "" else it.value }
            text = suffix.replace(text) { if (toCountry(it.groupValues[1].ifEmpty { it.groupValues[2] }) != null) "" else it.value }
        }
        text = resolution.replace(text, " ")
        text = marks.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "")
        text = decoration.replace(text, " ").lowercase()
        val words = nonWord.split(text).filter(String::isNotEmpty).flatMap { word ->
            when {
                word in noise -> listOf(word)
                word.any(Char::isDigit) && word.any(Char::isLetter) -> letterDigit.split(word)
                else -> listOf(word)
            }
        }
        val content = words.filter { it !in noise }.ifEmpty { words }
        val tokens = ArrayList<String>(content.size)
        val numbers = ArrayList<String>(2)
        for (word in content) {
            val number = numberWords[word]
            val plus = word.startsWith("+") && word.drop(1).toIntOrNull() != null
            when {
                plus -> numbers += word // a +1 channel is a different schedule
                number != null && content.size > 1 -> numbers += number
                word.trim('+').toIntOrNull() != null -> numbers += word.trim('+').toInt().toString()
                else -> tokens += word
            }
        }
        return NormalizedName(tokens, numbers.sorted(), country, (tokens + numbers).joinToString(""))
    }

    /** Reads an explicit country marker. Returns null for anything that merely looks like one. */
    fun countryOf(raw: String): String? {
        prefix.find(raw)?.let { m -> toCountry(m.groupValues[1])?.let { return it } }
        suffix.find(raw)?.let { m -> toCountry(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { return it } }
        return null
    }

    fun toCountry(code: String): String? {
        val upper = code.uppercase()
        return countryAliases[upper] ?: upper.takeIf { it.length == 2 && it in tv.kliq.core.country.Countries.codes }
    }

    /** North American broadcast call sign, the only reliable key for local affiliates. */
    fun callSign(raw: String): String? = callSign.findAll(raw).map { it.groupValues[1] }.firstOrNull { it !in notCallSigns }

    private val notCallSigns = setOf("WWE", "WEST", "WILD", "WORD", "WITH", "KIDS", "KISS", "WAR", "WEB", "KIX", "WOW")
}

enum class MatchMethod { MANUAL, ID, NAME, CALL_SIGN, FUZZY }

open class GuideChannel(val sourceId: Long, val id: String, val names: List<String>, val country: String?, val priority: Int)

data class ChannelMatch(val channel: GuideChannel, val method: MatchMethod, val score: Double)

/**
 * Pairs playlist channels with guide channels. Every lookup is by hash or by shared word, so
 * matching ten thousand channels does not compare every pair.
 *
 * When unsure it returns nothing. A missing guide is honest, while a wrong one looks like the app
 * is making programmes up.
 */
class ChannelMatcher(guide: Collection<GuideChannel>) {
    private class Entry(val channel: GuideChannel, val name: NormalizedName)

    private val byId = HashMap<String, MutableList<GuideChannel>>()
    private val byBareId = HashMap<String, MutableList<GuideChannel>>()
    private val byName = HashMap<String, MutableList<Entry>>()
    private val byCallSign = HashMap<String, MutableList<GuideChannel>>()
    private val byToken = HashMap<String, MutableList<Entry>>()

    init {
        for (channel in guide) {
            byId.add(channel.id.lowercase(), channel)
            byBareId.add(bareId(channel.id), channel)
            ChannelNames.callSign(channel.id)?.let { byCallSign.add(it, channel) }
            for (raw in (channel.names.ifEmpty { listOf(channel.id.replace('.', ' ')) }).distinct()) {
                val name = ChannelNames.normalize(raw)
                if (name.compact.isEmpty()) continue
                val entry = Entry(channel, name)
                byName.add(name.compact, entry)
                for (token in name.tokens.toSet()) if (token.length >= 2) byToken.add(token, entry)
                ChannelNames.callSign(raw)?.let { byCallSign.add(it, channel) }
            }
        }
    }

    fun match(name: String, tvgId: String?, tvgName: String? = null, country: String? = null): ChannelMatch? {
        if (!tvgId.isNullOrBlank()) {
            byId[tvgId.trim().lowercase()]?.best(country)?.let { return ChannelMatch(it, MatchMethod.ID, 1.0) }
            byBareId[bareId(tvgId)]?.best(country)?.let { return ChannelMatch(it, MatchMethod.ID, 0.97) }
        }
        val candidates = listOfNotNull(name, tvgName?.takeIf { it.isNotBlank() && it != name })
        for (raw in candidates) {
            val normalized = ChannelNames.normalize(raw)
            val wanted = normalized.country ?: country
            byName[normalized.compact]?.filter { compatible(wanted, it) }?.map(Entry::channel)?.best(wanted)
                ?.let { return ChannelMatch(it, MatchMethod.NAME, 0.95) }
        }
        for (raw in candidates) {
            val normalized = ChannelNames.normalize(raw)
            val wanted = normalized.country ?: country
            if (wanted == null || wanted == "US" || wanted == "CA") ChannelNames.callSign(raw)?.let { sign ->
                byCallSign[sign]?.best(wanted)?.let { return ChannelMatch(it, MatchMethod.CALL_SIGN, 0.9) }
            }
        }
        for (raw in candidates) fuzzy(ChannelNames.normalize(raw), country)?.let { return it }
        return null
    }

    /** Ranked suggestions for the manual mapping screen, where a person makes the final choice. */
    fun suggest(name: String, country: String?, limit: Int = 12): List<ChannelMatch> {
        val normalized = ChannelNames.normalize(name)
        return candidatesFor(normalized)
            .map { ChannelMatch(it.channel, MatchMethod.FUZZY, similarity(normalized, it.name) + if (it.channel.country == (normalized.country ?: country)) 0.05 else 0.0) }
            .sortedByDescending(ChannelMatch::score).distinctBy { it.channel.sourceId to it.channel.id }.take(limit).toList()
    }

    private fun fuzzy(name: NormalizedName, country: String?): ChannelMatch? {
        val wanted = name.country ?: country
        var best: Entry? = null
        var bestScore = 0.0
        var runnerUp = 0.0
        for (entry in candidatesFor(name)) {
            if (entry.name.numbers != name.numbers || !compatible(wanted, entry) || !sameWords(name, entry.name)) continue
            val score = similarity(name, entry.name) + if (wanted != null && entry.channel.country == wanted) 0.02 else 0.0
            if (score > bestScore) {
                if (best != null && best.name.compact != entry.name.compact) runnerUp = bestScore
                best = entry; bestScore = score
            } else if (best != null && score > runnerUp && best.name.compact != entry.name.compact) runnerUp = score
        }
        val winner = best ?: return null
        return if (bestScore >= THRESHOLD && bestScore - runnerUp >= MARGIN) ChannelMatch(winner.channel, MatchMethod.FUZZY, bestScore.coerceAtMost(0.89)) else null
    }

    private fun candidatesFor(name: NormalizedName): Sequence<Entry> {
        // The rarest word finds the right neighbourhood without scanning every "sports" channel.
        val lists = name.tokens.toSet().mapNotNull { byToken[it] }.sortedBy { it.size }
        return lists.take(2).asSequence().flatMap { it.asSequence().take(MAX_CANDIDATES) }.distinct()
    }

    private fun compatible(wanted: String?, entry: Entry): Boolean {
        val have = entry.name.country ?: entry.channel.country
        return wanted == null || have == null || wanted == have
    }

    private fun List<GuideChannel>.best(country: String?): GuideChannel? =
        minWithOrNull(compareBy<GuideChannel>({ if (country != null && it.country == country) 0 else 1 }, { it.priority }, { it.sourceId }, { it.id }))

    private fun <V> HashMap<String, MutableList<V>>.add(key: String, value: V) { getOrPut(key) { ArrayList(1) }.add(value) }

    private companion object {
        const val THRESHOLD = 0.8
        const val MARGIN = 0.05
        const val MAX_CANDIDATES = 400

        /** `BBCOne.uk@HD` and `BBC One.uk` name the same channel. The country suffix stays. */
        fun bareId(id: String): String = id.trim().substringBefore('@').lowercase().filter { it.isLetterOrDigit() || it == '.' }

        /**
         * Automatic matches need every word to have a partner. "Sky Sports" and "Sky Sports News" share
         * most of their letters and are still different channels.
         */
        fun sameWords(a: NormalizedName, b: NormalizedName): Boolean {
            if (a.tokens.size != b.tokens.size) return false
            val left = b.tokens.toMutableList()
            return a.tokens.all { token -> left.indexOfFirst { it == token || near(it, token) }.also { if (it >= 0) left.removeAt(it) } >= 0 }
        }

        /** Dice overlap on words, where a word may match a near-identical one to absorb misspellings. */
        fun similarity(a: NormalizedName, b: NormalizedName): Double {
            if (a.tokens.isEmpty() || b.tokens.isEmpty()) return 0.0
            val left = a.tokens.toMutableList()
            var weight = 0.0
            for (token in b.tokens) {
                val i = left.indexOfFirst { it == token || near(it, token) }
                if (i >= 0) { weight += token.length + left[i].length; left.removeAt(i) }
            }
            val total = a.tokens.sumOf(String::length) + b.tokens.sumOf(String::length)
            val numbers = if (a.numbers == b.numbers) 0.0 else 0.4
            return (weight / total - numbers).coerceAtLeast(0.0)
        }

        /** True for long words one edit apart. Short ones (CNN and CNB) are different channels. */
        fun near(a: String, b: String): Boolean {
            if (minOf(a.length, b.length) < 5 || kotlin.math.abs(a.length - b.length) > 1) return false
            var i = 0; var j = 0; var edits = 0
            while (i < a.length && j < b.length) {
                if (a[i] == b[j]) { i++; j++; continue }
                if (++edits > 1) return false
                when { a.length > b.length -> i++; b.length > a.length -> j++; else -> { i++; j++ } }
            }
            return edits + (a.length - i) + (b.length - j) <= 1
        }
    }
}
