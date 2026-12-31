package tv.kliq.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import tv.kliq.core.epg.MatchMethod

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY position, id") fun observeAll(): Flow<List<PlaylistEntity>>
    @Query("SELECT * FROM playlists ORDER BY position, id") suspend fun all(): List<PlaylistEntity>
    @Query("SELECT * FROM playlists WHERE id = :id") suspend fun get(id: Long): PlaylistEntity?
    @Query("SELECT COUNT(*) FROM playlists") suspend fun count(): Int
    @Insert suspend fun insert(playlist: PlaylistEntity): Long
    @Update suspend fun update(playlist: PlaylistEntity)
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE playlists SET enabled = :enabled WHERE id = :id") suspend fun setEnabled(id: Long, enabled: Boolean)
    @Query("UPDATE playlists SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)
    @Query("UPDATE playlists SET refreshHours = :hours WHERE id = :id") suspend fun setRefreshHours(id: Long, hours: Int)
    @Query("UPDATE playlists SET lastAttempt = NULL") suspend fun askAgain()
    @Query("UPDATE playlists SET lastAttempt = :at, lastError = :error WHERE id = :id") suspend fun markFailed(id: Long, at: Long, error: String)
    @Query("UPDATE playlists SET lastAttempt = :at, lastSuccess = :at, lastError = NULL, channelCount = :channels, onDemandSkipped = :onDemand, expiresAt = :expiresAt WHERE id = :id")
    suspend fun markSuccess(id: Long, at: Long, channels: Int, onDemand: Int, expiresAt: Long?)
    @Query("UPDATE playlists SET vodAttempt = :at, vodSuccess = :at, vodError = NULL, movieCount = :movies, seriesCount = :series WHERE id = :id") suspend fun markVodSuccess(id: Long, at: Long, movies: Int, series: Int)
    @Query("UPDATE playlists SET vodAttempt = :at, vodError = :error, movieCount = :movies, seriesCount = :series WHERE id = :id") suspend fun markVodFailed(id: Long, at: Long, error: String, movies: Int, series: Int)
}

/** Keeps channels of countries nobody chose out of a list. Channels without a known country and favorites stay. */
private const val WANTED = "(:anyCountry OR COALESCE(p.countryOverride, c.country) IS NULL OR COALESCE(p.countryOverride, c.country) IN (:countries) OR COALESCE(p.favorite, 0) = 1)"


@Dao
interface ChannelDao {
    @RawQuery suspend fun ids(query: SupportSQLiteQuery): List<Long>

    @Query("""SELECT c.id, COALESCE(p.customName, c.name) AS name, COALESCE(p.customLogo, c.logo, e.icon) AS logo, c.number, c.groupTitle,
        COALESCE(p.favorite, 0) AS favorite, m.epgChannelId FROM channels c LEFT JOIN channel_prefs p ON p.channelId = c.id
        LEFT JOIN epg_matches m ON m.channelId = c.id LEFT JOIN epg_channels e ON e.id = m.epgChannelId WHERE c.id IN (:ids)""")
    suspend fun rows(ids: List<Long>): List<ChannelRow>

    @Query("""SELECT c.id FROM channels c JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id WHERE c.number = :number AND c.present = 1 AND l.enabled = 1 AND """ + WANTED + """ ORDER BY l.position, c.position LIMIT 1""")
    suspend fun byNumber(number: Int, anyCountry: Boolean, countries: Set<String>): Long?
    @Query("SELECT * FROM channels WHERE id = :id") suspend fun get(id: Long): ChannelEntity?
    @Query("SELECT * FROM channel_prefs WHERE channelId = :id") suspend fun prefs(id: Long): ChannelPrefsEntity?
    @Upsert suspend fun savePrefs(prefs: ChannelPrefsEntity)
    @Query("SELECT COUNT(*) FROM channels c JOIN playlists l ON l.id = c.playlistId WHERE c.present = 1 AND l.enabled = 1") fun observeCount(): Flow<Int>
    @Query("""SELECT COUNT(*) FROM channels c JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id WHERE c.present = 1 AND l.enabled = 1 AND COALESCE(p.hidden, 0) = 0 AND NOT """ + WANTED)
    fun observeLeftOut(anyCountry: Boolean, countries: Set<String>): Flow<Int>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND id > :after ORDER BY id LIMIT :limit") suspend fun pageOf(playlistId: Long, after: Long, limit: Int): List<ChannelEntity>
    @Update suspend fun update(channels: List<ChannelEntity>)
    @Query("UPDATE channels SET present = 0 WHERE id IN (:ids)") suspend fun markAbsent(ids: List<Long>)
    @Query("""DELETE FROM channels WHERE playlistId = :playlistId AND present = 0 AND id NOT IN (SELECT channelId FROM channel_prefs)
        AND id NOT IN (SELECT channelId FROM custom_group_members)""")
    suspend fun purgeAbsent(playlistId: Long)

