package tv.kliq.app.data

import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import tv.kliq.app.data.db.ChannelEntity
import tv.kliq.app.data.db.ChannelPrefsEntity
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.CustomGroupEntity
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.db.ProgrammeEntity
import tv.kliq.app.data.db.ProgrammeHit
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.data.db.RecentSearchEntity
import tv.kliq.core.category.Category
import tv.kliq.core.search.SearchQuery

/** What a channel list is limited to. [key] is stored in settings, so keep it stable. */
sealed class ChannelFilter(val key: String) {
    data object All : ChannelFilter("all")
    data object Favorites : ChannelFilter("favorites")
    data object Recent : ChannelFilter("recent")
    data object Added : ChannelFilter("added")
    data object Hidden : ChannelFilter("hidden")
    data class Standard(val category: Category) : ChannelFilter("category:${category.name}")
    data class InCountry(val code: String) : ChannelFilter("country:$code")
    data class Group(val name: String) : ChannelFilter("group:$name")
    data class Custom(val id: Long) : ChannelFilter("custom:$id")
    data class Playlist(val id: Long) : ChannelFilter("playlist:$id")

    companion object {
        fun parse(key: String): ChannelFilter {
            val value = key.substringAfter(':', "")
            return when (key.substringBefore(':')) {
                "favorites" -> Favorites; "recent" -> Recent; "added" -> Added; "hidden" -> Hidden
                "category" -> Category.entries.find { it.name == value }?.let(::Standard) ?: All
                "country" -> InCountry(value); "group" -> Group(value)
                "custom" -> value.toLongOrNull()?.let(::Custom) ?: All; "playlist" -> value.toLongOrNull()?.let(::Playlist) ?: All
                else -> All
            }
        }
    }
}

data class NowNext(val now: ProgrammeRow?, val next: ProgrammeRow?)
data class SearchResults(val channels: List<ChannelRow>, val onNow: List<ProgrammeHit>, val later: List<ProgrammeHit>) { val isEmpty get() = channels.isEmpty() && onNow.isEmpty() && later.isEmpty() }

