package tv.kliq.core.xtream

import java.io.InputStream
import java.net.URLEncoder
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence

data class XtreamAccount(val server: String, val username: String, val password: String)

enum class XtreamStatus { ACTIVE, EXPIRED, DISABLED, BANNED, REJECTED }

data class XtreamLogin(
    val status: XtreamStatus,
    /** Epoch milliseconds, or null for accounts without an end date. */
    val expiresAt: Long?,
    val maxConnections: Int?,
    val activeConnections: Int?,
    val formats: List<String>,
)

data class XtreamCategory(val id: String, val name: String)

data class XtreamStream(
    val id: String,
    val name: String,
    val number: Int?,
    val logo: String?,
    val epgId: String?,
    val categoryId: String?,
)

/** A movie or a series as the provider lists it. */
data class XtreamTitle(val id: String, val name: String, val poster: String?, val rating: Float?, val addedAt: Long, val categoryId: String?, val extension: String?, val year: Int?, val adult: Boolean)

/** What a details page shows. Everything is optional, because many providers leave most of it out. */
data class XtreamDetails(
    val plot: String? = null, val genre: String? = null, val cast: String? = null, val director: String? = null, val year: Int? = null, val rating: Float? = null,
    val seconds: Int? = null, val backdrop: String? = null, val poster: String? = null, val extension: String? = null,
)

data class XtreamEpisode(val id: String, val season: Int, val number: Int, val title: String?, val extension: String?, val seconds: Int?, val plot: String?, val image: String?)
data class XtreamSeriesInfo(val details: XtreamDetails, val episodes: List<XtreamEpisode>)

/** Builds Xtream Codes addresses. Results contain credentials, so never log them or save them. */
class XtreamEndpoints(account: XtreamAccount) {
    private val base = account.server.substringBefore('?').trimEnd('/')
        .removeSuffix("/player_api.php").removeSuffix("/get.php").removeSuffix("/xmltv.php").trimEnd('/')
    private val user = encode(account.username)
    private val pass = encode(account.password)

    val login = "$base/player_api.php?username=$user&password=$pass"
    val liveCategories = "$login&action=get_live_categories"
    val liveStreams = "$login&action=get_live_streams"
    val guide = "$base/xmltv.php?username=$user&password=$pass"

    val movieCategories = "$login&action=get_vod_categories"
    val seriesCategories = "$login&action=get_series_categories"

    fun stream(id: String, extension: String = "ts") = "$base/live/$user/$pass/$id.$extension"

    /** Every movie, or only those of one category for servers that cannot send them all at once. */
    fun movies(category: String? = null) = "$login&action=get_vod_streams${category?.let { "&category_id=${encode(it)}" }.orEmpty()}"
    fun series(category: String? = null) = "$login&action=get_series${category?.let { "&category_id=${encode(it)}" }.orEmpty()}"
    fun movieInfo(id: String) = "$login&action=get_vod_info&vod_id=${encode(id)}"
    fun seriesInfo(id: String) = "$login&action=get_series_info&series_id=${encode(id)}"
    fun movie(id: String, extension: String?) = "$base/movie/$user/$pass/$id.${extension ?: "mp4"}"
    fun episode(id: String, extension: String?) = "$base/series/$user/$pass/$id.${extension ?: "mp4"}"

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/**
 * Decodes Xtream responses. Panels disagree on types (numbers sent as strings, objects sent as
 * arrays, nulls anywhere), so fields are read leniently from JSON elements instead of strict DTOs.
 */
@OptIn(ExperimentalSerializationApi::class)
object XtreamDecoder {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun login(input: InputStream, now: Long): XtreamLogin {
        val root = json.decodeFromStream<JsonElement>(input) as? JsonObject ?: return rejected
        val user = root["user_info"] as? JsonObject ?: return rejected
        if (user.string("auth") == "0") return rejected
        val expires = user.string("exp_date")?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)
        val status = when (user.string("status")?.lowercase()) {
            null, "active", "trial" -> if (expires != null && expires < now) XtreamStatus.EXPIRED else XtreamStatus.ACTIVE
            "expired" -> XtreamStatus.EXPIRED
            "banned" -> XtreamStatus.BANNED
            "disabled" -> XtreamStatus.DISABLED
            else -> XtreamStatus.REJECTED
        }
        return XtreamLogin(
            status = status,
            expiresAt = expires,
            maxConnections = user.string("max_connections")?.toIntOrNull(),
            activeConnections = user.string("active_cons")?.toIntOrNull(),
            formats = (user["allowed_output_formats"] as? JsonArray)?.mapNotNull { it.text() }.orEmpty(),
        )
    }

    fun categories(input: InputStream): List<XtreamCategory> = objects(input).mapNotNull {
        XtreamCategory(it.string("category_id") ?: return@mapNotNull null, it.string("category_name") ?: return@mapNotNull null)
    }.toList()

