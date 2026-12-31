package tv.kliq.app.data

import androidx.room.withTransaction
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.db.PlaylistEntity
import tv.kliq.app.data.db.VodCategoryEntity
import tv.kliq.app.data.db.VodEpisodeEntity
import tv.kliq.app.data.db.VodInsert
import tv.kliq.app.data.db.VodItemEntity
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.data.net.Problem
import tv.kliq.core.category.ChannelCountry
import tv.kliq.core.epg.XmltvParser
import tv.kliq.core.playlist.M3uParser
import tv.kliq.core.security.CredentialMask
import tv.kliq.core.vod.VodKind
import tv.kliq.core.vod.VodTitles
import tv.kliq.core.xtream.XtreamDecoder
import tv.kliq.core.xtream.XtreamEndpoints
import tv.kliq.core.xtream.XtreamTitle

/**
 * Brings in a provider's movies and series. Libraries reach a hundred thousand titles, so this runs
 * after the channels, reads one title at a time, and writes only what changed. Plots, casts and
 * episodes load when somebody opens a title.
 */
class VodImport(private val db: KliqDatabase, private val downloader: Downloader, private val clock: () -> Long) {

    suspend fun xtream(playlist: PlaylistEntity, endpoints: XtreamEndpoints) {
        var problem: Exception? = null
        for (kind in VodKind.entries) {
            // Movies failing must not cost anyone their series.
            try { xtreamKind(playlist, endpoints, kind) } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { problem = problem ?: e }
        }
        problem?.let { throw it }
        db.vod().purgeAbsent(playlist.id)
    }

    private suspend fun xtreamKind(playlist: PlaylistEntity, endpoints: XtreamEndpoints, kind: VodKind) {
        val movies = kind == VodKind.MOVIE
        val categories = downloader.open(if (movies) endpoints.movieCategories else endpoints.seriesCategories) { XtreamDecoder.categories(it) }
        val writer = Writer(playlist, kind); writer.begin()
        for (c in categories) writer.category(c.id, c.name)
        suspend fun load(category: String?) {
            val download = downloader.toFile(if (movies) endpoints.movies(category) else endpoints.series(category))
            try { download.file!!.inputStream().buffered(32 * 1024).use { input -> for (t in if (movies) XtreamDecoder.movies(input) else XtreamDecoder.series(input)) { coroutineContext.ensureActive(); writer.add(t, category) } } } finally { download.file?.delete() }
        }
        val whole = try { load(null); null } catch (e: FriendlyException) { e } catch (e: java.io.IOException) { e }
        // Some servers give up on the full list, or answer it with nothing, but send single categories.
        if ((whole != null || writer.total == 0) && categories.isNotEmpty()) for (c in categories) load(c.id) else if (whole != null) throw whole
        writer.finish()
    }

    suspend fun m3u(playlist: PlaylistEntity, address: String, raw: InputStream, mask: CredentialMask?) {
        val movies = Writer(playlist, VodKind.MOVIE); val series = Writer(playlist, VodKind.SERIES)
        movies.begin(); series.begin(); db.vod().deleteEpisodesOf(playlist.id)
        XmltvParser.maybeGunzip(raw).reader().use { reader ->
            M3uParser.parse(reader, address, onDemandEntry = { e ->
                // The parser calls back on this IO thread.
                runBlocking {
                    val url = mask?.mask(e.url) ?: e.url; val poster = e.logo?.let { mask?.mask(it) ?: it }
                    val episode = VodTitles.episode(e.name)
                    if (episode != null) series.addEpisode(episode.show, episode.season, episode.number, episode.title, url, poster, e.group, e.userAgent, e.referrer)
                    else movies.add(e.name, null, url, null, poster, e.group?.let { movies.category(it, it) }, null, null, 0, e.userAgent, e.referrer)
                }
            }) {}
        }
        movies.finish(); series.finish(); db.vod().purgeAbsent(playlist.id)
    }

