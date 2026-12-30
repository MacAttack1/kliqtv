package tv.kliq.core.epg

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What is known about the right to use a source's data. Shown to the person before they turn it on. */
@Serializable
enum class SourceRights {
    /** Published under terms that allow this use. */
    OPEN,
    /** Publicly reachable, but no terms were found. Never enabled without the person choosing it. */
    UNSTATED,
}

@Serializable
data class RegistrySource(
    val id: String,
    val name: String,
    /** ISO 3166-1 alpha-2. Empty means the source is not tied to a country. */
    val countries: List<String> = emptyList(),
    val url: String,
    val homepage: String? = null,
    val rights: SourceRights = SourceRights.UNSTATED,
    val updateHours: Int = 24,
    /** Lower is preferred. */
    val priority: Int = 100,
    /** Rough compressed size, so the app can warn before a big download on a small device. */
    val sizeMb: Int? = null,
    val note: String? = null,
) {
    /** General listings for a country. Specialist and very large files are offered but not preselected. */
    val recommended: Boolean get() = priority < 60
}

/**
 * The list of known guide sources. A copy ships in the app and a newer one can be fetched, so a dead
 * source can be replaced without an app release.
 */
@Serializable
data class SourceRegistry(val schema: Int, val revision: Int, val updated: String, val sources: List<RegistrySource>) {

    /** Sources for the chosen countries, best first. A source covering several is listed once. */
    fun forCountries(countries: Set<String>): List<RegistrySource> =
        sources.filter { it.countries.any(countries::contains) }
            .distinctBy { it.url }
            .sortedWith(compareBy({ it.priority }, { source -> -source.countries.count(countries::contains) }, { it.name }))

    companion object {
        const val SCHEMA = 1
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** Returns null for anything unusable, so a bad download never replaces a working registry. */
        fun parse(text: String): SourceRegistry? = runCatching { json.decodeFromString<SourceRegistry>(text) }.getOrNull()
            ?.takeIf { it.schema == SCHEMA }
            ?.let { r -> r.copy(sources = r.sources.filter { it.id.isNotBlank() && it.url.startsWith("https://") }.distinctBy { it.id }) }
            ?.takeIf { it.sources.isNotEmpty() }

        fun newer(bundled: SourceRegistry, downloaded: SourceRegistry?): SourceRegistry =
            if (downloaded != null && downloaded.revision > bundled.revision) downloaded else bundled
    }
}

enum class SourceState { NEVER_LOADED, HEALTHY, STALE, FAILING }

data class SourceHealth(val lastSuccess: Long?, val lastAttempt: Long?, val failures: Int) {
    fun state(now: Long, intervalHours: Int): SourceState = when {
        failures >= 3 -> SourceState.FAILING
        lastSuccess == null -> if (failures > 0) SourceState.FAILING else SourceState.NEVER_LOADED
        now - lastSuccess > intervalHours * HOUR * 3 -> SourceState.STALE
        else -> SourceState.HEALTHY
    }

    /** Waits longer after each failure, up to a day, so a dead server is not hammered. */
    fun nextAttempt(intervalHours: Int): Long = when {
        lastAttempt == null -> 0L
        failures == 0 -> lastAttempt + intervalHours * HOUR
        else -> lastAttempt + minOf(24 * HOUR, HOUR / 2 shl (failures - 1).coerceAtMost(6))
    }

    private companion object { const val HOUR = 3_600_000L }
}
