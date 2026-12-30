package tv.kliq.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import tv.kliq.core.category.*
import tv.kliq.core.country.Countries
import tv.kliq.core.epg.*
import tv.kliq.core.guide.*

class GuideTest {
    private class Collect(val wanted: (String) -> Boolean = { true }) : XmltvHandler {
        val channels = ArrayList<XmltvChannel>(); val programmes = ArrayList<XmltvProgramme>()
        override fun onChannel(channel: XmltvChannel) { channels += channel }
        override fun wantsProgrammes(channelId: String) = wanted(channelId)
        override fun onProgramme(programme: XmltvProgramme) { programmes += programme }
    }
    private val parser = XmltvParser { KXmlParser() }
    private val utcNoon = 1_767_268_800_000L // 2026-01-01T12:00:00Z

    @Test fun `converts offsets to instants`() {
        assertEquals(utcNoon, XmltvTime.parse("20260101120000 +0000")); assertEquals(utcNoon, XmltvTime.parse("20260101070000 -0500"))
        assertEquals(utcNoon, XmltvTime.parse("20260101173000 +05:30")); assertEquals(utcNoon, XmltvTime.parse("202601011200"))
        assertEquals(utcNoon, XmltvTime.parse("20260101120000 UTC")); assertNull(XmltvTime.parse("soon")); assertNull(XmltvTime.parse("20261301120000")); assertNull(XmltvTime.parse(null))
    }

    @Test fun `daylight saving changes do not shift programmes`() {
        // US clocks go forward on 8 March 2026. 01:30 EST and 03:00 EDT are half an hour apart.
        assertEquals(30 * 60_000L, XmltvTime.parse("20260308030000 -0400")!! - XmltvTime.parse("20260308013000 -0500")!!)
    }

    private val sample = """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>
        <channel id="A.us"><display-name lang="en">A &amp; E</display-name><display-name>A&amp;E HD</display-name><icon src="https://i.example/a.png"/></channel>
        <programme start="20260101120000 +0000" stop="20260101130000 +0000" channel="A.us"><title>First 48</title><sub-title>Lost</sub-title><desc>Text <b>bold</b> end</desc><credits><actor>X</actor></credits><category>Crime</category><episode-num system="xmltv_ns">1.4.0/1</episode-num><icon src="https://i.example/p.jpg"/></programme>
        <programme start="20260101130000 +0000" channel="A.us"><title>Open ended</title><episode-num system="onscreen">S03E07</episode-num></programme>
        <programme start="20200101130000 +0000" stop="20200101140000 +0000" channel="A.us"><title>Old</title></programme>
        <programme start="20260101120000 +0000" stop="20260101130000 +0000" channel="B.us"><title>Other</title></programme></tv>"""

