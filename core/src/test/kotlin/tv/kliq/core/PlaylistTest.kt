package tv.kliq.core

import java.io.StringReader
import org.junit.Assert.*
import org.junit.Test
import tv.kliq.core.playlist.*
import tv.kliq.core.security.*
import tv.kliq.core.xtream.*

class PlaylistTest {
    private fun parse(text: String, url: String? = null): Pair<List<M3uEntry>, M3uSummary> {
        val out = ArrayList<M3uEntry>()
        val summary = M3uParser.parse(StringReader(text.trimIndent()), url) { out += it }
        return out to summary
    }

    @Test fun `reads attributes, guide address and commas inside quotes`() {
        val (items, summary) = parse("""
            #EXTM3U x-tvg-url="https://a.example/g.xml.gz,https://b.example/h.xml" 
            #EXTINF:-1 tvg-id="BBCOne.uk" tvg-name="BBC One" tvg-logo="https://l.example/1.png" group-title="UK, General;HD" tvg-chno="101",BBC One, London
            http://host.example/1.ts
        """)
        assertEquals(M3uEntry("BBC One, London", "http://host.example/1.ts", "BBCOne.uk", "BBC One", "https://l.example/1.png", "UK, General", 101), items.single())
        assertEquals(listOf("https://a.example/g.xml.gz", "https://b.example/h.xml"), summary.epgUrls)
    }

    @Test fun `accepts BOM, CRLF, unquoted values, missing header and group lines`() {
        val (items, _) = parse("\uFEFF#EXTINF:-1 tvg-id=cnn.us,CNN\r\n#EXTGRP:News\r\nhttp://h.example/cnn\r\n")
        assertEquals("CNN", items.single().name); assertEquals("cnn.us", items.single().tvgId); assertEquals("News", items.single().group)
    }

    @Test fun `keeps the title when a quote is never closed`() {
        val (items, _) = parse("#EXTM3U\n#EXTINF:-1 tvg-name=\"Broken group-title=\"X\",Sky News\nhttp://h.example/s\n#EXTINF:-1 tvg-id=\"abc,Next One\nhttp://h.example/n")
        assertEquals("Next One", items[1].name)
    }

    @Test fun `reads per-stream headers`() {
        val (items, _) = parse("""
            #EXTM3U
            #EXTINF:-1,A
            #EXTVLCOPT:http-user-agent=Player/1
            #EXTVLCOPT:http-referrer=https://r.example/
            http://h.example/a.m3u8
            #EXTINF:-1,B
            http://h.example/b.m3u8|User-Agent=Other%2F2&Referer=https://q.example/
            #EXTINF:-1,C
            http://h.example/c.m3u8
        """)
        assertEquals("Player/1" to "https://r.example/", items[0].userAgent to items[0].referrer)
        assertEquals("Other/2" to "https://q.example/", items[1].userAgent to items[1].referrer)
        assertEquals("http://h.example/b.m3u8", items[1].url)
        assertNull("headers must not leak to the next channel", items[2].userAgent)
    }

    @Test fun `counts movies and series without importing them`() {
        val (items, summary) = parse("#EXTM3U\n#EXTINF:-1,Film\nhttp://h.example/movie/u/p/1.mkv\n#EXTINF:-1,Live\nhttp://h.example/live/u/p/2.ts\n#EXTINF:-1,Bad\nnot a url")
        assertEquals(listOf("Live"), items.map { it.name }); assertEquals(1, summary.onDemandSkipped); assertEquals(1, summary.invalidSkipped)
    }

    @Test fun `treats an HLS stream address as one channel`() {
        val (items, _) = parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlow.m3u8", "https://h.example/news.m3u8?t=1")
        assertEquals("https://h.example/news.m3u8?t=1", items.single().url); assertEquals("news", items.single().name)
    }

    @Test(expected = NotAPlaylistException::class) fun `rejects a web page`() { parse("<!DOCTYPE html>\n<html></html>") }
    @Test(expected = NotAPlaylistException::class) fun `rejects unrelated text`() { parse("hello\nworld") }

    @Test fun `parses a large playlist in constant memory`() {
        // 200,000 entries is about 40 MB of text. The test JVM is capped at 256 MB.
        val lines = generateSequence(0) { it + 1 }.take(200_000).iterator()
        var buffer = "#EXTM3U\n"; var at = 0
        val reader = object : java.io.Reader() {
            override fun close() = Unit
            override fun read(c: CharArray, off: Int, len: Int): Int {
                if (at == buffer.length) { if (!lines.hasNext()) return -1; val i = lines.next(); at = 0; buffer = "#EXTINF:-1 tvg-id=\"ch$i.us\" tvg-logo=\"https://logo.example/$i.png\" group-title=\"Group ${i % 90}\",Channel $i HD\nhttp://host.example:8080/live/user/pass/$i.ts\n" }
                val n = minOf(len, buffer.length - at); buffer.toCharArray(c, off, at, at + n); at += n; return n
            }
        }
        var n = 0; val t = System.nanoTime()
        M3uParser.parse(reader) { n++ }
        println("M3U: 200,000 entries in ${(System.nanoTime() - t) / 1_000_000} ms"); assertEquals(200_000, n)
    }

