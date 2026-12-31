package tv.kliq.core

import org.junit.Assert.*
import org.junit.Test
import tv.kliq.core.playlist.M3uEntry
import tv.kliq.core.playlist.M3uParser
import tv.kliq.core.vod.EpisodeName
import tv.kliq.core.vod.VodTitle
import tv.kliq.core.vod.VodTitles
import tv.kliq.core.xtream.XtreamAccount
import tv.kliq.core.xtream.XtreamDecoder
import tv.kliq.core.xtream.XtreamEndpoints

class VodTest {
    @Test fun `takes titles apart`() {
        fun t(raw: String, home: String? = null) = VodTitles.parse(raw, home)
        assertEquals(VodTitle("Salt Road", 2019, "FR"), t("FR - Salt Road (2019)")); assertEquals(VodTitle("Salt Road", 2019, null), t("EN - Salt Road - 2019")); assertEquals(VodTitle("Salt Road", null, "FR"), t("4K | FR - Salt Road")); assertEquals(VodTitle("Salt Road", null, "DE"), t("|DE| Salt Road"))
        assertEquals(VodTitle("Salt Road", null, "IT"), t("IT - Salt Road", "IT")); assertEquals(VodTitle("Salt Road", null, "IT"), t("IT| Salt Road")); assertEquals("the category knows best", "FR", t("Salt Road", "FR").country)
        for (same in listOf("IT: Part Two", "E.T. the Visitor", "X-Men", "Blade Runner 2049", "1917", "(500) Days", "UP", "WALL-E", "ET - The Visitor", "Se7en", "2012", "US", "M*A*S*H", "AI: The Rising")) { val r = t(same); assertEquals(same, r.title); assertNull(same, r.country); assertNull(same, r.year) }
        assertEquals(VodTitle("2012", 2009, null), t("2012 (2009)"))
    }

    @Test fun `takes episode names apart`() {
        assertEquals(EpisodeName("Mill Lane", 2, 5, "The Return"), VodTitles.episode("Mill Lane S02E05 The Return")); assertEquals(EpisodeName("Mill Lane", 2, 5, null), VodTitles.episode("Mill Lane - S02 E05")); assertEquals(EpisodeName("Mill Lane", 1, 12, "End"), VodTitles.episode("Mill.Lane.1x12.End".replace("Mill.Lane", "Mill Lane")))
        assertNull(VodTitles.episode("The Matrix")); assertNull(VodTitles.episode("Apollo 13")); assertNull(VodTitles.episode("S01E01"))
        assertTrue(VodTitles.isAdult("XXX | Clips")); assertTrue(VodTitles.isAdult("For Adults")); assertTrue(VodTitles.isAdult("18+")); assertFalse(VodTitles.isAdult("Young Adulthood")); assertFalse(VodTitles.isAdult("Action"))
    }

    @Test fun `reads provider lists however they are typed`() {
        val movies = XtreamDecoder.movies("""[{"num":1,"name":"Salt Road","stream_type":"movie","stream_id":"9","stream_icon":"http://p/a.jpg","rating":"7.5","added":"1700000000","category_id":"4","container_extension":"MKV"},{"name":"No id"},{"name":"B","stream_id":10,"stream_icon":"","rating":0,"added":null,"category_ids":[7],"container_extension":"../x","is_adult":"1"}]""".byteInputStream()).toList()
        assertEquals(2, movies.size); movies[0].run { assertEquals("9", id); assertEquals(7.5f, rating); assertEquals(1_700_000_000_000, addedAt); assertEquals("mkv", extension); assertFalse(adult) }
        movies[1].run { assertNull(poster); assertNull(rating); assertNull("an ending that could change the address is dropped", extension); assertEquals("7", categoryId); assertTrue(adult) }
        XtreamDecoder.series("""[{"series_id":3,"name":"Mill Lane","cover":"http://p/c.jpg","releaseDate":"2021-04-01","last_modified":"1700000001","category_id":"2"}]""".byteInputStream()).single().run { assertEquals("3", id); assertEquals(2021, year); assertEquals("http://p/c.jpg", poster) }
    }

    @Test fun `reads details with parts missing`() {
        XtreamDecoder.movieInfo("""{"info":{"plot":"A road.","duration_secs":5400,"releasedate":"2019-02-03","backdrop_path":["http://p/b.jpg"],"cast":"A, B","rating":6},"movie_data":{"container_extension":"mp4"}}""".byteInputStream()).run { assertEquals("A road.", plot); assertEquals(5400, seconds); assertEquals(2019, year); assertEquals("http://p/b.jpg", backdrop); assertEquals("mp4", extension) }
        assertNull(XtreamDecoder.movieInfo("""{"info":[],"movie_data":[]}""".byteInputStream()).plot); assertNull(XtreamDecoder.movieInfo("[]".byteInputStream()).plot)
        val e = """{"id":"51","episode_num":2,"title":"Two","container_extension":"mkv","info":{"duration":"00:42:10","plot":"p"}},{"id":"50","episode_num":"1","title":"One","info":[]}"""
        XtreamDecoder.seriesInfo("""{"seasons":[],"info":{"plot":"s"},"episodes":{"2":[{"id":"60","episode_num":1}],"1":[$e]}}""".byteInputStream()).run { assertEquals(listOf("50", "51", "60"), episodes.map { it.id }); assertEquals(listOf(1, 1, 2), episodes.map { it.season }); assertEquals(2530, episodes[1].seconds) }
        assertEquals(2, XtreamDecoder.seriesInfo("""{"episodes":[[$e]]}""".byteInputStream()).episodes.size); assertEquals(0, XtreamDecoder.seriesInfo("""{"episodes":[]}""".byteInputStream()).episodes.size)
    }

    @Test fun `builds addresses`() {
        val e = XtreamEndpoints(XtreamAccount("http://tv.example:8080/", "a b", "c/d"))
        assertEquals("http://tv.example:8080/movie/a%20b/c%2Fd/9.mkv", e.movie("9", "mkv")); assertEquals("http://tv.example:8080/series/a%20b/c%2Fd/51.mp4", e.episode("51", null)); assertTrue(e.movies("4").endsWith("&action=get_vod_streams&category_id=4"))
    }

    @Test fun `playlists hand over movies apart from channels`() {
        val live = ArrayList<M3uEntry>(); val vod = ArrayList<M3uEntry>()
        val s = M3uParser.parse("#EXTM3U\n#EXTINF:-1,Live\nhttp://h/1.ts\n#EXTINF:-1 tvg-logo=\"http://p/a.jpg\" group-title=\"Films\",Salt Road\nhttp://h/movie/u/p/9.mkv\n#EXTINF:-1,Mill Lane S01E02\nhttp://h/series/u/p/10.mp4".reader(), onDemandEntry = vod::add, onEntry = live::add)
        assertEquals(listOf("Live"), live.map { it.name }); assertEquals(listOf("Salt Road", "Mill Lane S01E02"), vod.map { it.name }); assertEquals("Films", vod[0].group); assertEquals(1, s.channels); assertEquals(2, s.onDemand)
    }
}
