package tv.kliq.core.playlist

import java.io.BufferedReader
import java.io.Reader

/** One playable entry of an M3U playlist. */
data class M3uEntry(
    val name: String,
    val url: String,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val logo: String? = null,
    val group: String? = null,
    val number: Int? = null,
    val country: String? = null,
    val language: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val radio: Boolean = false,
)

data class M3uSummary(
    val channels: Int,
    /** Movie and episode files, handed to their own callback. */
    val onDemand: Int,
    val invalidSkipped: Int,
    /** Guide addresses the provider declared in the playlist header. */
    val epgUrls: List<String>,
)

class NotAPlaylistException(message: String) : Exception(message)

/**
 * Streaming M3U parser. Reads one line at a time and hands each entry to [parse]'s callback,
 * so memory use does not depend on playlist size.
 */
object M3uParser {
    private const val MAX_LINE = 64 * 1024
    // Plain string checks, because regexes are slow on Android and these run for every line.
    private val onDemandExtensions = listOf(".mp4", ".mkv", ".avi", ".mov", ".wmv", ".flv", ".m4v")
    private val schemes = listOf("http://", "https://", "rtmp://", "rtmps://", "rtsp://", "rtp://", "udp://")

    fun parse(reader: Reader, sourceUrl: String? = null, onDemandEntry: ((M3uEntry) -> Unit)? = null, onEntry: (M3uEntry) -> Unit): M3uSummary {
        val input = reader as? BufferedReader ?: BufferedReader(reader, 32 * 1024)
        var channels = 0
        var onDemand = 0
        var invalid = 0
        var sawHeader = false
        var sawExtinf = false
        val epgUrls = LinkedHashSet<String>()

        var pending: ExtInf? = null
        var stickyGroup: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        var lineNumber = 0

        fun reset() { pending = null; userAgent = null; referrer = null }

        while (true) {
            val raw = input.readLine() ?: break
            lineNumber++
            val line = (if (lineNumber == 1) raw.removePrefix("\uFEFF") else raw).trim()
            if (line.isEmpty() || line.length > MAX_LINE) continue

            if (lineNumber <= 5 && !sawHeader && (line.startsWith("<!doctype", true) || line.startsWith("<html", true) || line.startsWith("{"))) {
                throw NotAPlaylistException("The address returned a web page, not a playlist.")
            }

            when {
                line.startsWith("#EXTM3U", true) -> {
                    sawHeader = true
                    val attributes = parseAttributes(line, 7).first
                    for (key in EPG_KEYS) attributes[key]?.split(',')
                        ?.map(String::trim)
                        ?.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
                        ?.let(epgUrls::addAll)
                }
                line.startsWith("#EXTINF", true) -> { reset(); sawExtinf = true; pending = parseExtInf(line) }
                line.startsWith("#EXTGRP:", true) -> stickyGroup = line.substring(8).trim().ifEmpty { null }
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val option = line.substring(11)
                    when (option.substringBefore('=').trim().lowercase()) {
                        "http-user-agent" -> userAgent = option.substringAfter('=').trim().ifEmpty { null }
                        "http-referrer", "http-referer" -> referrer = option.substringAfter('=').trim().ifEmpty { null }
                    }
                }
                // The address is itself an HLS stream, not a channel list. Offer it as a single channel.
                !sawExtinf && (line.startsWith("#EXT-X-STREAM-INF", true) || line.startsWith("#EXT-X-TARGETDURATION", true)) -> {
                    val url = sourceUrl ?: throw NotAPlaylistException("This file is a single stream without an address.")
                    onEntry(M3uEntry(name = singleStreamName(url), url = url))
                    return M3uSummary(1, 0, 0, emptyList())
                }
                line.startsWith("#") -> Unit
                else -> {
                    val (url, headers) = splitHeaders(line)
                    val info = pending
                    when {
                        !isPlayable(url) -> if (sawHeader || info != null) invalid++
                        isOnDemand(url) && onDemandEntry == null -> onDemand++
                        else -> {
                            val movie = isOnDemand(url)
                            val a = info?.attributes.orEmpty()
                            val name = info?.title?.ifEmpty { null } ?: a["tvg-name"]?.ifEmpty { null } ?: singleStreamName(url)
                            (if (movie) onDemandEntry!! else onEntry)(
                                M3uEntry(
                                    name = name.take(300),
                                    url = url,
                                    tvgId = a.text("tvg-id"),
                                    tvgName = a.text("tvg-name"),
                                    logo = (a.text("tvg-logo") ?: a.text("logo"))?.takeIf { it.startsWith("http", true) },
                                    group = (a.text("group-title") ?: stickyGroup)?.substringBefore(';')?.trim()?.ifEmpty { null },
                                    number = (a.text("tvg-chno") ?: a.text("channel-number"))?.substringBefore('.')?.toIntOrNull(),
                                    country = a.text("tvg-country"),
                                    language = a.text("tvg-language"),
                                    userAgent = headers["user-agent"] ?: userAgent ?: a.text("user-agent"),
                                    referrer = headers["referer"] ?: headers["referrer"] ?: referrer,
                                    radio = a["radio"].equals("true", true),
                                ),
                            )
                            if (movie) onDemand++ else channels++
                        }
                    }
                    reset()
                }
            }
        }
        if (channels == 0 && onDemand == 0 && !sawHeader && !sawExtinf) {
            throw NotAPlaylistException("No channels were found. Check that this is an M3U playlist.")
        }
        return M3uSummary(channels, onDemand, invalid, epgUrls.toList())
    }

    private val EPG_KEYS = listOf("x-tvg-url", "url-tvg", "tvg-url")

    private class ExtInf(val attributes: Map<String, String>, val title: String)

    private fun Map<String, String>.text(key: String) = this[key]?.trim()?.ifEmpty { null }

    private fun parseExtInf(line: String): ExtInf {
        val start = line.indexOf(':') + 1
        val (attributes, end) = parseAttributes(line, if (start == 0) 7 else start)
        return ExtInf(attributes, if (end < line.length) line.substring(end + 1).trim() else "")
    }

    /**
     * Reads `key="value"` pairs from [from] until the comma that begins the title.
     * Commas inside quotes belong to the value. Returns the attributes and that comma's index.
     */
    internal fun parseAttributes(line: String, from: Int): Pair<Map<String, String>, Int> {
        val out = HashMap<String, String>(8)
        var i = from
        while (i < line.length) {
            val c = line[i]
            if (c == ',') return out to i
            if (c.isWhitespace()) { i++; continue }
            val keyStart = i
            while (i < line.length && line[i] != '=' && line[i] != ',' && !line[i].isWhitespace()) i++
            if (i >= line.length || line[i] != '=') continue
            val key = line.substring(keyStart, i).lowercase()
            i++
            if (i < line.length && (line[i] == '"' || line[i] == '\'')) {
                val quote = line[i]
                val close = line.indexOf(quote, i + 1)
                if (close < 0) {
                    // Unterminated quote: fall back to the last comma so the title survives.
                    val comma = line.lastIndexOf(',')
                    out[key] = line.substring(i + 1, if (comma > i) comma else line.length)
                    return out to (if (comma > i) comma else line.length)
                }
                out[key] = line.substring(i + 1, close)
                i = close + 1
            } else {
                val valueStart = i
                while (i < line.length && line[i] != ',' && !line[i].isWhitespace()) i++
                out[key] = line.substring(valueStart, i)
            }
        }
        return out to line.length
    }

    /** Splits the Kodi-style `url|User-Agent=x&Referer=y` suffix. */
    private fun splitHeaders(line: String): Pair<String, Map<String, String>> {
        val bar = line.indexOf('|')
        if (bar < 0) return line.replace(" ", "%20") to emptyMap()
        val headers = line.substring(bar + 1).split('&').mapNotNull {
            val eq = it.indexOf('=')
            if (eq <= 0) null else it.substring(0, eq).trim().lowercase() to decode(it.substring(eq + 1).trim())
        }.toMap()
        return line.substring(0, bar).trim().replace(" ", "%20") to headers
    }

    private fun decode(value: String) = runCatching { java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

    private fun isPlayable(url: String) = schemes.any { url.length > it.length && url.startsWith(it, true) } && url.none(Char::isWhitespace)

    private fun isOnDemand(url: String): Boolean {
        if (url.contains("/movie/", true) || url.contains("/series/", true)) return true
        val path = url.substringBefore('?')
        return onDemandExtensions.any { path.endsWith(it, true) }
    }

    private fun singleStreamName(url: String): String {
        val path = url.substringBefore('?').trimEnd('/')
        return path.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Channel" }
    }
}
