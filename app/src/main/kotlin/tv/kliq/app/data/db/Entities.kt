package tv.kliq.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import tv.kliq.core.category.Category
import tv.kliq.core.epg.MatchMethod

enum class PlaylistType { M3U_URL, M3U_FILE, XTREAM }
enum class SourceKind { REGISTRY, PLAYLIST, CUSTOM }

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: PlaylistType,
    /** Address and account, encrypted with a key held by the Android Keystore. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val secret: ByteArray,
    /** Host only, for display. */
    val host: String,
    val enabled: Boolean = true,
    val position: Int = 0,
    /** 0 turns automatic refresh off. */
    val refreshHours: Int = 24,
    val lastSuccess: Long? = null,
    val lastAttempt: Long? = null,
    val lastError: String? = null,
    val channelCount: Int = 0,
    /** Movies and episodes seen among the channels of an M3U playlist. The column keeps the name it had when they were left out. */
    @ColumnInfo(name = "onDemandSkipped") val onDemand: Int = 0,
    val expiresAt: Long? = null,
    /** Movies and series load after the channels and may fail by themselves. */
    val vodSuccess: Long? = null,
    val vodAttempt: Long? = null,
    val vodError: String? = null,
    @ColumnInfo(defaultValue = "0") val movieCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val seriesCount: Int = 0,
)

@Entity(
    tableName = "channels",
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId", "key", unique = true), Index("playlistId", "present", "position"), Index("groupTitle"), Index("category"), Index("country")],
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    /** Stable across refreshes. See ChannelIdentity. */
    val key: String,
    val name: String,
    /** Account details are replaced by placeholders before this is written. */
    val url: String,
    val providerId: String? = null,
    val logo: String? = null,
    val groupTitle: String? = null,
    val number: Int? = null,
    val country: String? = null,
    val category: Category? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val radio: Boolean = false,
    val position: Int = 0,
    val addedAt: Long = 0,
    /** False once a refresh no longer lists the channel. Kept only while it has customizations. */
    val present: Boolean = true,
)

/** Everything a person changed about a channel. Playlist refreshes never write to this table. */
@Entity(tableName = "channel_prefs", foreignKeys = [ForeignKey(ChannelEntity::class, ["id"], ["channelId"], onDelete = ForeignKey.CASCADE)], indices = [Index("favorite")])
data class ChannelPrefsEntity(
    @PrimaryKey val channelId: Long,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    val favoritePosition: Int? = null,
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false,
    val customName: String? = null,
    val customLogo: String? = null,
    val customPosition: Int? = null,
    val countryOverride: String? = null,
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
)

@Entity(tableName = "watch_history", foreignKeys = [ForeignKey(ChannelEntity::class, ["id"], ["channelId"], onDelete = ForeignKey.CASCADE)], indices = [Index("lastWatched")])
data class WatchEntity(@PrimaryKey val channelId: Long, val lastWatched: Long, val totalSeconds: Long = 0)

@Entity(tableName = "custom_groups")
data class CustomGroupEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val position: Int = 0)

@Entity(
    tableName = "custom_group_members", primaryKeys = ["groupId", "channelId"], indices = [Index("channelId")],
    foreignKeys = [
        ForeignKey(CustomGroupEntity::class, ["id"], ["groupId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ChannelEntity::class, ["id"], ["channelId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class CustomGroupMemberEntity(val groupId: Long, val channelId: Long, val position: Int = 0)

@Entity(tableName = "epg_sources", foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)], indices = [Index("playlistId"), Index("registryId", unique = true)])
data class EpgSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: SourceKind,
    val registryId: String? = null,
    val playlistId: Long? = null,
    val name: String,
    /** Encrypted, because a provider's guide address carries the account. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val secret: ByteArray,
    val host: String,
    val countries: String = "",
    val enabled: Boolean = true,
    /** Lower wins when two sources list the same channel. */
    val priority: Int = 100,
    val intervalHours: Int = 24,
    val lastSuccess: Long? = null,
    val lastAttempt: Long? = null,
    val failures: Int = 0,
    val lastError: String? = null,
    val programmeCount: Int = 0,
    val matchedCount: Int = 0,
    val etag: String? = null,
    val lastModified: String? = null,
)

@Entity(tableName = "epg_channels", foreignKeys = [ForeignKey(EpgSourceEntity::class, ["id"], ["sourceId"], onDelete = ForeignKey.CASCADE)], indices = [Index("sourceId", "xmltvId", unique = true)])
data class EpgChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val xmltvId: String,
    val name: String,
    /** Alternative display names, one per line. */
    val altNames: String = "",
    val icon: String? = null,
    val country: String? = null,
)

@Entity(
    tableName = "epg_matches", indices = [Index("epgChannelId")],
    foreignKeys = [
        ForeignKey(ChannelEntity::class, ["id"], ["channelId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(EpgChannelEntity::class, ["id"], ["epgChannelId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class EpgMatchEntity(@PrimaryKey val channelId: Long, val epgChannelId: Long, val method: MatchMethod, val score: Double)

@Entity(tableName = "programmes", foreignKeys = [ForeignKey(EpgChannelEntity::class, ["id"], ["epgChannelId"], onDelete = ForeignKey.CASCADE)], indices = [Index("epgChannelId", "start", unique = true), Index("stop")])
data class ProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epgChannelId: Long,
    val start: Long,
    val stop: Long,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    val category: String? = null,
    val episode: String? = null,
    val artwork: String? = null,
)

@Fts4(contentEntity = ChannelEntity::class, tokenizer = "unicode61")
@Entity(tableName = "channels_fts")
data class ChannelFts(val name: String, val groupTitle: String?)

@Fts4(contentEntity = ProgrammeEntity::class, tokenizer = "unicode61")
@Entity(tableName = "programmes_fts")
data class ProgrammeFts(val title: String)

@Entity(tableName = "recent_searches")
data class RecentSearchEntity(@PrimaryKey val query: String, val searchedAt: Long)

/** The columns a list row needs, with a person's changes already applied. */
data class ChannelRow(
    val id: Long,
    val name: String,
    val logo: String?,
    val number: Int?,
    val groupTitle: String?,
    val favorite: Boolean,
    val epgChannelId: Long?,
)

data class ProgrammeRow(
    val id: Long, val epgChannelId: Long, val start: Long, val stop: Long, val title: String, val subtitle: String?,
    val category: String?, val episode: String?,
)

data class GroupCount(val name: String, val count: Int)
data class CountryCount(val country: String, val count: Int)
data class CategoryCount(val category: Category, val count: Int)
data class ChannelMatchInput(val id: Long, val name: String, val tvgId: String?, val tvgName: String?, val country: String?, val playlistId: Long)
data class ProgrammeHit(val programmeId: Long, val title: String, val start: Long, val stop: Long, val channelId: Long, val channelName: String, val logo: String?)
