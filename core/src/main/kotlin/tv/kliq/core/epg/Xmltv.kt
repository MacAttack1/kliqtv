package tv.kliq.core.epg

import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.GZIPInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

data class XmltvChannel(val id: String, val names: List<String>, val icon: String?)

data class XmltvProgramme(
    val channelId: String,
    val start: Long,
    /** Null when the feed omits it. The importer then closes the programme at the next one's start. */
    val stop: Long?,
    val title: String,
    val subtitle: String?,
    val description: String?,
    val category: String?,
    val episode: String?,
    val artwork: String?,
)

data class XmltvSummary(val channels: Int, val programmes: Int, val skipped: Int, val truncated: Boolean)

interface XmltvHandler {
    fun onChannel(channel: XmltvChannel)
    /** Decides from the id alone, so unwanted programmes are skipped without reading their contents. */
    fun wantsProgrammes(channelId: String): Boolean = true
    fun onProgramme(programme: XmltvProgramme)
    /** Polled between records so a cancelled refresh stops promptly. */
    fun isActive(): Boolean = true
}

/**
 * Pull-based XMLTV reader. Holds one record at a time, whatever the size of the document.
 * [newParser] is `Xml.newPullParser()` on Android and kXML in unit tests.
 */
class XmltvParser(private val newParser: () -> XmlPullParser) {

    /** Reads [input], which may be gzip-compressed or plain, keeping programmes that overlap [from]..[until]. */
    fun parse(input: InputStream, from: Long, until: Long, handler: XmltvHandler): XmltvSummary {
        val xml = newParser()
        xml.setInput(maybeGunzip(input), null)
        var channels = 0
        var programmes = 0
        var skipped = 0
        var truncated = false
        var sawRoot = false
        var closed = false
        try {
            var event = xml.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (!handler.isActive()) { truncated = true; break }
                if (event == XmlPullParser.START_TAG) when (xml.name) {
                    "tv" -> sawRoot = true
                    "channel" -> readChannel(xml)?.let { handler.onChannel(it); channels++ }
                    "programme" -> {
                        val id = xml.getAttributeValue(null, "channel")?.trim().orEmpty()
                        val start = XmltvTime.parse(xml.getAttributeValue(null, "start"))
                        val stop = XmltvTime.parse(xml.getAttributeValue(null, "stop"))?.takeIf { start == null || it > start }
                        val wanted = id.isNotEmpty() && start != null && start < until &&
                            (stop ?: (start + ASSUMED_LENGTH)) > from && handler.wantsProgrammes(id)
                        val programme = if (wanted) readProgramme(xml, id, start, stop) else { skip(xml); null }
                        if (programme != null) { handler.onProgramme(programme); programmes++ } else skipped++
                    }
                    else -> if (!sawRoot) throw NotAGuideException()
                }
                if (event == XmlPullParser.END_TAG && xml.name == "tv") closed = true
                event = if (xml.eventType == XmlPullParser.END_DOCUMENT) xml.eventType else xml.next()
            }
        } catch (e: XmlPullParserException) {
            // Community feeds are sometimes cut short. What was read before the break is still valid.
            if (channels == 0 && programmes == 0) throw NotAGuideException(e)
            truncated = true
        } catch (e: java.io.EOFException) {
            if (channels == 0 && programmes == 0) throw NotAGuideException(e)
            truncated = true
        }
        if (!sawRoot) throw NotAGuideException()
        return XmltvSummary(channels, programmes, skipped, truncated || !closed)
    }

    private fun readChannel(xml: XmlPullParser): XmltvChannel? {
        val id = xml.getAttributeValue(null, "id")?.trim()
        val names = ArrayList<String>(2)
        var icon: String? = null
        children(xml) {
            when (xml.name) {
                "display-name" -> text(xml)?.let(names::add)
                "icon" -> { icon = icon ?: httpUrl(xml.getAttributeValue(null, "src")); skip(xml) }
                else -> skip(xml)
            }
        }
        return if (id.isNullOrEmpty()) null else XmltvChannel(id, names, icon)
    }

    private fun readProgramme(xml: XmlPullParser, id: String, start: Long, stop: Long?): XmltvProgramme? {
        var title: String? = null
        var subtitle: String? = null
        var description: String? = null
        var category: String? = null
        var episode: String? = null
        var art: String? = null
        children(xml) {
            when (xml.name) {
                "title" -> text(xml)?.let { title = title ?: it }
                "sub-title" -> text(xml)?.let { subtitle = subtitle ?: it }
                "desc" -> text(xml)?.let { description = description ?: it.take(MAX_DESCRIPTION) }
                "category" -> text(xml)?.let { category = category ?: it }
                "episode-num" -> {
                    val system = xml.getAttributeValue(null, "system")
                    text(xml)?.let { value ->
                        val parsed = if (system == "xmltv_ns") EpisodeNumber.fromXmltvNs(value) else EpisodeNumber.fromOnScreen(value)
                        episode = episode ?: parsed
                    }
                }
                "icon" -> { art = art ?: httpUrl(xml.getAttributeValue(null, "src")); skip(xml) }
                else -> skip(xml)
            }
        }
        // Reaching the end of the file here means the record was cut off part way.
        if (xml.eventType == XmlPullParser.END_DOCUMENT) return null
        return title?.let { XmltvProgramme(id, start, stop, it, subtitle, description, category, episode, art) }
    }

    private inline fun children(xml: XmlPullParser, onTag: () -> Unit) {
        while (true) when (xml.next()) {
            XmlPullParser.START_TAG -> onTag()
            XmlPullParser.END_TAG, XmlPullParser.END_DOCUMENT -> return
        }
    }

    /** Reads an element's text, stepping over any nested markup, and leaves the parser on its end tag. */
    private fun text(xml: XmlPullParser): String? {
        val out = StringBuilder()
        var depth = 1
        while (depth > 0) when (xml.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.TEXT -> out.append(xml.text)
            XmlPullParser.END_DOCUMENT -> depth = 0
        }
        return out.toString().trim().ifEmpty { null }
    }

    private fun skip(xml: XmlPullParser) {
        var depth = 1
        while (depth > 0) when (xml.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.END_DOCUMENT -> depth = 0
        }
    }

    private fun httpUrl(value: String?) = value?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }

    companion object {
        private const val ASSUMED_LENGTH = 6 * 3_600_000L
        private const val MAX_DESCRIPTION = 1_000

        /** Detects gzip by its magic bytes. Servers often mislabel these files. */
        fun maybeGunzip(input: InputStream): InputStream {
            val peek = PushbackInputStream(input, 2)
            val first = peek.read()
            if (first < 0) return peek
            val second = peek.read()
            if (second >= 0) peek.unread(second)
            peek.unread(first)
            return if (first == 0x1f && second == 0x8b) GZIPInputStream(peek, 32 * 1024) else peek
        }
    }
}

