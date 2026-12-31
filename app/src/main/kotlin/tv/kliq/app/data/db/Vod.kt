package tv.kliq.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import tv.kliq.core.vod.VodKind

@Entity(tableName = "vod_categories", foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)], indices = [Index("playlistId", "kind", "providerKey", unique = true)])
data class VodCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val kind: VodKind,
    /** The provider's id, or the group name of an M3U playlist. */
    val providerKey: String,
    val name: String,
    val country: String? = null,
    val adult: Boolean = false,
    val position: Int = 0,
    /** Kept here because counting fifty thousand titles on every visit is slow on a TV. */
    val count: Int = 0,
)

/** A movie or a series. */
@Entity(
    tableName = "vod_items", foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId", "kind", "key", unique = true), Index("categoryId", "addedAt"), Index("kind", "addedAt")],
)
data class VodItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val kind: VodKind,
    /** Stable across refreshes, so favorites and places in a film stay attached. */
    val key: String,
    val title: String,
    val providerId: String? = null,
    /** Only for playlists that list addresses. Account details are replaced by placeholders. */
    val url: String? = null,
    val extension: String? = null,
    val poster: String? = null,
    val categoryId: Long? = null,
    val country: String? = null,
    val year: Int? = null,
    val rating: Float? = null,
    val adult: Boolean = false,
    val addedAt: Long = 0,
    /** False once a refresh no longer lists it. Kept only while it is a favorite or partly watched. */
    val present: Boolean = true,
    val userAgent: String? = null,
    val referrer: String? = null,
)

@Entity(tableName = "vod_episodes", foreignKeys = [ForeignKey(VodItemEntity::class, ["id"], ["itemId"], onDelete = ForeignKey.CASCADE)], indices = [Index("itemId", "key", unique = true)])
data class VodEpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    /** Season and number, so a place in an episode survives the provider renumbering its files. */
    val key: String,
    val season: Int,
    val number: Int,
    val title: String? = null,
    val providerId: String? = null,
    val url: String? = null,
    val extension: String? = null,
    val seconds: Int? = null,
    val plot: String? = null,
    val image: String? = null,
)

@Entity(tableName = "vod_favorites", foreignKeys = [ForeignKey(VodItemEntity::class, ["id"], ["itemId"], onDelete = ForeignKey.CASCADE)])
data class VodFavoriteEntity(@PrimaryKey val itemId: Long, val addedAt: Long)

/** How far someone got. A movie has one row with an empty [episodeKey]. */
@Entity(tableName = "vod_progress", primaryKeys = ["itemId", "episodeKey"], foreignKeys = [ForeignKey(VodItemEntity::class, ["id"], ["itemId"], onDelete = ForeignKey.CASCADE)], indices = [Index("watchedAt")])
data class VodProgressEntity(val itemId: Long, val episodeKey: String, val positionMs: Long, val durationMs: Long, val watchedAt: Long, val finished: Boolean = false) {
    val fraction get() = if (finished) 1f else if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

@Fts4(contentEntity = VodItemEntity::class, tokenizer = "unicode61")
@Entity(tableName = "vod_fts")
data class VodFts(val title: String)

/** What a poster needs. */
data class VodRow(
    val id: Long, val kind: VodKind, val title: String, val poster: String?, val year: Int?, val rating: Float?, val favorite: Boolean,
    /** The newest place saved: an episode of a series, or the movie itself. */
    val episodeKey: String?, @ColumnInfo(name = "positionMs") val positionMs: Long?, @ColumnInfo(name = "durationMs") val durationMs: Long?, val finished: Boolean?,
) { val progress get() = if (finished == false && (durationMs ?: 0) > 0) (positionMs!!.toFloat() / durationMs!!).coerceIn(0f, 1f) else 0f }

@Dao
interface VodDao {
    @RawQuery suspend fun ids(query: SupportSQLiteQuery): List<Long>

    // SQLite takes the other columns of an aggregate from the row that holds the maximum.
    @Query("""SELECT v.id, v.kind, v.title, v.poster, v.year, v.rating, f.itemId IS NOT NULL AS favorite, p.episodeKey, p.positionMs, p.durationMs, p.finished FROM vod_items v
        LEFT JOIN vod_favorites f ON f.itemId = v.id LEFT JOIN (SELECT itemId, episodeKey, positionMs, durationMs, finished, MAX(watchedAt) FROM vod_progress WHERE itemId IN (:ids) GROUP BY itemId) p ON p.itemId = v.id WHERE v.id IN (:ids)""")
    @androidx.room.RewriteQueriesToDropUnusedColumns
    suspend fun rows(ids: List<Long>): List<VodRow>