    private inner class Writer(private val playlist: PlaylistEntity, private val kind: VodKind) {
        private val dao = db.vod()
        private val existing = HashMap<String, Known>()
        private val categories = HashMap<String, VodCategoryEntity>(); private val seen = LinkedHashSet<String>()
        private val inserts = ArrayList<VodItemEntity>(BATCH); private val updates = ArrayList<VodItemEntity>(BATCH); private val episodes = ArrayList<VodEpisodeEntity>(BATCH)
        private val written = HashSet<String>(); private val shows = HashMap<String, Long>(); private val episodeKeys = HashSet<String>()
        private val now = clock()
        var total = 0; private set

        suspend fun begin() {
            dao.categories(playlist.id).filter { it.kind == kind }.forEach { categories[it.providerKey] = it }
            var after = 0L
            while (true) { val page = dao.pageOf(playlist.id, kind, after, 500); if (page.isEmpty()) break; page.forEach { existing[it.key] = Known(it.id, it.addedAt, it.hashCode()) }; after = page.last().id }
        }

        suspend fun category(key: String, name: String): VodCategoryEntity {
            val old = categories[key]; if (!seen.add(key)) return old!!
            val row = VodCategoryEntity(old?.id ?: 0, playlist.id, kind, key, name, ChannelCountry.ofGroup(name), VodTitles.isAdult(name), seen.size, old?.count ?: 0)
            val saved = if (old == null) row.copy(id = dao.insertCategory(row)) else row.also { if (it != old) dao.updateCategory(it) }
            categories[key] = saved
            return saved
        }

        suspend fun add(t: XtreamTitle, asked: String?) = add(t.name, t.id, null, t.extension, t.poster, (t.categoryId ?: asked)?.takeIf(seen::contains)?.let(categories::get), t.year, t.rating, t.addedAt, null, null, t.adult)

        suspend fun add(name: String, providerId: String?, url: String?, extension: String?, poster: String?, category: VodCategoryEntity?, year: Int?, rating: Float?, addedAt: Long, userAgent: String?, referrer: String?, adult: Boolean = false): Boolean {
            val key = if (providerId != null) "p:$providerId" else "n:${name.trim().lowercase()}"
            if (!written.add(key)) return false
            val known = existing.remove(key); val title = VodTitles.parse(name, category?.country)
            val row = VodItemEntity(known?.id ?: 0, playlist.id, kind, key, title.title, providerId, url, extension, poster, category?.id, title.country, year ?: title.year, rating, adult || category?.adult == true, addedAt.takeIf { it > 0 } ?: known?.addedAt ?: now, true, userAgent, referrer)
            if (known == null) inserts += row else if (known.content != row.hashCode()) updates += row
            total++
            if (inserts.size + updates.size >= BATCH) flush()
            // The first screenful appears while the rest is still coming in.
            if (total == FIRST_LOOK) { flush(); dao.countCategories(playlist.id, kind) }
            return true
        }

        suspend fun addEpisode(show: String, season: Int, number: Int, title: String?, url: String, image: String?, group: String?, userAgent: String?, referrer: String?) {
            val name = show.lowercase()
            val id = shows[name] ?: run {
                val key = "n:$name"; val old = existing[key]?.id
                add(show, null, null, null, image, group?.let { category(it, it) }, null, null, 0, userAgent, referrer); flush()
                (old ?: dao.idOf(playlist.id, kind, key)!!).also { shows[name] = it }
            }
            var key = "${season}x$number"; var copy = 2
            while (!episodeKeys.add("$id/$key")) key = "${season}x$number#${copy++}"
            episodes += VodEpisodeEntity(itemId = id, key = key, season = season, number = number, title = title, url = url, image = image)
            if (episodes.size >= BATCH) flush()
        }

        private suspend fun flush() {
            if (inserts.isEmpty() && updates.isEmpty() && episodes.isEmpty()) return
            db.withTransaction { if (inserts.isNotEmpty()) VodInsert.run(db, inserts); if (updates.isNotEmpty()) dao.update(updates); if (episodes.isNotEmpty()) dao.insertEpisodes(episodes) }
            inserts.clear(); updates.clear(); episodes.clear()
        }

        suspend fun finish() = db.withTransaction {
            flush()
            existing.values.map { it.id }.chunked(500).forEach { dao.markAbsent(it) }
            categories.filterKeys { it !in seen }.values.map { it.id }.chunked(500).forEach { dao.deleteCategories(it) }
            dao.countCategories(playlist.id, kind)
        }
    }

    companion object { private const val BATCH = 400; private const val FIRST_LOOK = 1_200 }
}
