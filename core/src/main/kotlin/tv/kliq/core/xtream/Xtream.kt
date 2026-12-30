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

    fun stream(id: String, extension: String = "ts") = "$base/live/$user/$pass/$id.$extension"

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

    private fun objects(input: InputStream): Sequence<JsonObject> =
        json.decodeToSequence<JsonElement>(input, DecodeSequenceMode.ARRAY_WRAPPED).mapNotNull { it as? JsonObject }

    private val rejected = XtreamLogin(XtreamStatus.REJECTED, null, null, null, emptyList())
    private fun JsonObject.string(key: String) = this[key]?.text()
    private fun JsonElement.text() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.ifEmpty { null }
}
