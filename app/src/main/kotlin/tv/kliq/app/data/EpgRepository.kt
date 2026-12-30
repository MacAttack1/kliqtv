package tv.kliq.app.data

import android.net.Uri
import android.util.Log
import android.util.Xml
import androidx.room.withTransaction
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import tv.kliq.app.data.db.EpgChannelEntity
import tv.kliq.app.data.db.EpgMatchEntity
import tv.kliq.app.data.db.EpgSourceEntity
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.db.ProgrammeEntity
import tv.kliq.app.data.db.SourceKind
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.data.net.Problem
import tv.kliq.core.epg.ChannelMatch
import tv.kliq.core.epg.ChannelMatcher
import tv.kliq.core.epg.ChannelNames
import tv.kliq.core.epg.GuideChannel
import tv.kliq.core.epg.MatchMethod
import tv.kliq.core.epg.RegistrySource
import tv.kliq.core.epg.SourceHealth
import tv.kliq.core.epg.SourceRegistry
import tv.kliq.core.epg.XmltvChannel
import tv.kliq.core.epg.XmltvHandler
import tv.kliq.core.epg.XmltvParser
import tv.kliq.core.epg.XmltvProgramme
import tv.kliq.core.security.AddressInput
import tv.kliq.core.security.Redactor

/** The registry shipped in the app, replaced by a newer downloaded one when there is one. */
class RegistryStore(private val bundled: () -> String, private val cache: File, private val url: String, private val downloader: Downloader) {
    @Volatile private var loaded: SourceRegistry? = null

    suspend fun current(): SourceRegistry = loaded ?: withContext(Dispatchers.IO) {
        val shipped = checkNotNull(SourceRegistry.parse(bundled())) { "Bundled guide registry is invalid" }
        SourceRegistry.newer(shipped, runCatching { cache.takeIf(File::exists)?.readText()?.let(SourceRegistry::parse) }.getOrNull()).also { loaded = it }
    }

    suspend fun update(): Unit = withContext(Dispatchers.IO) {
        val text = downloader.open(url) { it.readBytes().decodeToString() }
        val fetched = SourceRegistry.parse(text) ?: return@withContext
        if (fetched.revision > current().revision) {
            val temp = File(cache.path + ".tmp"); temp.writeText(text)
            if (temp.renameTo(cache)) loaded = fetched
        }
    }
}