    @Query("SELECT * FROM vod_items WHERE id = :id") suspend fun item(id: Long): VodItemEntity?
    @Query("""SELECT c.* FROM vod_categories c JOIN playlists l ON l.id = c.playlistId WHERE c.kind = :kind AND c.count > 0 AND l.enabled = 1
        AND (:anyCountry OR c.country IS NULL OR c.country IN (:countries)) ORDER BY l.position, l.id, c.position""")
    fun observeCategories(kind: VodKind, anyCountry: Boolean, countries: Set<String>): Flow<List<VodCategoryEntity>>
    @Query("SELECT * FROM vod_categories WHERE id = :id") suspend fun category(id: Long): VodCategoryEntity?

    /** Changes when titles, favorites or places do. */
    @Query("""SELECT (SELECT COALESCE(SUM(count), 0) FROM vod_categories) + (SELECT COALESCE(SUM(COALESCE(vodSuccess, 0) / 1000 + enabled), 0) FROM playlists) + (SELECT COALESCE(SUM(addedAt), 0) FROM vod_favorites)
        + (SELECT COALESCE(SUM(watchedAt + finished), 0) FROM vod_progress)""")
    fun observeChanges(): Flow<Long>

    // Import

    @Query("SELECT * FROM vod_categories WHERE playlistId = :playlistId") suspend fun categories(playlistId: Long): List<VodCategoryEntity>
    @Insert suspend fun insertCategory(category: VodCategoryEntity): Long
    @Update suspend fun updateCategory(category: VodCategoryEntity)
    @Query("DELETE FROM vod_categories WHERE id IN (:ids)") suspend fun deleteCategories(ids: List<Long>)
    @Query("UPDATE vod_categories SET count = (SELECT COUNT(*) FROM vod_items v WHERE v.categoryId = vod_categories.id AND v.present = 1) WHERE playlistId = :playlistId AND kind = :kind") suspend fun countCategories(playlistId: Long, kind: VodKind)
    @Query("SELECT * FROM vod_items WHERE playlistId = :playlistId AND kind = :kind AND id > :after ORDER BY id LIMIT :limit") suspend fun pageOf(playlistId: Long, kind: VodKind, after: Long, limit: Int): List<VodItemEntity>
    @Query("SELECT id FROM vod_items WHERE playlistId = :playlistId AND kind = :kind AND `key` = :key") suspend fun idOf(playlistId: Long, kind: VodKind, key: String): Long?
    @Query("SELECT COUNT(*) FROM vod_items WHERE playlistId = :playlistId AND kind = :kind AND present = 1") suspend fun count(playlistId: Long, kind: VodKind): Int
    @Update suspend fun update(items: List<VodItemEntity>)
    @Query("UPDATE vod_items SET present = 0 WHERE id IN (:ids)") suspend fun markAbsent(ids: List<Long>)
    @Query("DELETE FROM vod_items WHERE playlistId = :playlistId AND present = 0 AND id NOT IN (SELECT itemId FROM vod_favorites) AND id NOT IN (SELECT itemId FROM vod_progress)") suspend fun purgeAbsent(playlistId: Long)

    // Episodes

    @Query("SELECT * FROM vod_episodes WHERE itemId = :itemId ORDER BY season, number, id") suspend fun episodes(itemId: Long): List<VodEpisodeEntity>
    @Query("DELETE FROM vod_episodes WHERE itemId = :itemId") suspend fun deleteEpisodes(itemId: Long)
    @Query("DELETE FROM vod_episodes WHERE itemId IN (SELECT id FROM vod_items WHERE playlistId = :playlistId)") suspend fun deleteEpisodesOf(playlistId: Long)
    @Insert suspend fun insertEpisodes(episodes: List<VodEpisodeEntity>)
    @Transaction suspend fun replaceEpisodes(itemId: Long, episodes: List<VodEpisodeEntity>) { deleteEpisodes(itemId); insertEpisodes(episodes) }

    // What people do

    @Upsert suspend fun saveFavorite(favorite: VodFavoriteEntity)
    @Query("DELETE FROM vod_favorites WHERE itemId = :itemId") suspend fun removeFavorite(itemId: Long)
    @Query("SELECT * FROM vod_progress WHERE itemId = :itemId") suspend fun progress(itemId: Long): List<VodProgressEntity>
    @Upsert suspend fun saveProgress(progress: VodProgressEntity)
    @Query("DELETE FROM vod_progress WHERE itemId = :itemId") suspend fun forget(itemId: Long)
    @Query("DELETE FROM vod_progress") suspend fun forgetAll()
}

val VodInsert = BulkInsert<VodItemEntity>("vod_items", listOf("playlistId", "kind", "key", "title", "providerId", "url", "extension", "poster", "categoryId", "country", "year", "rating", "adult", "addedAt", "present", "userAgent", "referrer")) { v ->
    arrayOf(v.playlistId, v.kind.name, v.key, v.title, v.providerId, v.url, v.extension, v.poster, v.categoryId, v.country, v.year, v.rating, if (v.adult) 1 else 0, v.addedAt, if (v.present) 1 else 0, v.userAgent, v.referrer)
}
