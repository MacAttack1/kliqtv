package tv.kliq.app.data

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tv.kliq.app.data.db.ChannelEntity
import tv.kliq.app.data.db.ChannelInsert
import tv.kliq.app.data.db.EpgSourceEntity
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.db.PlaylistEntity
import tv.kliq.app.data.db.PlaylistType
import tv.kliq.app.data.db.SourceKind
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.data.net.Problem
import tv.kliq.core.category.CategoryClassifier
import tv.kliq.core.category.ChannelCountry
import tv.kliq.core.epg.XmltvParser
import tv.kliq.core.playlist.ChannelIdentity
import tv.kliq.core.playlist.M3uParser
import tv.kliq.core.security.AddressInput
import tv.kliq.core.security.CredentialMask
import tv.kliq.core.security.Redactor
import tv.kliq.core.xtream.XtreamAccount
import tv.kliq.core.xtream.XtreamDecoder
import tv.kliq.core.xtream.XtreamEndpoints
import tv.kliq.core.xtream.XtreamStatus

/** What a person entered to add a playlist. */
sealed interface PlaylistInput {
    val name: String
    data class Url(override val name: String, val url: String) : PlaylistInput
    data class LocalFile(override val name: String, val uri: Uri) : PlaylistInput
    data class Xtream(override val name: String, val server: String, val username: String, val password: String) : PlaylistInput
}

@Serializable
data class PlaylistSecret(val url: String, val username: String = "", val password: String = "") {
    fun encode() = Json.encodeToString(serializer(), this)
    companion object { fun decode(text: String) = Json.decodeFromString(serializer(), text) }
}

/** A stream ready to open, with account details restored. Keep it in memory only. */
data class PlayableStream(val channelId: Long, val name: String, val url: String, val alternateUrl: String?, val userAgent: String?, val referrer: String?)