    /** Lazily decodes one stream at a time. Consume it before closing [input]. */
    fun streams(input: InputStream): Sequence<XtreamStream> = objects(input).mapNotNull {
        val type = it.string("stream_type")
        if (type != null && type != "live" && type != "created_live" && type != "radio_streams") return@mapNotNull null
        XtreamStream(
            id = it.string("stream_id") ?: return@mapNotNull null,
            name = it.string("name") ?: return@mapNotNull null,
            number = it.string("num")?.toIntOrNull(),
            logo = it.string("stream_icon")?.takeIf { icon -> icon.startsWith("http", true) },
            epgId = it.string("epg_channel_id"),
            categoryId = it.string("category_id"),
        )
    }

    /** Lazily decodes movies. Consume it before closing [input]. */
    fun movies(input: InputStream): Sequence<XtreamTitle> = objects(input).mapNotNull { title(it, "stream_id", "stream_icon", "added") }

    /** Lazily decodes series. Consume it before closing [input]. */
    fun series(input: InputStream): Sequence<XtreamTitle> = objects(input).mapNotNull { title(it, "series_id", "cover", "last_modified") }

    private fun title(o: JsonObject, id: String, picture: String, added: String): XtreamTitle? = XtreamTitle(
        id = o.string(id) ?: return null, name = o.string("name") ?: o.string("title") ?: return null, poster = o.web(picture), rating = o.rating(),
        addedAt = (o.string(added)?.toLongOrNull() ?: 0) * 1000, categoryId = o.string("category_id") ?: (o["category_ids"] as? JsonArray)?.firstOrNull()?.text(),
        extension = o.extension(), year = o.year(), adult = o.string("is_adult") == "1",
    )

    fun movieInfo(input: InputStream): XtreamDetails {
        val root = json.decodeFromStream<JsonElement>(input) as? JsonObject ?: return XtreamDetails()
        // Panels send an empty list, not an empty object, when they know nothing.
        return details(root["info"] as? JsonObject).copy(extension = (root["movie_data"] as? JsonObject)?.extension())
    }

    fun seriesInfo(input: InputStream): XtreamSeriesInfo {
        val root = json.decodeFromStream<JsonElement>(input) as? JsonObject ?: return XtreamSeriesInfo(XtreamDetails(), emptyList())
        // Episodes come as {"1": [...]} by season, or as a list of lists.
        val seasons: List<Pair<Int?, JsonElement>> = when (val e = root["episodes"]) { is JsonObject -> e.map { it.key.toIntOrNull() to it.value }; is JsonArray -> e.map { null to it }; else -> emptyList() }
        val episodes = seasons.flatMap { (season, list) ->
            val items = when (list) { is JsonArray -> list; is JsonObject -> list.values; else -> emptyList() }
            items.mapNotNull { it as? JsonObject }.mapIndexedNotNull { i, o ->
                val info = o["info"] as? JsonObject
                XtreamEpisode(
                    id = o.string("id") ?: return@mapIndexedNotNull null, season = o.string("season")?.toIntOrNull() ?: season ?: 1, number = o.string("episode_num")?.toIntOrNull() ?: (i + 1),
                    title = o.string("title"), extension = o.extension(), seconds = info?.seconds(), plot = info?.string("plot"), image = info?.web("movie_image"),
                )
            }
        }
        return XtreamSeriesInfo(details(root["info"] as? JsonObject), episodes.distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.number })))
    }

    private fun details(o: JsonObject?): XtreamDetails = if (o == null) XtreamDetails() else XtreamDetails(
        plot = o.string("plot") ?: o.string("description"), genre = o.string("genre"), cast = o.string("cast") ?: o.string("actors"), director = o.string("director"), year = o.year(), rating = o.rating(), seconds = o.seconds(),
        backdrop = when (val b = o["backdrop_path"]) { is JsonArray -> b.firstNotNullOfOrNull { it.text()?.takeIf(::isWeb) }; else -> b?.text()?.takeIf(::isWeb) }, poster = o.web("movie_image") ?: o.web("cover_big") ?: o.web("cover"),
    )

    private fun isWeb(text: String) = text.startsWith("http", true)
    private fun JsonObject.web(key: String) = string(key)?.takeIf(::isWeb)
    /** Ends up in an address, so only a plain ending is believed. */
    private fun JsonObject.extension() = string("container_extension")?.lowercase()?.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
    private fun JsonObject.rating() = string("rating")?.toFloatOrNull()?.takeIf { it > 0 && it <= 10 }
    private fun JsonObject.year(): Int? = (string("year") ?: string("releaseDate") ?: string("release_date") ?: string("releasedate"))?.let { d -> d.split('-', '/', ' ', '.').firstNotNullOfOrNull { p -> p.toIntOrNull()?.takeIf { it in 1900..2100 } } }
    private fun JsonObject.seconds(): Int? = string("duration_secs")?.toIntOrNull()?.takeIf { it > 0 } ?: string("duration")?.split(':')?.takeIf { it.size == 3 }?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 3 }?.let { (h, m, s) -> h * 3600 + m * 60 + s }?.takeIf { it > 0 }

    private fun objects(input: InputStream): Sequence<JsonObject> =
        json.decodeToSequence<JsonElement>(input, DecodeSequenceMode.ARRAY_WRAPPED).mapNotNull { it as? JsonObject }

    private val rejected = XtreamLogin(XtreamStatus.REJECTED, null, null, null, emptyList())
    private fun JsonObject.string(key: String) = this[key]?.text()
    private fun JsonElement.text() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.ifEmpty { null }
}