class EpgRepository(
    private val db: KliqDatabase,
    private val secrets: SecretBox,
    private val downloader: Downloader,
    private val registry: RegistryStore,
    private val newParser: () -> XmlPullParser = { Xml.newPullParser() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.epg()
    private val lock = Mutex()
    private val refreshingState = MutableStateFlow<Long?>(null)

    val sources: Flow<List<EpgSourceEntity>> = dao.observeSources()
    /** Id of the source being refreshed now, for the settings screen. */
    val refreshing: StateFlow<Long?> = refreshingState

    suspend fun suggested(countries: Set<String>): List<RegistrySource> = registry.current().forCountries(countries)

    /**
     * Makes the registry sources match [ids]. Removing a country removes its sources and their
     * listings. Channels are never touched.
     */
    suspend fun chooseRegistrySources(ids: Set<String>) {
        val wanted = registry.current().sources.filter { it.id in ids }.associateBy { it.id }
        db.withTransaction {
            val current = dao.sources().filter { it.kind == SourceKind.REGISTRY }
            for (source in current) {
                val entry = wanted[source.registryId]
                if (entry == null) dao.deleteSource(source.id)
                // Pick up a moved address or changed ranking from a newer registry.
                else if (secrets.open(source.secret) != entry.url || source.priority != entry.priority && source.priority != PREFERRED) dao.updateSource(source.copy(secret = secrets.seal(entry.url), host = host(entry.url), priority = if (source.priority == PREFERRED) PREFERRED else entry.priority, etag = null, lastModified = null, lastAttempt = null))
            }
            for (entry in wanted.values) if (current.none { it.registryId == entry.id }) dao.insertSource(
                EpgSourceEntity(kind = SourceKind.REGISTRY, registryId = entry.id, name = entry.name, secret = secrets.seal(entry.url), host = host(entry.url), countries = entry.countries.joinToString(","), priority = entry.priority, intervalHours = entry.updateHours),
            )
        }
        rematch()
    }

    /** Keeps registry sources in step with a changed country selection, respecting ones already turned off. */
    suspend fun onCountriesChanged(old: Set<String>, new: Set<String>) {
        val current = dao.sources().mapNotNull { it.registryId }.toSet()
        val dropped = suggested(old).map { it.id }.toSet() - suggested(new).map { it.id }.toSet()
        val added = suggested(new - old).filter { it.recommended }.map { it.id }.toSet()
        chooseRegistrySources(current - dropped + added)
    }

    suspend fun addCustom(name: String, address: String): Long {
        val url = (AddressInput.normalize(address) as? AddressInput.Result.Valid)?.url ?: throw FriendlyException(Problem.HOST_NOT_FOUND)
        val id = dao.insertSource(EpgSourceEntity(kind = SourceKind.CUSTOM, name = name.ifBlank { host(url) }, secret = secrets.seal(url), host = host(url), priority = 5))
        try { refresh(id) } catch (e: Throwable) { withContext(kotlinx.coroutines.NonCancellable) { dao.deleteSource(id) }; throw e }
        return id
    }

    suspend fun remove(id: Long) { dao.deleteSource(id); rematch() }
    suspend fun setEnabled(id: Long, enabled: Boolean) { dao.setSourceEnabled(id, enabled); rematch(); if (enabled) runCatching { refresh(id) }.onFailure { if (it is CancellationException) throw it } }

    suspend fun setInterval(id: Long, hours: Int) = dao.setInterval(id, hours)
    suspend fun prefer(id: Long) { dao.setPriority(id, PREFERRED); rematch() }
    /** The guide entry a channel is linked to, for display. */
    suspend fun linked(channelId: Long): Pair<String, Boolean>? = dao.match(channelId)?.let { m -> dao.channelName(m.epgChannelId)?.let { it to (m.method == MatchMethod.MANUAL) } }

    suspend fun due(): List<EpgSourceEntity> = dao.sources().filter { it.enabled && clock() >= SourceHealth(it.lastSuccess, it.lastAttempt, it.failures).nextAttempt(it.intervalHours) }
    suspend fun enabledSources(): List<EpgSourceEntity> = dao.sources().filter { it.enabled }

    /** Downloads and imports one source. Listings already saved survive any failure. */
    suspend fun refresh(id: Long): Unit = withContext(Dispatchers.IO) {
        lock.withLock {
            val source = dao.source(id) ?: return@withLock
            refreshingState.value = id
            var file: File? = null
            try {
                val url = secrets.open(source.secret) ?: throw FriendlyException(Problem.LOCKED)
                // An unchanged file is only worth skipping while its listings are still in use here.
                val download = downloader.toFile(url, source.etag, source.lastModified)
                file = download.file
                if (file == null) dao.markUnchanged(id, clock())
                else {
                    val count = import(source, file)
                    dao.markSuccess(id, clock(), count, dao.matchedIn(id).size, download.etag, download.lastModified)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val problem = Problem.of(e)
                Log.w(TAG, "Guide refresh failed: $problem ${Redactor.redact(e.message.orEmpty())}")
                dao.markFailed(id, clock(), problem.message)
                throw FriendlyException(problem, e)
            } finally {
                file?.delete()
                refreshingState.value = null
            }
        }
    }

    suspend fun cleanUp() = withContext(Dispatchers.IO) {
        // Small batches, so a screen waiting to write a favorite never waits long.
        do { val removed = dao.deleteOld(clock() - KEEP_PAST) } while (removed > 0)
        do { val removed = dao.deleteUnmatched() } while (removed > 0)
    }

    private suspend fun import(source: EpgSourceEntity, file: File): Int = coroutineScope {
        val from = clock() - KEEP_PAST
        val until = clock() + KEEP_AHEAD
        var pass = Pass(source, from, until, this, collectChannels = true)
        file.inputStream().use { XmltvParser(newParser).parse(it, from, until, pass) }
        pass.finish()
        // Two reasons for a second read: the file listed channels after programmes, or a matched
        // channel turned out to have no listings and its playlist channel moved to another entry.
        if (pass.reconcile()) {
            pass = Pass(source, from, until, this, collectChannels = false)
            file.inputStream().use { XmltvParser(newParser).parse(it, from, until, pass) }
            pass.finish()
        }
        pass.written
    }

    private inner class Pass(private val source: EpgSourceEntity, private val from: Long, private val until: Long, private val scope: CoroutineScope, private val collectChannels: Boolean) : XmltvHandler {
        private val found = LinkedHashMap<String, XmltvChannel>()
        private val withData = HashSet<String>()
        private var wanted: Map<String, Long>? = null
        private var late = false
        private val open = HashMap<Long, ProgrammeEntity>()
        private val started = HashSet<Long>()
        private val batch = ArrayList<ProgrammeEntity>(BATCH)
        var written = 0; private set

        override fun isActive() = scope.isActive
        override fun onChannel(channel: XmltvChannel) { if (collectChannels) { if (wanted != null && channel.id !in found) late = true; found[channel.id] = channel } }

        override fun wantsProgrammes(channelId: String): Boolean {
            val map = wanted ?: runBlocking(scope.coroutineContext[Job]!!) { prepare() }
            withData += channelId
            return channelId in map
        }

        override fun onProgramme(programme: XmltvProgramme) {
            val id = wanted!!.getValue(programme.channelId)
            open.remove(id)?.let { push(it.copy(stop = if (programme.start > it.start) minOf(programme.start, it.start + MAX_OPEN) else it.start + DEFAULT_LENGTH)) }
            val row = ProgrammeEntity(epgChannelId = id, start = programme.start, stop = programme.stop ?: 0, title = programme.title, subtitle = programme.subtitle, description = programme.description, category = programme.category, episode = programme.episode, artwork = programme.artwork)
            if (programme.stop == null) open[id] = row else push(row)
        }

        private fun push(row: ProgrammeEntity) { batch += row; if (batch.size >= BATCH) runBlocking { flush() } }

        private suspend fun prepare(): Map<String, Long> {
            if (collectChannels) saveChannels()
            return loadWanted().also { wanted = it }
        }

        private suspend fun loadWanted(): Map<String, Long> { val matched = dao.matchedIn(source.id).toHashSet(); return dao.channels(source.id).filter { it.id in matched }.associate { it.xmltvId to it.id } }

        private suspend fun saveChannels() {
            val existing = dao.channels(source.id).associateBy { it.xmltvId }
            val single = source.countries.split(',').filter(String::isNotEmpty).singleOrNull()
            val rows = found.values.map { c ->
                val names = c.names.ifEmpty { listOf(c.id.replace('.', ' ')) }
                EpgChannelEntity(existing[c.id]?.id ?: 0, source.id, c.id, names.first(), names.drop(1).distinct().take(5).joinToString("\n"), c.icon, countryOf(c.id) ?: single)
            }
            db.withTransaction { rows.filter { it.id == 0L }.chunked(400).forEach { dao.insertChannels(it) }; rows.filter { it.id != 0L && it != existing[it.xmltvId] }.chunked(400).forEach { dao.updateChannels(it) } }
            rematch()
        }

        private suspend fun flush() {
            if (batch.isEmpty()) return
            val ids = batch.mapTo(LinkedHashSet()) { it.epgChannelId }
            db.withTransaction { for (id in ids) if (started.add(id)) dao.deleteFrom(id, from); insertMany(batch) }
            written += batch.size
            batch.clear()
        }

        /** Android spends more time starting each statement than SQLite spends on a row, so rows go in a hundred at a time. */
        private suspend fun insertMany(rows: List<ProgrammeEntity>) {
            val full = rows.size - rows.size % ROWS
            if (full > 0) db.openHelper.writableDatabase.compileStatement(INSERT_ROWS).use { st ->
                for (at in 0 until full step ROWS) {
                    st.clearBindings()
                    for (i in 0 until ROWS) {
                        val r = rows[at + i]; val b = i * COLUMNS
                        st.bindLong(b + 1, r.epgChannelId); st.bindLong(b + 2, r.start); st.bindLong(b + 3, r.stop); st.bindString(b + 4, r.title)
                        r.subtitle?.let { st.bindString(b + 5, it) }; r.description?.let { st.bindString(b + 6, it) }; r.category?.let { st.bindString(b + 7, it) }
                        r.episode?.let { st.bindString(b + 8, it) }; r.artwork?.let { st.bindString(b + 9, it) }
                    }
                    st.executeInsert()
                }
            }
            if (full < rows.size) dao.insertProgrammes(rows.subList(full, rows.size))
        }

        suspend fun finish() {
            if (wanted == null) prepare()
            open.values.forEach { batch += it.copy(stop = it.start + DEFAULT_LENGTH) }; open.clear()
            flush()
        }

        /** Returns true when the file should be read again. */
        suspend fun reconcile(): Boolean {
            val before = wanted.orEmpty().keys
            if (late) saveChannels()
            val manual = dao.manualMatches().mapNotNull { dao.match(it)?.epgChannelId }.toHashSet()
            // An entry with no listings would win a match and leave a channel blank, so it goes.
            val empty = dao.channels(source.id).filter { it.xmltvId !in withData && it.id !in manual }
            if (empty.isNotEmpty()) { db.withTransaction { empty.map { it.id }.chunked(500).forEach { dao.deleteChannels(it) } }; if (empty.any { it.xmltvId in before }) rematch() }
            return (loadWanted().keys - before).isNotEmpty()
        }
    }

    /** Pairs every playlist channel with the best guide channel. Manual choices are left alone. */
    suspend fun rematch(): Unit = withContext(Dispatchers.Default) {
        val matcher = matcher()
        val manual = dao.manualMatches().toHashSet()
        val matches = ArrayList<EpgMatchEntity>()
        var after = 0L
        while (true) {
            val page = dao.matchInputs(after, 1000)
            if (page.isEmpty()) break
            for (c in page) if (c.id !in manual) matcher.match(c.name, c.tvgId, c.tvgName, c.country)?.let { matches += EpgMatchEntity(c.id, rowIds(it), it.method, it.score) }
            after = page.last().id
        }
        dao.replaceAutomaticMatches(matches)
    }

    private fun rowIds(match: ChannelMatch) = (match.channel as RowChannel).rowId

    private suspend fun matcher(): ChannelMatcher {
        val priorities = dao.sources().associate { it.id to it.priority }
        return ChannelMatcher(dao.enabledChannels().map { e -> RowChannel(e.id, e.sourceId, e.xmltvId, listOf(e.name) + e.altNames.split('\n').filter(String::isNotEmpty), e.country, priorities[e.sourceId] ?: 100) })
    }

    suspend fun suggestions(channelId: Long, query: String?): List<Suggestion> = withContext(Dispatchers.Default) {
        val channel = db.channels().get(channelId) ?: return@withContext emptyList()
        val names = dao.sources().associate { it.id to it.name }
        matcher().suggest(query?.takeIf { it.isNotBlank() } ?: channel.name, channel.country, 30).map { Suggestion(rowIds(it), it.channel.names.first(), it.channel.id, names[it.channel.sourceId].orEmpty()) }
    }

    /** Assigns a guide channel by hand, then fetches its listings, which were skipped while unmatched. */
    suspend fun assign(channelId: Long, epgChannelId: Long) {
        dao.saveMatches(listOf(EpgMatchEntity(channelId, epgChannelId, MatchMethod.MANUAL, 1.0)))
        if (dao.upcoming(epgChannelId, clock(), 1).isEmpty()) dao.sourceOf(epgChannelId)?.let { source ->
            dao.updateSource(source.copy(etag = null, lastModified = null))
            refresh(source.id)
        }
    }

    suspend fun unassign(channelId: Long) { dao.deleteMatch(channelId); rematch() }

    /** Called after a playlist changes. Sources must be read again when new channels want listings. */
    suspend fun onChannelsChanged() {
        val before = dao.distinctMatched().toHashSet()
        rematch()
        if ((dao.distinctMatched() - before).isNotEmpty()) dao.invalidateSources()
    }

    private fun host(url: String) = Uri.parse(url).host.orEmpty()
    private fun countryOf(id: String) = id.substringBefore('@').substringAfterLast('.', "").takeIf { it.length == 2 }?.let(ChannelNames::toCountry)

    data class Suggestion(val epgChannelId: Long, val name: String, val xmltvId: String, val source: String)

    companion object {
        private const val TAG = "KliqGuide"
        private const val BATCH = 800
        private const val COLUMNS = 9
        /** Older Android versions accept at most 999 values in one statement. */
        private const val ROWS = 100
        private val INSERT_ROWS = "INSERT OR IGNORE INTO programmes (epgChannelId, start, stop, title, subtitle, description, category, episode, artwork) VALUES " + List(ROWS) { "(?,?,?,?,?,?,?,?,?)" }.joinToString(",")
        private const val HOUR = 3_600_000L
        /** Set by hand, so registry updates leave it alone. */
        const val PREFERRED = 1
        const val KEEP_PAST = 4 * HOUR
        const val KEEP_AHEAD = 72 * HOUR
        private const val MAX_OPEN = 6 * HOUR
        private const val DEFAULT_LENGTH = HOUR
    }
}

/** A guide channel that remembers its database row. */
class RowChannel(val rowId: Long, sourceId: Long, id: String, names: List<String>, country: String?, priority: Int) : GuideChannel(sourceId, id, names, country, priority)
