package tv.kliq.app.data

import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.db.PlaylistEntity
import tv.kliq.app.data.db.PlaylistType
import tv.kliq.app.data.db.VodCategoryEntity
import tv.kliq.app.data.db.VodEpisodeEntity
import tv.kliq.app.data.db.VodFavoriteEntity
import tv.kliq.app.data.db.VodItemEntity
import tv.kliq.app.data.db.VodProgressEntity
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.data.net.Problem
import tv.kliq.core.search.SearchQuery
import tv.kliq.core.vod.VodKind
import tv.kliq.core.xtream.XtreamDecoder
import tv.kliq.core.xtream.XtreamDetails

sealed interface VodFilter {
    data object All : VodFilter
    data object Favorites : VodFilter
    /** Started and not finished, newest first. */
    data object Watching : VodFilter
    data class InCategory(val id: Long) : VodFilter
}

enum class VodSort { NEWEST, TITLE, RATING }

/** @param limit the countries lists are limited to. An empty set means no limit. */
@OptIn(ExperimentalCoroutinesApi::class)
class VodRepository(private val db: KliqDatabase, private val playlists: PlaylistRepository, private val downloader: Downloader, private val limit: Flow<Set<String>> = flowOf(emptySet()), private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.vod()
    private val details = object : LinkedHashMap<Long, XtreamDetails>(16, 0.75f, true) { override fun removeEldestEntry(eldest: Map.Entry<Long, XtreamDetails>) = size > 24 }

    val changes: Flow<Long> = combine(dao.observeChanges(), limit) { changes, countries -> changes * 31 + countries.hashCode() }.distinctUntilChanged()
    fun categories(kind: VodKind): Flow<List<VodCategoryEntity>> = limit.flatMapLatest { dao.observeCategories(kind, it.isEmpty(), it) }.distinctUntilChanged()

    /** Ordered ids, which cost 8 bytes each, so a list of any length can be held and scrolled. [kind] is null for both. */
    suspend fun ids(kind: VodKind?, filter: VodFilter, sort: VodSort = VodSort.NEWEST, most: Int = Int.MAX_VALUE): LongArray {
        val args = ArrayList<Any>(); val joins = StringBuilder(); var where = "v.present = 1 AND l.enabled = 1"
        var order = when (sort) { VodSort.NEWEST -> "v.addedAt DESC, v.id"; VodSort.TITLE -> "v.title COLLATE NOCASE, v.id"; VodSort.RATING -> "v.rating DESC, v.id" }
        if (kind != null) { where += " AND v.kind = ?"; args += kind.name }
        when (filter) {
            VodFilter.All -> where += " AND v.adult = 0"
            VodFilter.Favorites -> { joins.append(" JOIN vod_favorites f ON f.itemId = v.id"); order = "f.addedAt DESC" }
            VodFilter.Watching -> { joins.append(" JOIN (SELECT itemId, finished, MAX(watchedAt) AS at FROM vod_progress GROUP BY itemId) p ON p.itemId = v.id"); where += " AND p.finished = 0"; order = "p.at DESC" }
            is VodFilter.InCategory -> { where += " AND v.categoryId = ?"; args += filter.id }
        }
        val countries = if (filter == VodFilter.Favorites || filter == VodFilter.Watching) emptySet() else limit.first()
        if (countries.isNotEmpty()) { where += " AND (v.country IS NULL OR v.country IN (${countries.joinToString { "?" }}))"; args.addAll(countries) }
        args += most
        return dao.ids(SimpleSQLiteQuery("SELECT v.id FROM vod_items v JOIN playlists l ON l.id = v.playlistId$joins WHERE $where ORDER BY $order LIMIT ?", args.toTypedArray())).toLongArray()
    }

    suspend fun search(text: String): List<VodRow> {
        val fts = SearchQuery.toFts(text) ?: return emptyList(); val countries = limit.first()
        val where = if (countries.isEmpty()) "" else " AND (v.country IS NULL OR v.country IN (${countries.joinToString { "?" }}))"
        return rows(dao.ids(SimpleSQLiteQuery("SELECT v.id FROM vod_fts JOIN vod_items v ON v.id = vod_fts.rowid JOIN playlists l ON l.id = v.playlistId WHERE vod_fts MATCH ? AND v.present = 1 AND l.enabled = 1 AND v.adult = 0$where LIMIT 40", (listOf(fts) + countries).toTypedArray())))
    }

    /** Rows in the order asked for. */
    suspend fun rows(ids: List<Long>): List<VodRow> {
        if (ids.isEmpty()) return emptyList()
        val found = ids.chunked(400).flatMap { dao.rows(it) }.associateBy { it.id }
        return ids.mapNotNull(found::get)
    }

    suspend fun row(id: Long) = rows(listOf(id)).firstOrNull()
    suspend fun item(id: Long): VodItemEntity? = dao.item(id)
    suspend fun category(id: Long): VodCategoryEntity? = dao.category(id)
    suspend fun episodes(id: Long): List<VodEpisodeEntity> = dao.episodes(id)
    suspend fun progress(id: Long): Map<String, VodProgressEntity> = dao.progress(id).associateBy { it.episodeKey }

    suspend fun setFavorite(id: Long, favorite: Boolean) = if (favorite) dao.saveFavorite(VodFavoriteEntity(id, clock())) else dao.removeFavorite(id)
    suspend fun forget(id: Long) = dao.forget(id)
    suspend fun clearHistory() = dao.forgetAll()

    /** Saves a place. The last few minutes count as the end, because few people sit through the credits. */
    suspend fun saveProgress(id: Long, episodeKey: String, positionMs: Long, durationMs: Long, next: String?) {
        val ended = durationMs > 0 && positionMs >= durationMs - (durationMs / 20).coerceAtMost(5 * 60_000L)
        val at = clock()
        dao.saveProgress(VodProgressEntity(id, episodeKey, if (ended) 0 else positionMs, durationMs, at, ended))
        // The next episode is what somebody comes back for.
        if (ended && next != null && progress(id)[next]?.let { !it.finished && it.positionMs > 0 } != true) dao.saveProgress(VodProgressEntity(id, next, 0, 0, at + 1))
    }

    suspend fun setWatched(id: Long, episodeKey: String, watched: Boolean) { val old = progress(id)[episodeKey]; dao.saveProgress(VodProgressEntity(id, episodeKey, 0, old?.durationMs ?: 0, old?.watchedAt ?: 1, watched)) }

    /** The provider's description. For a series this also brings its episodes up to date. Throws a [FriendlyException] when the provider does not answer. */
    suspend fun load(id: Long): XtreamDetails = withContext(Dispatchers.IO) {
        synchronized(details) { details[id] }?.let { return@withContext it }
        val item = dao.item(id) ?: return@withContext XtreamDetails(); val playlist = db.playlists().get(item.playlistId) ?: return@withContext XtreamDetails()
        if (playlist.type != PlaylistType.XTREAM) return@withContext XtreamDetails()
        val endpoints = playlists.endpoints(playlist)
        try {
            val found = if (item.kind == VodKind.MOVIE) downloader.open(endpoints.movieInfo(item.providerId!!)) { XtreamDecoder.movieInfo(it) }
            else downloader.open(endpoints.seriesInfo(item.providerId!!)) { XtreamDecoder.seriesInfo(it) }.let { info -> save(id, info.episodes); info.details }
            synchronized(details) { details[id] = found }
            found
        } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { throw FriendlyException(Problem.of(e)) }
    }

    private suspend fun save(id: Long, episodes: List<tv.kliq.core.xtream.XtreamEpisode>) {
        if (episodes.isEmpty()) return
        val seen = HashSet<String>()
        val rows = episodes.map { e ->
            var key = "${e.season}x${e.number}"; var copy = 2; while (!seen.add(key)) key = "${e.season}x${e.number}#${copy++}"
            VodEpisodeEntity(itemId = id, key = key, season = e.season, number = e.number, title = e.title, providerId = e.id, extension = e.extension, seconds = e.seconds, plot = e.plot, image = e.image)
        }
        if (rows != dao.episodes(id).map { it.copy(id = 0) }) dao.replaceEpisodes(id, rows)
    }

    /** What to open for a movie, or for one [episode] of a series. */
    suspend fun stream(id: Long, episode: VodEpisodeEntity?, startMs: Long): PlayableStream? = withContext(Dispatchers.IO) {
        val item = dao.item(id) ?: return@withContext null; val playlist: PlaylistEntity = db.playlists().get(item.playlistId) ?: return@withContext null
        val url = if (playlist.type == PlaylistType.XTREAM) playlists.endpoints(playlist).let { e -> if (episode == null) e.movie(item.providerId!!, item.extension) else e.episode(episode.providerId!!, episode.extension) }
        else playlists.unmask(playlist, (if (episode == null) item.url else episode.url) ?: return@withContext null)
        PlayableStream(id, item.title, url, null, item.userAgent, item.referrer, onDemand = true, startMs = startMs, key = episode?.key.orEmpty())
    }
}