class NotAGuideException(cause: Throwable? = null) : Exception("This address did not return an XMLTV guide.", cause)

/**
 * XMLTV timestamps carry their own UTC offset, so they convert to exact instants here and daylight
 * saving only matters when the interface formats them. Hand-written because this runs hundreds of
 * thousands of times per refresh and SimpleDateFormat dominates the profile on slow devices.
 */
object XmltvTime {
    fun parse(value: String?): Long? {
        val s = value?.trim() ?: return null
        var digits = 0
        while (digits < s.length && s[digits] in '0'..'9') digits++
        if (digits < 8) return null
        fun n(at: Int, length: Int): Int {
            if (at + length > digits) return 0
            var v = 0
            for (i in at until at + length) v = v * 10 + (s[i] - '0')
            return v
        }
        val year = n(0, 4); val month = n(4, 2); val day = n(6, 2)
        val hour = n(8, 2); val minute = n(10, 2); val second = n(12, 2)
        if (month !in 1..12 || day !in 1..31 || hour > 24 || minute > 59 || second > 60) return null
        val offset = offsetMinutes(s, digits) ?: return null
        return (daysFromCivil(year, month, day) * 86_400L + hour * 3600L + minute * 60L + second - offset * 60L) * 1000L
    }

    private fun offsetMinutes(s: String, from: Int): Int? {
        var i = from
        while (i < s.length && s[i] == ' ') i++
        if (i >= s.length) return 0
        val sign = when (s[i]) { '+' -> 1; '-' -> -1; else -> return if (s.substring(i).uppercase() in ZERO) 0 else null }
        val digits = s.substring(i + 1).filter { it in '0'..'9' }
        if (digits.length < 2) return null
        val hours = digits.substring(0, 2).toInt()
        val minutes = if (digits.length >= 4) digits.substring(2, 4).toInt() else 0
        return sign * (hours * 60 + minutes)
    }

    private val ZERO = setOf("Z", "UTC", "GMT")

    /** Howard Hinnant's days-from-civil algorithm. */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}

object EpisodeNumber {
    private val onScreen = Regex("(?i)\\bS\\s*(\\d{1,4})\\s*[.:x-]?\\s*E[Pp]?\\s*(\\d{1,5})")

    /** xmltv_ns counts from zero: `1.4.0/1` is season 2, episode 5. */
    fun fromXmltvNs(value: String): String? {
        val parts = value.split('.')
        fun part(i: Int) = parts.getOrNull(i)?.substringBefore('/')?.trim()?.toIntOrNull()?.plus(1)
        val season = part(0); val episode = part(1)
        return when {
            season != null && episode != null -> "S$season E$episode"
            episode != null -> "E$episode"
            season != null -> "S$season"
            else -> null
        }
    }

    fun fromOnScreen(value: String): String? = if (value.none { it in '0'..'9' } || !value.contains('e', true)) null else onScreen.find(value)?.let { "S${it.groupValues[1].toInt()} E${it.groupValues[2].toInt()}" }
}
