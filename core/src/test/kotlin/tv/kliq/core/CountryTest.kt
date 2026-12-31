package tv.kliq.core

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.kliq.core.category.ChannelCountry

/** Live TV leaves out what these find, so both a miss and a false alarm matter. */
class CountryTest {
    private fun of(name: String, group: String? = null, id: String? = null) = ChannelCountry.detect(name, group, id, null)

    @Test fun `finds the country in front of a name, however it is written`() {
        for (n in listOf("FR: TF1", "FR : TF1", "FR| TF1", "|FR| TF1", "| FR | TF1", "[FR] TF1", "(FR) TF1", "FR - TF1", "FR-TF1 HD".replace("-", "- "), "FR ✦ TF1", "FR • TF1", "FR ▎TF1", "┃FR┃ TF1", "FR ★ TF1", "FR TF1", "FR HD: TF1", "FR 4K| TF1", "fr: TF1", "🇫🇷 TF1", "FRA: TF1", "FR ⚽ LIGUE 1", "##### FRANCE #####", "### FR ###", "★ FR ★ TF1"))
            assertEquals(n, "FR", of(n))
        assertEquals("GB", of("UK: BBC One")); assertEquals("US", of("USA | ESPN")); assertEquals("TR", of("TR: TRT 1")); assertEquals("DE", of("DE: Das Erste")); assertEquals("NL", of("NED| NPO 1"))
    }

    @Test fun `finds the country of a group`() {
        for (g in listOf("FR| SPORTS", "FR - CINEMA", "France", "FRANCE HD", "|FR| GENERAL", "Sports (FR)", "FR SPORTS", "🇫🇷 France", "EU | FRANCE")) assertEquals(g, "FR", of("Canal", g))
        assertEquals("GB", of("X", "England")); assertEquals("US", of("X", "New Mexico")); assertEquals("US", of("X", "US| LOCALS"))
    }

    @Test fun `leaves alone what only looks like a country`() {
        for (n in listOf("ESPN", "CNN", "TV Land", "TV: Extra", "SD | Movies", "IN Living Color", "NO LIMIT TV", "BE Sports", "AL JAZEERA", "Al Jazeera", "A&E", "DE PELICULA HD", "CH 5", "HBO 2", "MTV", "E! Entertainment", "UP TV", "De La Mora", "AMC+", "24 FR", "It: News", "4K: Sample", "VIP | Extra", "PPV: Fight", "EN: Movie", "IT Crowd"))
            assertEquals(n, if (n == "It: News") "IT" else null, of(n))
        for (g in listOf("Movies", "Sports", "TV Shows", "SD Channels", "Georgia", "Latino", "LA | LATINO", "News")) assertEquals(g, null, of("X", g))
        assertEquals(null, of("Euronews", null, "euronews.tv")); assertEquals("FR", of("TF1", null, "TF1.fr"))
    }

    @Test fun `American states are not countries`() {
        assertEquals("US", of("ABC 7 (CA)", "US| LOCALS")); assertEquals("US", of("CA: San Diego", "US| LOCALS")); assertEquals("US", of("CO | Denver 9", null, "kusa.us")); assertEquals("CA", of("CA: CBC", "Canada"))
    }

    @Test fun `AR is Arabic for Arab countries`() { assertEquals(setOf("AE", "AR"), ChannelCountry.wanted(setOf("AE"))); assertEquals(setOf("US"), ChannelCountry.wanted(setOf("US"))) }
}
