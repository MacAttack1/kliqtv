package tv.kliq.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import tv.kliq.core.category.ChannelCountry

enum class ThemeMode { DARK, LIGHT, SYSTEM }
enum class Accent { AMBER, TIDE, IRIS, CORAL, SKY }
enum class LiveLayout { LIST, GUIDE }
enum class StartScreen { HOME, LIVE, LAST_CHANNEL }
enum class AspectMode { FIT, FILL, ZOOM }
enum class BufferMode { LOW_DELAY, BALANCED, STABLE }
enum class LogoSize { SMALL, MEDIUM, LARGE }
enum class HomeSection { CONTINUE, WATCHING, FAVORITES, RECENT, ON_NOW, CATEGORIES, NEW_VOD, ADDED, PLAYLISTS }

data class Settings(
    val onboarded: Boolean = false,
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.AMBER,
    val countries: Set<String> = emptySet(),
    /** Channels, movies and series of countries nobody chose are left out unless this is on. */
    val showOtherCountries: Boolean = false,
    val liveLayout: LiveLayout = LiveLayout.LIST,
    val startScreen: StartScreen = StartScreen.HOME,
    val aspect: AspectMode = AspectMode.FIT,
    val buffer: BufferMode = BufferMode.BALANCED,
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
    val subtitlesOn: Boolean = false,
    val logoSize: LogoSize = LogoSize.MEDIUM,
    val guideHours: Int = 24,
    val refreshOnWifiOnly: Boolean = false,
    val lastChannel: Long? = null,
    val lastFilter: String = "all",
    val hiddenFilters: Set<String> = emptySet(),
    val favoriteFilters: Set<String> = emptySet(),
    val homeSections: List<HomeSection> = HomeSection.entries,
    val pictureInPicture: Boolean = true,
    /** Interface language, or null to follow the device. */
    val language: String? = null,
    /** Which version of the country rules last sorted the playlists. */
    val countryRules: Int = 0,
) {
    /** The countries lists are limited to, or an empty set for no limit. */
    val countryLimit: Set<String> get() = if (showOtherCountries) emptySet() else ChannelCountry.wanted(countries)
}

private val Context.settingsStore by preferencesDataStore("settings")

class SettingsStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.settingsStore)

    val settings: Flow<Settings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::read).distinctUntilChanged()

    suspend fun current(): Settings = settings.first()

    suspend fun update(change: (Settings) -> Settings) {
        store.edit { p ->
            val s = change(read(p))
            p[ONBOARDED] = s.onboarded; p[THEME] = s.theme.name; p[ACCENT] = s.accent.name; p[COUNTRIES] = s.countries; p[OTHER_COUNTRIES] = s.showOtherCountries
            p[LAYOUT] = s.liveLayout.name; p[START] = s.startScreen.name; p[ASPECT] = s.aspect.name; p[BUFFER] = s.buffer.name
            p.setOrRemove(AUDIO, s.audioLanguage); p.setOrRemove(SUBTITLE, s.subtitleLanguage); p[SUBTITLES_ON] = s.subtitlesOn
            p[LOGO] = s.logoSize.name; p[GUIDE_HOURS] = s.guideHours; p[WIFI] = s.refreshOnWifiOnly; p.setOrRemove(LAST_CHANNEL, s.lastChannel)
            p[LAST_FILTER] = s.lastFilter; p[HIDDEN_FILTERS] = s.hiddenFilters; p[FAVORITE_FILTERS] = s.favoriteFilters
            p[HOME] = s.homeSections.joinToString(",") { it.name }; p[HOME_KNOWN] = HomeSection.entries.joinToString(",") { it.name }; p[PIP] = s.pictureInPicture; p.setOrRemove(LANGUAGE, s.language); p[COUNTRY_RULES] = s.countryRules
        }
    }

    private fun read(p: Preferences): Settings {
        val d = Settings()
        return Settings(
            onboarded = p[ONBOARDED] ?: d.onboarded, theme = p[THEME].enum(d.theme), accent = p[ACCENT].enum(d.accent), countries = p[COUNTRIES] ?: d.countries, showOtherCountries = p[OTHER_COUNTRIES] ?: d.showOtherCountries,
            liveLayout = p[LAYOUT].enum(d.liveLayout), startScreen = p[START].enum(d.startScreen), aspect = p[ASPECT].enum(d.aspect), buffer = p[BUFFER].enum(d.buffer),
            audioLanguage = p[AUDIO], subtitleLanguage = p[SUBTITLE], subtitlesOn = p[SUBTITLES_ON] ?: d.subtitlesOn, logoSize = p[LOGO].enum(d.logoSize),
            guideHours = p[GUIDE_HOURS] ?: d.guideHours, refreshOnWifiOnly = p[WIFI] ?: d.refreshOnWifiOnly, lastChannel = p[LAST_CHANNEL], lastFilter = p[LAST_FILTER] ?: d.lastFilter,
            hiddenFilters = p[HIDDEN_FILTERS] ?: d.hiddenFilters, favoriteFilters = p[FAVORITE_FILTERS] ?: d.favoriteFilters,
            homeSections = homeSections(p[HOME], p[HOME_KNOWN]),
            pictureInPicture = p[PIP] ?: d.pictureInPicture, language = p[LANGUAGE], countryRules = p[COUNTRY_RULES] ?: 0,
        )
    }

    /** Rows added by a newer version appear by themselves. A row somebody took away stays away. */
    private fun homeSections(saved: String?, known: String?): List<HomeSection> {
        if (saved == null) return HomeSection.entries
        val list = saved.split(',').mapNotNull { n -> HomeSection.entries.find { it.name == n } }.toMutableList(); val seen = known?.split(',') ?: FIRST_SECTIONS
        for (s in HomeSection.entries) if (s.name !in seen) list.add((list.indexOf(HomeSection.entries.getOrNull(s.ordinal - 1)) + 1).takeIf { it > 0 } ?: list.size, s)
        return list
    }

    private inline fun <reified T : Enum<T>> String?.enum(default: T): T = this?.let { n -> enumValues<T>().find { it.name == n } } ?: default
    private fun <T> androidx.datastore.preferences.core.MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) { if (value == null) remove(key) else this[key] = value }

    private companion object {
        val FIRST_SECTIONS = listOf("CONTINUE", "FAVORITES", "RECENT", "ON_NOW", "CATEGORIES", "ADDED", "PLAYLISTS")
        val COUNTRY_RULES = androidx.datastore.preferences.core.intPreferencesKey("country_rules")
        val ONBOARDED = booleanPreferencesKey("onboarded"); val THEME = stringPreferencesKey("theme"); val ACCENT = stringPreferencesKey("accent")
        val COUNTRIES = stringSetPreferencesKey("countries"); val OTHER_COUNTRIES = booleanPreferencesKey("other_countries"); val HOME_KNOWN = stringPreferencesKey("home_sections_known"); val LAYOUT = stringPreferencesKey("live_layout"); val START = stringPreferencesKey("start_screen")
        val ASPECT = stringPreferencesKey("aspect"); val BUFFER = stringPreferencesKey("buffer"); val AUDIO = stringPreferencesKey("audio_language")
        val SUBTITLE = stringPreferencesKey("subtitle_language"); val SUBTITLES_ON = booleanPreferencesKey("subtitles_on"); val LOGO = stringPreferencesKey("logo_size")
        val GUIDE_HOURS = intPreferencesKey("guide_hours"); val WIFI = booleanPreferencesKey("refresh_wifi_only"); val LAST_CHANNEL = longPreferencesKey("last_channel")
        val LAST_FILTER = stringPreferencesKey("last_filter"); val HIDDEN_FILTERS = stringSetPreferencesKey("hidden_filters"); val FAVORITE_FILTERS = stringSetPreferencesKey("favorite_filters")
        val HOME = stringPreferencesKey("home_sections"); val PIP = booleanPreferencesKey("pip"); val LANGUAGE = stringPreferencesKey("language")
    }
}