    @Query("""SELECT c.groupTitle AS name, COUNT(*) AS count FROM channels c JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id
        WHERE c.present = 1 AND l.enabled = 1 AND c.groupTitle IS NOT NULL AND COALESCE(p.hidden, 0) = 0 AND """ + WANTED + """ GROUP BY c.groupTitle ORDER BY MIN(l.position), MIN(c.position)""")
    fun observeGroups(anyCountry: Boolean, countries: Set<String>): Flow<List<GroupCount>>
    @Query("""SELECT COALESCE(p.countryOverride, c.country) AS country, COUNT(*) AS count FROM channels c JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id
        WHERE c.present = 1 AND l.enabled = 1 AND COALESCE(p.countryOverride, c.country) IS NOT NULL AND COALESCE(p.hidden, 0) = 0 AND """ + WANTED + """ GROUP BY 1 ORDER BY 2 DESC""")
    fun observeCountries(anyCountry: Boolean, countries: Set<String>): Flow<List<CountryCount>>
    @Query("""SELECT c.category AS category, COUNT(*) AS count FROM channels c JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id
        WHERE c.present = 1 AND l.enabled = 1 AND c.category IS NOT NULL AND COALESCE(p.hidden, 0) = 0 AND """ + WANTED + """ GROUP BY c.category""")
    fun observeCategories(anyCountry: Boolean, countries: Set<String>): Flow<List<CategoryCount>>

    @Query("SELECT COUNT(*) FROM channel_prefs p JOIN channels c ON c.id = p.channelId JOIN playlists l ON l.id = c.playlistId WHERE p.favorite = 1 AND c.present = 1 AND l.enabled = 1") fun observeFavoriteCount(): Flow<Int>
    @Query("SELECT COALESCE(MAX(favoritePosition), 0) FROM channel_prefs WHERE favorite = 1") suspend fun lastFavoritePosition(): Int
    @Transaction suspend fun setFavorite(id: Long, favorite: Boolean) {
        val prefs = prefs(id) ?: ChannelPrefsEntity(id)
        savePrefs(prefs.copy(favorite = favorite, favoritePosition = if (favorite) lastFavoritePosition() + 1 else null))
    }
    @Query("UPDATE channel_prefs SET favoritePosition = :position WHERE channelId = :id") suspend fun setFavoritePosition(id: Long, position: Int)
    @Transaction suspend fun reorderFavorites(ids: List<Long>) = ids.forEachIndexed { index, id -> setFavoritePosition(id, index + 1) }
    @Transaction suspend fun reorder(ids: List<Long>) = ids.forEachIndexed { index, id -> savePrefs((prefs(id) ?: ChannelPrefsEntity(id)).copy(customPosition = index)) }
    @Query("SELECT MIN(COALESCE(p.customPosition, c.position)) FROM channels c LEFT JOIN channel_prefs p ON p.channelId = c.id WHERE c.playlistId = :playlistId") suspend fun firstPosition(playlistId: Long): Int?
    @Query("SELECT MAX(COALESCE(p.customPosition, c.position)) FROM channels c LEFT JOIN channel_prefs p ON p.channelId = c.id WHERE c.playlistId = :playlistId") suspend fun lastPosition(playlistId: Long): Int?
    @Query("SELECT channelId FROM channel_prefs WHERE hidden = 1") suspend fun hiddenIds(): List<Long>

    @Query("INSERT OR REPLACE INTO watch_history (channelId, lastWatched, totalSeconds) VALUES (:id, :at, COALESCE((SELECT totalSeconds FROM watch_history WHERE channelId = :id), 0) + :seconds)")
    suspend fun recordWatch(id: Long, at: Long, seconds: Long)
    @Query("DELETE FROM watch_history") suspend fun clearHistory()
    @Query("SELECT COUNT(*) FROM watch_history") fun observeHistoryCount(): Flow<Int>
    /** Emits when anything that affects how a channel list looks has changed. */
    @Query("SELECT (SELECT COUNT(*) FROM channels) + (SELECT COUNT(*) FROM channel_prefs) + (SELECT COUNT(*) FROM epg_matches) + (SELECT COUNT(*) FROM playlists) + (SELECT COUNT(*) FROM custom_group_members)")
    fun observeChanges(): Flow<Int>

