package tv.kliq.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

/** Version 2 adds movies and series, and reads countries better. Every playlist is due again, so both reach what is already saved. */
class MoviesAndCountries : AutoMigrationSpec { override fun onPostMigrate(db: SupportSQLiteDatabase) = db.execSQL("UPDATE playlists SET lastAttempt = NULL") }

/**
 * Schema changes need a migration and a test that runs it against the exported schema in
 * app/schemas. Destructive fallback is deliberately absent, because it would erase favorites.
 */
@Database(
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2, spec = MoviesAndCountries::class)],
    entities = [
        PlaylistEntity::class, ChannelEntity::class, ChannelPrefsEntity::class, WatchEntity::class, CustomGroupEntity::class, CustomGroupMemberEntity::class,
        EpgSourceEntity::class, EpgChannelEntity::class, EpgMatchEntity::class, ProgrammeEntity::class, ChannelFts::class, ProgrammeFts::class, RecentSearchEntity::class,
        VodCategoryEntity::class, VodItemEntity::class, VodEpisodeEntity::class, VodFavoriteEntity::class, VodProgressEntity::class, VodFts::class,
    ],
)
abstract class KliqDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun channels(): ChannelDao
    abstract fun groups(): GroupDao
    abstract fun epg(): EpgDao
    abstract fun searches(): SearchDao
    abstract fun vod(): VodDao

    companion object {
        fun open(context: Context): KliqDatabase = Room.databaseBuilder(context, KliqDatabase::class.java, "kliq.db")
            // Readers keep working while a refresh writes, so lists stay smooth during updates.
            .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    }
}
