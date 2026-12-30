package tv.kliq.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Schema changes need a migration and a test that runs it against the exported schema in
 * app/schemas. Destructive fallback is deliberately absent, because it would erase favorites.
 */
@Database(
    version = 1,
    entities = [
        PlaylistEntity::class, ChannelEntity::class, ChannelPrefsEntity::class, WatchEntity::class, CustomGroupEntity::class, CustomGroupMemberEntity::class,
        EpgSourceEntity::class, EpgChannelEntity::class, EpgMatchEntity::class, ProgrammeEntity::class, ChannelFts::class, ProgrammeFts::class, RecentSearchEntity::class,
    ],
)
abstract class KliqDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun channels(): ChannelDao
    abstract fun groups(): GroupDao
    abstract fun epg(): EpgDao
    abstract fun searches(): SearchDao

    companion object {
        fun open(context: Context): KliqDatabase = Room.databaseBuilder(context, KliqDatabase::class.java, "kliq.db")
            // Readers keep working while a refresh writes, so lists stay smooth during updates.
            .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    }
}