    @Query("""SELECT c.id FROM channels_fts f JOIN channels c ON c.id = f.rowid JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id
        WHERE channels_fts MATCH :fts AND c.present = 1 AND l.enabled = 1 AND COALESCE(p.hidden, 0) = 0 AND """ + WANTED + """ LIMIT :limit""")
    suspend fun search(fts: String, anyCountry: Boolean, countries: Set<String>, limit: Int): List<Long>
    @Query("""SELECT c.id FROM channel_prefs p JOIN channels c ON c.id = p.channelId JOIN playlists l ON l.id = c.playlistId
        WHERE p.customName LIKE '%' || :text || '%' AND c.present = 1 AND l.enabled = 1 AND p.hidden = 0 LIMIT 20""")
    suspend fun searchCustomNames(text: String): List<Long>
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM custom_groups ORDER BY position, id") fun observeAll(): Flow<List<CustomGroupEntity>>
    @Query("SELECT COUNT(*) FROM custom_groups") suspend fun count(): Int
    @Insert suspend fun insert(group: CustomGroupEntity): Long
    @Query("UPDATE custom_groups SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)
    @Query("DELETE FROM custom_groups WHERE id = :id") suspend fun delete(id: Long)
    @Query("INSERT OR IGNORE INTO custom_group_members (groupId, channelId, position) VALUES (:groupId, :channelId, (SELECT COALESCE(MAX(position), 0) + 1 FROM custom_group_members WHERE groupId = :groupId))")
    suspend fun add(groupId: Long, channelId: Long)
    @Query("DELETE FROM custom_group_members WHERE groupId = :groupId AND channelId = :channelId") suspend fun remove(groupId: Long, channelId: Long)
    @Query("UPDATE custom_group_members SET position = :position WHERE groupId = :groupId AND channelId = :channelId") suspend fun setPosition(groupId: Long, channelId: Long, position: Int)
    @Transaction suspend fun reorder(groupId: Long, ids: List<Long>) = ids.forEachIndexed { i, id -> setPosition(groupId, id, i + 1) }
    @Query("SELECT groupId FROM custom_group_members WHERE channelId = :channelId") fun observeFor(channelId: Long): Flow<List<Long>>
}

@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_sources ORDER BY priority, id") fun observeSources(): Flow<List<EpgSourceEntity>>
    @Query("SELECT * FROM epg_sources ORDER BY priority, id") suspend fun sources(): List<EpgSourceEntity>
    @Query("SELECT * FROM epg_sources WHERE id = :id") suspend fun source(id: Long): EpgSourceEntity?
    @Insert suspend fun insertSource(source: EpgSourceEntity): Long
    @Update suspend fun updateSource(source: EpgSourceEntity)
    @Query("DELETE FROM epg_sources WHERE id = :id") suspend fun deleteSource(id: Long)
    @Query("UPDATE epg_sources SET enabled = :enabled WHERE id = :id") suspend fun setSourceEnabled(id: Long, enabled: Boolean)
    @Query("UPDATE epg_sources SET intervalHours = :hours WHERE id = :id") suspend fun setInterval(id: Long, hours: Int)
    @Query("UPDATE epg_sources SET priority = :priority WHERE id = :id") suspend fun setPriority(id: Long, priority: Int)
    @Query("UPDATE epg_sources SET lastAttempt = :at, failures = failures + 1, lastError = :error WHERE id = :id") suspend fun markFailed(id: Long, at: Long, error: String)
    @Query("UPDATE epg_sources SET lastAttempt = :at, lastSuccess = :at, failures = 0, lastError = NULL WHERE id = :id") suspend fun markUnchanged(id: Long, at: Long)
    @Query("UPDATE epg_sources SET lastAttempt = :at, lastSuccess = :at, failures = 0, lastError = NULL, programmeCount = :programmes, matchedCount = :matched, etag = :etag, lastModified = :lastModified WHERE id = :id")
    suspend fun markSuccess(id: Long, at: Long, programmes: Int, matched: Int, etag: String?, lastModified: String?)
    /** Forces the next refresh to download in full, for when different channels are wanted from it. */
    @Query("UPDATE epg_sources SET etag = NULL, lastModified = NULL, lastAttempt = NULL WHERE enabled = 1") suspend fun invalidateSources()

    @Query("SELECT name FROM epg_channels WHERE id = :id") suspend fun channelName(id: Long): String?
    @Query("SELECT * FROM epg_channels WHERE sourceId = :sourceId") suspend fun channels(sourceId: Long): List<EpgChannelEntity>
    @Query("SELECT e.* FROM epg_channels e JOIN epg_sources s ON s.id = e.sourceId WHERE s.enabled = 1") suspend fun enabledChannels(): List<EpgChannelEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertChannels(channels: List<EpgChannelEntity>): List<Long>
    @Update suspend fun updateChannels(channels: List<EpgChannelEntity>)

    @Query("DELETE FROM epg_channels WHERE id IN (:ids)") suspend fun deleteChannels(ids: List<Long>)
    @Query("SELECT s.* FROM epg_sources s JOIN epg_channels e ON e.sourceId = s.id WHERE e.id = :epgChannelId") suspend fun sourceOf(epgChannelId: Long): EpgSourceEntity?
    @Query("SELECT DISTINCT epgChannelId FROM epg_matches") suspend fun distinctMatched(): List<Long>