/** @param limit the countries lists are limited to. An empty set means no limit. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelRepository(private val db: KliqDatabase, private val limit: Flow<Set<String>> = flowOf(emptySet()), private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.channels()

    /** A new number after every write to the tables behind the lists, and when the countries change. */
    val changes: Flow<Int> = combine(dao.observeChanges(), limit) { _, _ -> }.runningFold(0) { n, _ -> n + 1 }.drop(1)
    val count: Flow<Int> = dao.observeCount()
    val groups = limit.flatMapLatest { dao.observeGroups(it.isEmpty(), it) }
    val countries = limit.flatMapLatest { dao.observeCountries(it.isEmpty(), it) }
    val categories = limit.flatMapLatest { dao.observeCategories(it.isEmpty(), it) }
    /** How many channels are left out because of their country. */
    val leftOut = limit.flatMapLatest { dao.observeLeftOut(it.isEmpty(), it) }
    val favoriteCount = dao.observeFavoriteCount()
    val historyCount = dao.observeHistoryCount()
    val customGroups = db.groups().observeAll()

    /**
     * Ordered ids for a filter. Ids alone cost 8 bytes each, so a list of any length can be held
     * and jumped around in, while full rows are loaded only for what is on screen.
     */
    suspend fun ids(filter: ChannelFilter, most: Int = Int.MAX_VALUE): LongArray {
        val args = ArrayList<Any>()
        val joins = StringBuilder(" JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id")
        var where = "c.present = 1 AND l.enabled = 1 AND COALESCE(p.hidden, 0) = 0"
        var order = "l.position, l.id, COALESCE(p.customPosition, c.position), c.position"
        when (filter) {
            ChannelFilter.All -> Unit
            ChannelFilter.Favorites -> { where += " AND p.favorite = 1"; order = "p.favoritePosition" }
            ChannelFilter.Recent -> { joins.append(" JOIN watch_history h ON h.channelId = c.id"); order = "h.lastWatched DESC" }
            // The first import is not news. Only channels that turned up in a later refresh count.
            ChannelFilter.Added -> { joins.append(" JOIN (SELECT playlistId, MIN(addedAt) AS at FROM channels GROUP BY playlistId) first ON first.playlistId = c.playlistId"); where += " AND c.addedAt > first.at + 60000 AND c.addedAt > ?"; args += clock() - 14 * 86_400_000L; order = "c.addedAt DESC, c.position" }
            ChannelFilter.Hidden -> where = "c.present = 1 AND l.enabled = 1 AND p.hidden = 1"
            is ChannelFilter.Standard -> { where += " AND c.category = ?"; args += filter.category.name }
            is ChannelFilter.InCountry -> { where += " AND COALESCE(p.countryOverride, c.country) = ?"; args += filter.code }
            is ChannelFilter.Group -> { where += " AND c.groupTitle = ?"; args += filter.name }
            is ChannelFilter.Custom -> { joins.append(" JOIN custom_group_members g ON g.channelId = c.id"); where += " AND g.groupId = ?"; args += filter.id; order = "g.position" }
            is ChannelFilter.Playlist -> { where += " AND c.playlistId = ?"; args += filter.id }
        }
        // What someone put together or asked for by name shows in full.
        val countries = if (filter is ChannelFilter.InCountry || filter is ChannelFilter.Custom || filter == ChannelFilter.Favorites || filter == ChannelFilter.Hidden) emptySet() else limit.first()
        if (countries.isNotEmpty()) { where += " AND (COALESCE(p.countryOverride, c.country) IS NULL OR COALESCE(p.countryOverride, c.country) IN (${countries.joinToString { "?" }}) OR p.favorite = 1)"; args.addAll(countries) }
        args += most
        return dao.ids(SimpleSQLiteQuery("SELECT c.id FROM channels c$joins WHERE $where ORDER BY $order LIMIT ?", args.toTypedArray())).toLongArray()
    }

    /** Rows in the order asked for. */
    suspend fun rows(ids: List<Long>): List<ChannelRow> {
        if (ids.isEmpty()) return emptyList()
        val found = ids.chunked(500).flatMap { dao.rows(it) }.associateBy { it.id }
        return ids.mapNotNull(found::get)
    }

    suspend fun nowNext(epgChannels: Collection<Long>, at: Long = clock()): Map<Long, NowNext> {
        if (epgChannels.isEmpty()) return emptyMap()
        return epgChannels.distinct().chunked(500).flatMap { db.epg().programmes(it, at, at + 12 * 3_600_000L) }.groupBy { it.epgChannelId }.mapValues { (_, items) ->
            val now = items.firstOrNull { at in it.start until it.stop }
            NowNext(now, items.firstOrNull { it.start > at && it !== now })
        }
    }

    suspend fun programmes(epgChannels: Collection<Long>, from: Long, until: Long): Map<Long, List<ProgrammeRow>> =
        if (epgChannels.isEmpty()) emptyMap() else db.epg().programmes(epgChannels.distinct(), from, until).groupBy { it.epgChannelId }

    suspend fun programme(id: Long): ProgrammeEntity? = db.epg().programme(id)
    suspend fun upcoming(epgChannel: Long, limit: Int = 8): List<ProgrammeEntity> = db.epg().upcoming(epgChannel, clock(), limit)

    suspend fun channel(id: Long): ChannelEntity? = dao.get(id)
    suspend fun byNumber(number: Int): Long? = limit.first().let { dao.byNumber(number, it.isEmpty(), it) }
    suspend fun row(id: Long): ChannelRow? = dao.rows(listOf(id)).firstOrNull()
    suspend fun prefs(id: Long): ChannelPrefsEntity = dao.prefs(id) ?: ChannelPrefsEntity(id)
    suspend fun savePrefs(prefs: ChannelPrefsEntity) = dao.savePrefs(prefs)
    suspend fun setFavorite(id: Long, favorite: Boolean) = dao.setFavorite(id, favorite)
    suspend fun setHidden(id: Long, hidden: Boolean) = dao.savePrefs(prefs(id).copy(hidden = hidden))
    suspend fun reorderFavorites(ids: List<Long>) = dao.reorderFavorites(ids)
    suspend fun reorderGroup(group: Long, ids: List<Long>) = db.groups().reorder(group, ids)
    /** Moves a channel within its playlist. Null puts it back where the playlist has it. */
    suspend fun place(id: Long, top: Boolean?) {
        val channel = dao.get(id) ?: return
        val position = when (top) { null -> null; true -> (dao.firstPosition(channel.playlistId) ?: 0) - 1; false -> (dao.lastPosition(channel.playlistId) ?: 0) + 1 }
        dao.savePrefs(prefs(id).copy(customPosition = position))
    }
    suspend fun recordWatch(id: Long, seconds: Long) = dao.recordWatch(id, clock(), seconds)
    suspend fun clearHistory() = dao.clearHistory()

    suspend fun createGroup(name: String): Long = db.groups().insert(CustomGroupEntity(name = name.trim(), position = db.groups().count()))
    suspend fun renameGroup(id: Long, name: String) = db.groups().rename(id, name.trim())
    suspend fun deleteGroup(id: Long) = db.groups().delete(id)
    suspend fun setInGroup(group: Long, channel: Long, member: Boolean) = if (member) db.groups().add(group, channel) else db.groups().remove(group, channel)
    fun groupsOf(channel: Long): Flow<List<Long>> = db.groups().observeFor(channel)

    // Search

    val recentSearches: Flow<List<String>> = db.searches().observeRecent()

    suspend fun search(text: String): SearchResults = withContext(Dispatchers.IO) {
        val fts = SearchQuery.toFts(text) ?: return@withContext SearchResults(emptyList(), emptyList(), emptyList())
        val now = clock(); val countries = limit.first()
        val ids = (dao.searchCustomNames(text.trim()) + dao.search(fts, countries.isEmpty(), countries, 60)).distinct().take(60)
        val hits = db.epg().search(fts, now, countries.isEmpty(), countries, 60).distinctBy { it.channelId to it.start }
        SearchResults(rows(ids), hits.filter { it.start <= now }, hits.filter { it.start > now })
    }

    suspend fun rememberSearch(text: String) { SearchQuery.forHistory(text)?.let { db.searches().save(RecentSearchEntity(it, clock())); db.searches().trim() } }
    suspend fun forgetSearch(text: String) = db.searches().delete(text)
    suspend fun clearSearches() = db.searches().clear()
}