    @Test fun `identity survives changed addresses and numbers duplicates`() {
        fun keys() = ChannelIdentity().run { listOf(keyFor(null, "a.us", "A"), keyFor(null, "A.us", " a "), keyFor(null, null, "B"), keyFor("7", "x", "C")) }
        assertEquals(listOf("t:a.us|a", "t:a.us|a#2", "n:b", "p:7"), keys()); assertEquals(keys(), keys())
    }

    @Test fun `credentials are masked in whole segments only and restored`() {
        val mask = CredentialMask.fromPlaylistUrl("http://h.example/get.php?username=sports&password=s3cret&type=m3u")!!
        val url = "http://h.example/sportsnet/live/sports/s3cret/1.ts?u=sports&p=s3cret"
        val masked = mask.mask(url)
        assertFalse("s3cret" in masked); assertTrue("/sportsnet/" in masked); assertFalse("/sports/" in masked)
        assertEquals(url, mask.unmask(masked))
        assertNull(CredentialMask.fromPlaylistUrl("https://h.example/list.m3u"))
    }

    @Test fun `redacts addresses and credentials`() {
        val safe = Redactor.redact("Failed http://bob:pw@h.example:80/live/bob/s3cret/1.ts username=bob password=s3cret")
        assertFalse("bob" in safe); assertFalse("s3cret" in safe); assertTrue("h.example" in safe)
    }

    @Test fun `tidies typed addresses`() {
        fun url(s: String) = (AddressInput.normalize(s) as? AddressInput.Result.Valid)?.url
        fun why(s: String) = (AddressInput.normalize(s) as? AddressInput.Result.Invalid)?.reason
        assertEquals("http://h.example:8080", url(" h.example:8080 ")); assertEquals("https://h.example/a.m3u", url("h.example/a.m3u"))
        assertEquals("http://192.168.1.5/x", url("http://192.168.1.5/x")); assertEquals("http://localhost:80/a", url("http://localhost:80/a"))
        assertEquals(AddressInput.Reason.EMPTY, why("  ")); assertEquals(AddressInput.Reason.UNSUPPORTED_SCHEME, why("ftp://h.example"))
        assertEquals(AddressInput.Reason.NO_HOST, why("playlist")); assertEquals(AddressInput.Reason.CONTAINS_SPACE, why("h.example/a b"))
        assertEquals(listOf("https://h.example", "http://h.example"), AddressInput.candidates("h.example"))
        assertEquals(listOf("http://h.example:8080", "https://h.example:8080"), AddressInput.candidates("h.example:8080"))
        assertEquals("never drops encryption that was asked for", listOf("https://h.example"), AddressInput.candidates("https://h.example")); assertEquals(emptyList<String>(), AddressInput.candidates("nonsense"))
    }

    @Test fun `builds Xtream addresses`() {
        val e = XtreamEndpoints(XtreamAccount("http://h.example:80/player_api.php?x=1", "a b", "p&q"))
        assertEquals("http://h.example:80/player_api.php?username=a%20b&password=p%26q", e.login)
        assertEquals("http://h.example:80/live/a%20b/p%26q/9.m3u8", e.stream("9", "m3u8"))
    }

    @Test fun `reads Xtream logins`() {
        fun login(s: String) = XtreamDecoder.login(s.byteInputStream(), now = 2_000_000L)
        assertEquals(XtreamStatus.ACTIVE, login("""{"user_info":{"auth":1,"status":"Active","exp_date":"9999999999","max_connections":"2"}}""").status)
        assertEquals(XtreamStatus.EXPIRED, login("""{"user_info":{"auth":1,"status":"Active","exp_date":"1000"}}""").status)
        assertNull(login("""{"user_info":{"auth":1,"status":"Active","exp_date":null}}""").expiresAt)
        assertEquals(XtreamStatus.REJECTED, login("""{"user_info":{"auth":0}}""").status); assertEquals(XtreamStatus.REJECTED, login("[]").status)
    }

    @Test fun `reads inconsistent Xtream streams`() {
        val s = XtreamDecoder.streams("""[{"num":1,"name":"A","stream_type":"live","stream_id":5,"stream_icon":"","epg_channel_id":null,"category_id":"3"},{"num":"2","name":"B","stream_id":"6","stream_icon":"https://i.example/b.png"},{"name":"Film","stream_type":"movie","stream_id":7},[],{"name":null,"stream_id":8}]""".byteInputStream()).toList()
        assertEquals(listOf(XtreamStream("5", "A", 1, null, null, "3"), XtreamStream("6", "B", 2, "https://i.example/b.png", null, null)), s)
    }
}