    @Query("""SELECT c.id, COALESCE(p.customName, c.name) AS name, c.tvgId, c.tvgName, COALESCE(p.countryOverride, c.country) AS country, c.playlistId FROM channels c
        JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id WHERE c.present = 1 AND l.enabled = 1 AND c.id > :after ORDER BY c.id LIMIT :limit""")
    suspend fun matchInputs(after: Long, limit: Int): List<ChannelMatchInput>
    @Query("SELECT * FROM epg_matches WHERE channelId = :channelId") suspend fun match(channelId: Long): EpgMatchEntity?
    @Query("SELECT channelId FROM epg_matches WHERE method = 'MANUAL'") suspend fun manualMatches(): List<Long>
    @Upsert suspend fun saveMatches(matches: List<EpgMatchEntity>)
    @Query("DELETE FROM epg_matches WHERE method != 'MANUAL'") suspend fun clearAutomaticMatches()
    @Transaction suspend fun replaceAutomaticMatches(matches: List<EpgMatchEntity>) { clearAutomaticMatches(); matches.chunked(500).forEach { saveMatches(it) } }
    @Query("DELETE FROM epg_matches WHERE channelId = :channelId") suspend fun deleteMatch(channelId: Long)
    @Query("SELECT DISTINCT m.epgChannelId FROM epg_matches m JOIN epg_channels e ON e.id = m.epgChannelId WHERE e.sourceId = :sourceId") suspend fun matchedIn(sourceId: Long): List<Long>
    @Query("SELECT COUNT(*) FROM epg_matches") fun observeMatchCount(): Flow<Int>

    @Query("DELETE FROM programmes WHERE epgChannelId = :epgChannelId AND stop > :from") suspend fun deleteFrom(epgChannelId: Long, from: Long)
    @Query("DELETE FROM programmes WHERE id IN (SELECT id FROM programmes WHERE stop < :before LIMIT 2000)") suspend fun deleteOld(before: Long): Int
    @Query("DELETE FROM programmes WHERE id IN (SELECT id FROM programmes WHERE epgChannelId NOT IN (SELECT epgChannelId FROM epg_matches) LIMIT 2000)") suspend fun deleteUnmatched(): Int
    @Query("SELECT COUNT(*) FROM programmes") suspend fun programmeCount(): Int

    @Query("SELECT id, epgChannelId, start, stop, title, subtitle, category, episode FROM programmes WHERE epgChannelId IN (:channels) AND stop > :from AND start < :until ORDER BY epgChannelId, start")
    suspend fun programmes(channels: List<Long>, from: Long, until: Long): List<ProgrammeRow>
    @Query("SELECT * FROM programmes WHERE id = :id") suspend fun programme(id: Long): ProgrammeEntity?
    @Query("SELECT * FROM programmes WHERE epgChannelId = :epgChannelId AND stop > :from ORDER BY start LIMIT :limit") suspend fun upcoming(epgChannelId: Long, from: Long, limit: Int): List<ProgrammeEntity>

    @Query("""SELECT r.id AS programmeId, r.title, r.start, r.stop, c.id AS channelId, COALESCE(p.customName, c.name) AS channelName, COALESCE(p.customLogo, c.logo) AS logo
        FROM programmes_fts f JOIN programmes r ON r.id = f.rowid JOIN epg_matches m ON m.epgChannelId = r.epgChannelId JOIN channels c ON c.id = m.channelId
        JOIN playlists l ON l.id = c.playlistId LEFT JOIN channel_prefs p ON p.channelId = c.id
        WHERE programmes_fts MATCH :fts AND r.stop > :now AND c.present = 1 AND l.enabled = 1 AND COALESCE(p.hidden, 0) = 0 AND """ + WANTED + """ ORDER BY r.start LIMIT :limit""")
    suspend fun search(fts: String, now: Long, anyCountry: Boolean, countries: Set<String>, limit: Int): List<ProgrammeHit>
}

@Dao
interface SearchDao {
    @Query("SELECT `query` FROM recent_searches ORDER BY searchedAt DESC LIMIT 10") fun observeRecent(): Flow<List<String>>
    @Upsert suspend fun save(search: RecentSearchEntity)
    @Query("DELETE FROM recent_searches WHERE `query` = :query") suspend fun delete(query: String)
    @Query("DELETE FROM recent_searches") suspend fun clear()
    @Query("DELETE FROM recent_searches WHERE `query` NOT IN (SELECT `query` FROM recent_searches ORDER BY searchedAt DESC LIMIT 20)") suspend fun trim()
}