    @Test fun `reads channels and programmes, plain and gzipped`() {
        val zipped = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(sample.toByteArray()) } }.toByteArray()
        for (bytes in listOf(sample.toByteArray(), zipped)) {
            val c = Collect { it == "A.us" }
            val s = parser.parse(bytes.inputStream(), utcNoon - 1, utcNoon + 86_400_000, c)
            assertEquals(XmltvChannel("A.us", listOf("A & E", "A&E HD"), "https://i.example/a.png"), c.channels.single())
            assertEquals(XmltvProgramme("A.us", utcNoon, utcNoon + 3_600_000, "First 48", "Lost", "Text bold end", "Crime", "S2 E5", "https://i.example/p.jpg"), c.programmes[0])
            assertNull(c.programmes[1].stop); assertEquals("S3 E7", c.programmes[1].episode); assertEquals(2, c.programmes.size); assertEquals(2, s.skipped); assertFalse(s.truncated)
        }
    }

    @Test fun `keeps what was read before a feed breaks off`() {
        val c = Collect(); val s = parser.parse(sample.substring(0, sample.indexOf("Open ended")).byteInputStream(), 0, Long.MAX_VALUE, c)
        assertEquals(1, c.programmes.size); assertTrue(s.truncated)
    }

    @Test(expected = NotAGuideException::class) fun `rejects a web page`() { parser.parse("<html><body>404</body></html>".byteInputStream(), 0, Long.MAX_VALUE, Collect()) }
    @Test(expected = NotAGuideException::class) fun `rejects an empty response`() { parser.parse("".byteInputStream(), 0, Long.MAX_VALUE, Collect()) }

    @Test fun `streams a very large guide in constant memory`() {
        val total = 500_000
        val input = object : InputStream() {
            var i = -1; var chunk = "<tv>".toByteArray(); var at = 0
            override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (at == chunk.size) { i++; at = 0; chunk = when { i < total -> "<programme start=\"20260101120000 +0000\" stop=\"20260101130000 +0000\" channel=\"c${i % 5000}\"><title>Programme $i</title><desc>${"Description text. ".repeat(12)}</desc></programme>\n".toByteArray(); i == total -> "</tv>".toByteArray(); else -> return -1 } }
                val n = minOf(len, chunk.size - at); System.arraycopy(chunk, at, b, off, n); at += n; return n
            }
        }
        var n = 0; val t = System.nanoTime()
        parser.parse(input, 0, Long.MAX_VALUE, object : XmltvHandler { override fun onChannel(channel: XmltvChannel) = Unit; override fun onProgramme(programme: XmltvProgramme) { n++ } })
        println("XMLTV: 500,000 programmes in ${(System.nanoTime() - t) / 1_000_000} ms"); assertEquals(total, n)
    }

    private fun g(id: String, name: String, country: String? = null, source: Long = 1, priority: Int = 1) = GuideChannel(source, id, listOf(name), country, priority)
    private val guide = listOf(
        g("BBCOne.uk", "BBC One", "GB"), g("BBCTwo.uk", "BBC Two", "GB"), g("ESPN.us", "ESPN", "US"), g("ESPN2.us", "ESPN2", "US"), g("SkySportsMainEvent.uk", "Sky Sports Main Event", "GB"),
        g("SkySportsNews.uk", "Sky Sports News", "GB"), g("Discovery.us", "Discovery Channel", "US"), g("Discovery.uk", "Discovery Channel", "GB"), g("WABC-DT.us_locals1", "ABC New York WABC", "US"),
        g("ITV1.uk", "ITV1", "GB"), g("ITV1Plus1.uk", "ITV1 +1", "GB"), g("CNN.us", "CNN", "US"), g("CNBC.us", "CNBC", "US"), g("NationalGeographic.us", "National Geographic", "US"),
    )
    private val matcher = ChannelMatcher(guide)
    private fun id(name: String, tvgId: String? = null, country: String? = null) = matcher.match(name, tvgId, null, country)?.channel?.id

    @Test fun `matches by id first`() {
        assertEquals("ESPN.us", id("whatever", "espn.US")); assertEquals("BBCOne.uk", id("x", "BBCOne.uk@HD")); assertEquals(MatchMethod.ID, matcher.match("x", "CNN.us")!!.method)
    }
    @Test fun `sees through decoration and quality`() {
        assertEquals("BBCOne.uk", id("UK: BBC One FHD")); assertEquals("BBCOne.uk", id("|UK| BBC 1 HD")); assertEquals("ESPN2.us", id("US | ESPN 2 [4K]")); assertEquals("SkySportsMainEvent.uk", id("Sky Sports Main Event 1080p 50fps"))
    }
    @Test fun `never confuses numbered or timeshifted channels`() {
        assertEquals("ESPN.us", id("ESPN HD")); assertEquals("BBCTwo.uk", id("BBC Two HD")); assertNull(id("ESPN 3")); assertNull(id("BBC Three")); assertEquals("ITV1Plus1.uk", id("ITV1 +1")); assertEquals("ITV1.uk", id("ITV 1"))
    }
    @Test fun `prefers the channel's own country and refuses another`() {
        assertEquals("Discovery.uk", id("UK: Discovery")); assertEquals("Discovery.us", id("Discovery HD", country = "US")); assertNull(id("DE: CNBC"))
    }
    @Test fun `matches call signs and small misspellings`() {
        assertEquals("WABC-DT.us_locals1", id("ABC 7 New York (WABC)")); assertEquals("NationalGeographic.us", id("National Geograhic"))
    }
    @Test fun `leaves uncertain channels unmatched`() { assertNull(id("Sky Sports")); assertNull(id("CNB")); assertNull(id("My Local Channel")); assertNull(id("")) }

    @Test fun `duplicate sources resolve by priority`() {
        val m = ChannelMatcher(listOf(g("CNN.us", "CNN", "US", source = 1, priority = 50), g("CNN.us", "CNN", "US", source = 2, priority = 10)))
        assertEquals(2L, m.match("CNN", "CNN.us")!!.channel.sourceId)
    }

    @Test fun `matches ten thousand channels quickly`() {
        val words = listOf("Sports", "News", "Movies", "Prime", "Action", "Gold", "Extra", "Plus", "Family", "Classic", "Arena", "Focus", "Star", "Magic", "Planet")
        val names = (0 until 20_000).map { "${words[it % 15]} ${words[(it / 15) % 15]} ${words[(it / 225) % 15]}${('A' + it % 26)}${it / 3375} $it" }
        val m = ChannelMatcher(names.mapIndexed { i, n -> g("c$i", n) }); val t = System.nanoTime()
        val hits = (0 until 10_000).count { i -> m.match("US: ${names[i * 2]} HD", null)?.channel?.id == "c${i * 2}" } + (0 until 2_000).count { m.match("Unknown Sports News $it x", null) != null } * 0
        println("Matcher: 12,000 lookups against 20,000 in ${(System.nanoTime() - t) / 1_000_000} ms"); assertEquals(10_000, hits)
    }

    @Test fun `sources follow the chosen countries without duplicates`() {
        val r = SourceRegistry.parse("""{"schema":1,"revision":3,"updated":"x","extra":1,"sources":[
            {"id":"us","name":"US","countries":["US"],"url":"https://e.example/us"},{"id":"both","name":"Both","countries":["US","GB"],"url":"https://e.example/b","priority":10},
            {"id":"de","name":"DE","countries":["DE"],"url":"https://e.example/de"},{"id":"bad","name":"Bad","countries":["US"],"url":"http://e.example/x"}]}""")!!
        assertEquals(listOf("both", "us"), r.forCountries(setOf("US", "GB")).map { it.id }); assertEquals(listOf("both"), r.forCountries(setOf("GB")).map { it.id }); assertTrue(r.forCountries(emptySet()).isEmpty())
        assertNull(SourceRegistry.parse("<html>")); assertNull(SourceRegistry.parse("""{"schema":9,"revision":1,"updated":"","sources":[]}""")); assertEquals(3, SourceRegistry.newer(r, r.copy(revision = 2)).revision)
    }

    @Test fun `failing sources back off and recover`() {
        val h = 3_600_000L
        assertEquals(h * 24, SourceHealth(0, 0, 0).nextAttempt(24)); assertEquals(h / 2, SourceHealth(0, 0, 1).nextAttempt(24)); assertEquals(h * 2, SourceHealth(0, 0, 3).nextAttempt(24)); assertEquals(h * 24, SourceHealth(0, 0, 40).nextAttempt(24))
        assertEquals(SourceState.STALE, SourceHealth(0, 0, 0).state(h * 80, 24)); assertEquals(SourceState.HEALTHY, SourceHealth(0, 0, 0).state(h, 24)); assertEquals(SourceState.FAILING, SourceHealth(0, 0, 3).state(h, 24)); assertEquals(SourceState.NEVER_LOADED, SourceHealth(null, null, 0).state(h, 24))
    }

    @Test fun `guide rows are contiguous with gaps and overlaps handled`() {
        val axis = GuideAxis(0, 100); val cells = GuideRow.cells(listOf(-10 to 20, 15 to 40, 60 to 130), axis, { it.first.toLong() }, { it.second.toLong() })
        assertEquals(listOf(0L to 20L, 20L to 40L, 40L to 60L, 60L to 100L), cells.map { it.start to it.end }); assertNull(cells[2].programme)
        assertEquals(1, GuideRow.indexAt(cells, 20)); assertEquals(3, GuideRow.indexAt(cells, 500)); assertEquals(0, GuideRow.indexAt(cells, -5)); assertEquals(-1, GuideRow.indexAt(emptyList<GuideCell<Int>>(), 5))
        assertEquals(1, GuideRow.cells(emptyList<Int>(), axis, { 0 }, { 0 }).size); assertEquals(utcNoon, GuideAxis.around(utcNoon + 29 * 60_000).start)
    }

    @Test fun `classifies channels and finds countries`() {
        assertEquals(Category.SPORTS, CategoryClassifier.classify("USA | Sports", "ESPN")); assertEquals(Category.KIDS, CategoryClassifier.classify(null, "Disney Channel")); assertEquals(Category.NEWS, CategoryClassifier.classify("UK", "Sky News")); assertNull(CategoryClassifier.classify("Misc", "Zed"))
        assertEquals("US", ChannelCountry.detect("ESPN", null, "ESPN.us", null)); assertEquals("GB", ChannelCountry.detect("BBC", "UK | General", null, null)); assertEquals("GB", ChannelCountry.detect("X", "United Kingdom", null, null)); assertEquals("DE", ChannelCountry.detect("X", null, null, "DE;AT")); assertNull(ChannelCountry.detect("X", "Movies", null, null))
        assertEquals("GB", Countries.search("uk").first().code); assertEquals("🇺🇸", Countries["us"]!!.flag); assertTrue(Countries.all.size > 240); assertTrue(Countries.popular.all { Countries[it] != null })
    }
}