class PlaylistRepository(
    private val db: KliqDatabase,
    private val secrets: SecretBox,
    private val downloader: Downloader,
    private val resolver: ContentResolver,
    /** Imported files are copied here, because access to the original ends with the picker. */
    private val filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val refreshLock = Mutex()
    val playlists: Flow<List<PlaylistEntity>> = db.playlists().observeAll()

    /** Checks and imports a new playlist. Nothing is kept when the first import fails. */
    suspend fun add(input: PlaylistInput): PlaylistEntity = when (input) {
        is PlaylistInput.Url -> tryEach(input.url) { addOnce(input.copy(url = it)) }
        is PlaylistInput.Xtream -> tryEach(input.server) { addOnce(input.copy(server = it)) }
        is PlaylistInput.LocalFile -> addOnce(input)
    }

    /** Runs [block] with the typed address, and with the other of http and https when it named neither and got no answer. */
    private suspend fun <T> tryEach(typed: String, block: suspend (String) -> T): T {
        val addresses = AddressInput.candidates(typed).ifEmpty { throw FriendlyException(Problem.HOST_NOT_FOUND) }
        try { return block(addresses[0]) } catch (first: FriendlyException) {
            if (addresses.size == 1 || first.problem !in NO_ANSWER) throw first
            try { return block(addresses[1]) } catch (second: FriendlyException) { throw if (second.problem in NO_ANSWER) first else second }
        }
    }

    private suspend fun addOnce(input: PlaylistInput): PlaylistEntity {
        val count = db.playlists().count()
        val draft = when (input) {
            is PlaylistInput.Url -> { val url = address(input.url); entity(input.name, PlaylistType.M3U_URL, PlaylistSecret(url), Uri.parse(url).host.orEmpty()) }
            is PlaylistInput.Xtream -> { val url = address(input.server); entity(input.name, PlaylistType.XTREAM, PlaylistSecret(url, input.username.trim(), input.password.trim()), Uri.parse(url).host.orEmpty()) }
            is PlaylistInput.LocalFile -> { val copy = copyLocal(input.uri); entity(input.name, PlaylistType.M3U_FILE, PlaylistSecret(copy.name), "On this device") }
        }.copy(position = count)
        val id = db.playlists().insert(draft)
        try {
            refresh(id)
        } catch (e: Throwable) {
            // Leaving the screen just after the channels were saved cancels this too, and must not undo it.
            withContext(kotlinx.coroutines.NonCancellable) { if (db.playlists().get(id)?.lastSuccess == null) delete(id) }
            throw e
        }
        return checkNotNull(db.playlists().get(id))
    }

    suspend fun edit(id: Long, name: String, secret: PlaylistSecret?) {
        val current = db.playlists().get(id) ?: return
        if (secret == null) return db.playlists().rename(id, name.ifBlank { current.name })
        tryEach(secret.url) { url ->
            db.playlists().update(current.copy(name = name.ifBlank { current.name }, secret = secrets.seal(secret.copy(url = url).encode()), host = Uri.parse(url).host.orEmpty()))
            refresh(id)
        }
    }

    fun secretOf(playlist: PlaylistEntity): PlaylistSecret? = secrets.open(playlist.secret)?.let(PlaylistSecret::decode)

    suspend fun delete(id: Long) {
        db.playlists().get(id)?.takeIf { it.type == PlaylistType.M3U_FILE }?.let { p -> secretOf(p)?.let { File(filesDir, it.url).delete() } }
        db.playlists().delete(id)
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) = db.playlists().setEnabled(id, enabled)
    suspend fun setRefreshHours(id: Long, hours: Int) = db.playlists().setRefreshHours(id, hours)

    suspend fun due(): List<PlaylistEntity> = db.playlists().all().filter {
        it.enabled && it.refreshHours > 0 && it.type != PlaylistType.M3U_FILE && clock() - (it.lastAttempt ?: 0) >= it.refreshHours * 3_600_000L
    }

    suspend fun enabledRemote(): List<PlaylistEntity> = db.playlists().all().filter { it.enabled && it.type != PlaylistType.M3U_FILE }

    /** Re-imports one playlist. On failure the channels already saved stay as they were. */
    suspend fun refresh(id: Long): Unit = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val playlist = db.playlists().get(id) ?: return@withLock
            try {
                val secret = secretOf(playlist) ?: throw FriendlyException(Problem.LOCKED)
                when (playlist.type) {
                    PlaylistType.XTREAM -> importXtream(playlist, secret)
                    PlaylistType.M3U_URL -> {
                        val download = downloader.toFile(secret.url)
                        try { download.file!!.inputStream().use { importM3u(playlist, secret, it) } } finally { download.file?.delete() }
                    }
                    PlaylistType.M3U_FILE -> File(filesDir, secret.url).takeIf(File::exists)?.inputStream()?.use { importM3u(playlist, secret, it) } ?: throw FriendlyException(Problem.FILE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val problem = Problem.of(e)
                Log.w(TAG, "Playlist refresh failed: $problem ${Redactor.redact(e.message.orEmpty())}")
                db.playlists().markFailed(id, clock(), problem.message)
                throw FriendlyException(problem, e)
            }
        }
    }

    suspend fun stream(channelId: Long): PlayableStream? = withContext(Dispatchers.IO) {
        val channel = db.channels().get(channelId) ?: return@withContext null
        val playlist = db.playlists().get(channel.playlistId) ?: return@withContext null
        val secret = secretOf(playlist) ?: throw FriendlyException(Problem.LOCKED)
        val name = db.channels().prefs(channelId)?.customName ?: channel.name
        if (playlist.type == PlaylistType.XTREAM) {
            val endpoints = XtreamEndpoints(secret.account())
            PlayableStream(channelId, name, endpoints.stream(channel.providerId!!, "ts"), endpoints.stream(channel.providerId, "m3u8"), null, null)
        } else {
            val url = CredentialMask.fromPlaylistUrl(secret.url)?.unmask(channel.url) ?: channel.url
            PlayableStream(channelId, name, url, null, channel.userAgent, channel.referrer)
        }
    }

    private suspend fun importM3u(playlist: PlaylistEntity, secret: PlaylistSecret, raw: InputStream) {
        val mask = if (playlist.type == PlaylistType.M3U_URL) CredentialMask.fromPlaylistUrl(secret.url) else null
        val writer = ChannelWriter(playlist)
        writer.begin()
        val summary = XmltvParser.maybeGunzip(raw).reader().use { reader ->
            M3uParser.parse(reader, secret.url) { e ->
                writer.add(e.name, mask?.mask(e.url) ?: e.url, null, e.logo?.let { mask?.mask(it) ?: it }, e.group, e.number, e.tvgId, e.tvgName, e.country, e.userAgent, e.referrer, e.radio)
            }
        }
        if (summary.channels == 0) throw FriendlyException(Problem.EMPTY)
        syncPlaylistGuides(playlist, summary.epgUrls)
        writer.finish(summary.onDemandSkipped, null)
    }

    private suspend fun importXtream(playlist: PlaylistEntity, secret: PlaylistSecret) {
        val endpoints = XtreamEndpoints(secret.account())
        val login = downloader.open(endpoints.login) { XtreamDecoder.login(it, clock()) }
        when (login.status) {
            XtreamStatus.ACTIVE -> Unit
            XtreamStatus.EXPIRED -> throw FriendlyException(Problem.EXPIRED)
            XtreamStatus.DISABLED, XtreamStatus.BANNED -> throw FriendlyException(Problem.DISABLED)
            XtreamStatus.REJECTED -> throw FriendlyException(Problem.LOGIN)
        }
        val categories = downloader.open(endpoints.liveCategories) { XtreamDecoder.categories(it) }.associate { it.id to it.name }
        val writer = ChannelWriter(playlist)
        writer.begin()
        val download = downloader.toFile(endpoints.liveStreams)
        try {
            download.file!!.inputStream().buffered(32 * 1024).use { input ->
                for (s in XtreamDecoder.streams(input)) writer.add(s.name, "", s.id, s.logo, s.categoryId?.let(categories::get), s.number, s.epgId, null, null, null, null, false)
            }
        } finally { download.file?.delete() }
        if (writer.total == 0) throw FriendlyException(Problem.EMPTY)
        syncPlaylistGuides(playlist, listOf(endpoints.guide))
        writer.finish(0, login.expiresAt)
    }

    /**
     * Writes channels in batches and keeps row ids for channels it has seen before, which is what
     * holds favorites and other changes in place. Called from inside a parser callback on an IO
     * thread, hence the blocking bridge.
     */
    private inner class ChannelWriter(private val playlist: PlaylistEntity) {
        private val existing = HashMap<String, Known>()
        private val identity = ChannelIdentity()
        private val inserts = ArrayList<ChannelEntity>(BATCH)
        private val updates = ArrayList<ChannelEntity>(BATCH)
        private val now = clock()
        var total = 0; private set

        /** Remembers a fingerprint of each saved channel, so a refresh writes only the ones that changed. */
        suspend fun begin() {
            var after = 0L
            while (true) { val page = db.channels().pageOf(playlist.id, after, 500); if (page.isEmpty()) break; page.forEach { existing[it.key] = Known(it.id, it.addedAt, it.hashCode()) }; after = page.last().id }
        }

        fun add(name: String, url: String, providerId: String?, logo: String?, group: String?, number: Int?, tvgId: String?, tvgName: String?, tvgCountry: String?, userAgent: String?, referrer: String?, radio: Boolean) {
            if (Thread.interrupted()) throw InterruptedException()
            val key = identity.keyFor(providerId, tvgId, name)
            val known = existing.remove(key)
            val row = ChannelEntity(
                id = known?.id ?: 0, playlistId = playlist.id, key = key, name = name, url = url, providerId = providerId, logo = logo, groupTitle = group, number = number,
                country = ChannelCountry.detect(name, group, tvgId, tvgCountry), category = CategoryClassifier.classify(group, name), tvgId = tvgId, tvgName = tvgName,
                userAgent = userAgent, referrer = referrer, radio = radio, position = total++, addedAt = known?.addedAt ?: now, present = true,
            )
            if (known == null) inserts += row else if (known.content != row.hashCode()) updates += row
            if (inserts.size + updates.size >= BATCH) runBlocking { flush() }
        }

        private suspend fun flush() {
            db.withTransaction { ChannelInsert.run(db, inserts); db.channels().update(updates) }
            inserts.clear(); updates.clear()
        }

        suspend fun finish(skipped: Int, expiresAt: Long?) = db.withTransaction {
            flush()
            existing.values.map { it.id }.chunked(500).forEach { db.channels().markAbsent(it) }
            db.channels().purgeAbsent(playlist.id)
            db.playlists().markSuccess(playlist.id, clock(), total, skipped, expiresAt)
        }
    }

    /** Registers the guide a playlist came with. It lists the provider's own channels, so it ranks first. */
    private suspend fun syncPlaylistGuides(playlist: PlaylistEntity, urls: List<String>) = db.withTransaction {
        val current = db.epg().sources().filter { it.playlistId == playlist.id }
        val wanted = urls.take(5)
        val kept = current.filter { source -> secrets.open(source.secret) in wanted }
        (current - kept.toSet()).forEach { db.epg().deleteSource(it.id) }
        val have = kept.mapNotNull { secrets.open(it.secret) }
        (wanted - have.toSet()).forEach { url ->
            db.epg().insertSource(EpgSourceEntity(kind = SourceKind.PLAYLIST, playlistId = playlist.id, name = "Guide from ${playlist.name}", secret = secrets.seal(url), host = Uri.parse(url).host.orEmpty(), priority = 10))
        }
    }

    private fun entity(name: String, type: PlaylistType, secret: PlaylistSecret, host: String) =
        PlaylistEntity(name = name.trim().ifEmpty { host.ifEmpty { "My playlist" } }, type = type, secret = secrets.seal(secret.encode()), host = host)

    private fun address(raw: String): String = when (val r = AddressInput.normalize(raw)) {
        is AddressInput.Result.Valid -> r.url
        is AddressInput.Result.Invalid -> throw FriendlyException(Problem.HOST_NOT_FOUND)
    }

    private suspend fun copyLocal(uri: Uri): File = withContext(Dispatchers.IO) {
        filesDir.mkdirs()
        val target = File(filesDir, "playlist-${clock()}.m3u")
        try { resolver.openInputStream(uri)?.use { input -> target.outputStream().use(input::copyTo) } ?: throw FriendlyException(Problem.FILE) }
        catch (e: Exception) { target.delete(); throw FriendlyException(Problem.FILE, e) }
        target
    }

    private fun PlaylistSecret.account() = XtreamAccount(url, username, password)

    private companion object { const val BATCH = 400; const val TAG = "KliqPlaylist"; val NO_ANSWER = setOf(Problem.REFUSED, Problem.TLS, Problem.TIMEOUT, Problem.NOT_FOUND, Problem.SERVER) }
}

private class Known(val id: Long, val addedAt: Long, val content: Int)
