package tv.kliq.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.data.VodFilter
import tv.kliq.app.data.VodSort
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.core.vod.VodKind

@RunWith(AndroidJUnit4::class)
class VodImportTest {
    private val rig = DataRig()
    @After fun close() = rig.close()
    private fun api(action: String?, body: String) = rig.serve("/player_api.php" + (action?.let { "?$it" } ?: ""), body)
    private suspend fun titles(kind: VodKind? = VodKind.MOVIE, filter: VodFilter = VodFilter.All, sort: VodSort = VodSort.TITLE) = rig.vod.rows(rig.vod.ids(kind, filter, sort).asList()).map { it.title }
    private fun dump() = listOf("vod_items", "vod_episodes", "vod_categories", "channels").joinToString { t -> rig.db.openHelper.readableDatabase.query("SELECT * FROM $t").use { c -> buildString { while (c.moveToNext()) for (i in 0 until c.columnCount) append(c.getString(i)).append(' ') } } }

    private fun provider() {
        api(null, """{"user_info":{"auth":1,"status":"Active"}}""")
        api("get_live_categories", """[{"category_id":"1","category_name":"US| News"},{"category_id":"2","category_name":"FR| Info"}]""")
        api("get_live_streams", """[{"num":1,"name":"US: CNN","stream_id":1,"category_id":"1"},{"num":2,"name":"FR: TF1","stream_id":2,"category_id":"2"},{"num":3,"name":"Plain","stream_id":3}]""")
        api("get_vod_categories", """[{"category_id":"10","category_name":"EN | Drama"},{"category_id":"11","category_name":"FR | Action"},{"category_id":"12","category_name":"XXX Adults"}]""")
        api("get_vod_streams", """[{"num":1,"name":"EN - The Glass Harbour (2021)","stream_id":101,"stream_icon":"http://img/1.jpg","rating":"7.5","added":"1700000000","category_id":"10","container_extension":"mkv"},
            {"num":2,"name":"FR - Le Port","stream_id":102,"added":"1700000100","category_id":"11","container_extension":"mp4"},{"num":3,"name":"Hidden thing","stream_id":103,"added":"1700000200","category_id":"12","container_extension":"mp4"},
            {"num":4,"name":"Salt Road","stream_id":104,"added":"1700000300","rating":6,"category_id":"10","container_extension":"mp4"}]""")
        api("get_series_categories", """[{"category_id":"20","category_name":"Series"}]""")
        api("get_series", """[{"num":1,"name":"House on Mill Lane","series_id":201,"cover":"http://img/s.jpg","last_modified":"1700000000","category_id":"20"}]""")
        api("get_series_info", """{"info":{"name":"House on Mill Lane","plot":"A house."},"episodes":{"1":[{"id":"9001","episode_num":1,"title":"House on Mill Lane - S01E01 - The Key","container_extension":"mkv","season":1,"info":{"duration_secs":2700,"plot":"Someone arrives."}},{"id":"9002","episode_num":2,"title":"S01E02","container_extension":"mkv","season":1}],"2":[{"id":"9003","episode_num":1,"title":"Back","container_extension":"mp4","season":2}]}}""")
        api("get_vod_info", """{"info":{"plot":"A harbour.","cast":"A, B","duration_secs":"6000","backdrop_path":["http://img/b.jpg"]},"movie_data":{"stream_id":101}}""")
    }
    private suspend fun add() = rig.playlists.add(PlaylistInput.Xtream("Home", rig.url(""), "alice", "s3cret")).also { rig.playlists.refreshVod(it.id) }

    @Test fun `an Xtream login brings movies and series, and stores no login with them`() = runBlocking<Unit> {
        provider(); val p = add()
        assertEquals(listOf("Le Port", "Salt Road", "The Glass Harbour"), titles()); assertEquals(listOf("House on Mill Lane"), titles(VodKind.SERIES))
        assertEquals("newest first", listOf("Salt Road", "Le Port", "The Glass Harbour"), titles(sort = VodSort.NEWEST)); assertEquals("The Glass Harbour", titles(sort = VodSort.RATING).first())
        val saved = rig.playlists.playlists.first().single(); assertEquals(4, saved.movieCount); assertEquals(1, saved.seriesCount); assertNull(saved.vodError); assertNotNull(saved.vodSuccess)
        assertEquals("the channel list is not touched", 3, rig.channels.ids(ChannelFilter.All).size)

        val categories = rig.vod.categories(VodKind.MOVIE).first(); val adult = categories.single { it.adult }
        assertEquals("only its own category shows it", listOf("Hidden thing"), titles(filter = VodFilter.InCategory(adult.id))); assertTrue(rig.vod.search("hidden").isEmpty()); assertEquals("The Glass Harbour", rig.vod.search("glass har").single().title)

        val movie = rig.vod.rows(rig.vod.ids(VodKind.MOVIE, VodFilter.All).asList()).first { it.title == "The Glass Harbour" }; assertEquals(2021, movie.year)
        assertEquals("A harbour.", rig.vod.load(movie.id).plot); assertEquals(rig.url("/movie/alice/s3cret/101.mkv"), rig.vod.stream(movie.id, null, 5)!!.url)
        val show = rig.vod.ids(VodKind.SERIES, VodFilter.All).single(); rig.vod.load(show); val episodes = rig.vod.episodes(show)
        assertEquals(listOf("1x1", "1x2", "2x1"), episodes.map { it.key }); assertEquals(rig.url("/series/alice/s3cret/9002.mkv"), rig.vod.stream(show, episodes[1], 0)!!.url)
        assertFalse(dump().contains("s3cret")); assertFalse(dump().contains("alice")); assertEquals(p.id, saved.id)
    }

    @Test fun `only the chosen countries are listed, except where someone asked`() = runBlocking<Unit> {
        provider(); add(); rig.countries.value = setOf("US")
        suspend fun names(f: ChannelFilter = ChannelFilter.All) = rig.channels.rows(rig.channels.ids(f).asList()).map { it.name }
        assertFalse(names().any { "TF1" in it }); assertEquals(2, names().size); assertEquals(1, rig.channels.leftOut.first())
        assertEquals(listOf("US"), rig.channels.countries.first().map { it.country }); assertFalse(rig.channels.groups.first().any { "FR" in it.name }); assertTrue(rig.channels.search("TF1").channels.isEmpty())
        assertEquals(1, names(ChannelFilter.InCountry("FR")).size)
        assertEquals(listOf("Salt Road", "The Glass Harbour"), titles()); assertFalse(rig.vod.categories(VodKind.MOVIE).first().any { "FR" in it.name }); assertTrue(rig.vod.search("port").isEmpty())

        rig.countries.value = emptySet(); val fr = rig.channels.rows(rig.channels.ids(ChannelFilter.All).asList()).first { "TF1" in it.name }; rig.channels.setFavorite(fr.id, true); val film = rig.vod.search("port").single(); rig.vod.setFavorite(film.id, true)
        rig.countries.value = setOf("US"); assertTrue(names().any { "TF1" in it }); assertEquals(listOf("Le Port"), titles(filter = VodFilter.Favorites)); assertEquals(0, rig.channels.leftOut.first())
    }

    @Test fun `a refresh keeps favorites and places, even while a title is missing`() = runBlocking<Unit> {
        provider(); val p = add(); val id = rig.vod.search("glass").single().id
        rig.vod.setFavorite(id, true); rig.vod.saveProgress(id, "", 600_000, 6_000_000, null); assertEquals(0.1f, rig.vod.row(id)!!.progress, 0.01f)
        val whole = rig.routes.getValue("/player_api.php?get_vod_streams"); api("get_vod_streams", """[{"name":"Salt Road","stream_id":104,"added":"1700000300","rating":6,"category_id":"10","container_extension":"mp4"}]""")
        rig.playlists.refreshVod(p.id); assertEquals(listOf("Salt Road"), titles()); assertTrue(titles(filter = VodFilter.Watching).isEmpty())
        rig.routes["/player_api.php?get_vod_streams"] = whole; rig.playlists.refreshVod(p.id)
        assertEquals(id, rig.vod.search("glass").single().id); assertEquals(listOf("The Glass Harbour"), titles(filter = VodFilter.Watching)); assertEquals(listOf("The Glass Harbour"), titles(filter = VodFilter.Favorites))
        fun changes() = rig.db.openHelper.writableDatabase.query("SELECT total_changes()").use { it.moveToFirst(); it.getInt(0) }
        val before = changes(); rig.playlists.refreshVod(p.id); assertTrue("a quiet refresh writes little: ${changes() - before}", changes() - before < 12)
    }

    @Test fun `finishing an episode offers the next one`() = runBlocking<Unit> {
        provider(); add(); val show = rig.vod.ids(VodKind.SERIES, VodFilter.All).single(); rig.vod.load(show)
        rig.vod.saveProgress(show, "1x1", 1_000_000, 2_700_000, "1x2"); assertEquals("1x1", rig.vod.row(show)!!.episodeKey)
        rig.vod.saveProgress(show, "1x1", 2_690_000, 2_700_000, "1x2"); assertEquals("1x2", rig.vod.row(show)!!.episodeKey); assertEquals(1, rig.vod.ids(null, VodFilter.Watching).size)
        rig.vod.saveProgress(show, "1x2", 2_690_000, 2_700_000, null); assertTrue(rig.vod.ids(null, VodFilter.Watching).isEmpty())
        rig.vod.clearHistory(); assertTrue(rig.vod.progress(show).isEmpty())
    }

    @Test fun `series arrive when movies fail, and a full list that fails is read by category`() = runBlocking<Unit> {
        provider(); api("get_vod_categories", "[]"); rig.routes["/player_api.php?get_vod_streams"] = { MockResponse(code = 500) }
        val p = add(); assertEquals(1, titles(VodKind.SERIES).size); assertNotNull(rig.playlists.playlists.first().single().vodError); assertEquals("channels are fine", 3, rig.channels.ids(ChannelFilter.All).size)

        provider(); rig.routes["/player_api.php?get_vod_streams"] = {
            val asked = rig.requests.last().url.queryParameter("category_id")
            if (asked == null) MockResponse(code = 500) else MockResponse(body = if (asked == "10") """[{"name":"Salt Road","stream_id":104,"category_id":"10"}]""" else "[]")
        }
        rig.playlists.refreshVod(p.id); assertEquals(listOf("Salt Road"), titles()); assertNull(rig.playlists.playlists.first().single().vodError)
    }

    @Test fun `films and episodes in an M3U playlist go to their own tabs`() = runBlocking<Unit> {
        val base = rig.url(""); rig.serve("/get.php", """#EXTM3U
#EXTINF:-1 group-title="News",CNN
${base}live/alice/s3cret/1.ts
#EXTINF:-1 group-title="Films" tvg-logo="http://img/1.jpg",Paper Moons (1999)
${base}movie/alice/s3cret/5.mp4
#EXTINF:-1 group-title="Shows",Quiz Night S01E02
${base}series/alice/s3cret/7.mkv
#EXTINF:-1 group-title="Shows",Quiz Night S01E01
${base}series/alice/s3cret/6.mkv
""")
        val p = rig.playlists.add(PlaylistInput.Url("Home", rig.url("/get.php?username=alice&password=s3cret"))); rig.playlists.refreshVod(p.id)
        assertEquals(1, rig.channels.ids(ChannelFilter.All).size); assertEquals(listOf("Paper Moons"), titles()); assertEquals(listOf("Quiz Night"), titles(VodKind.SERIES))
        val show = rig.vod.ids(VodKind.SERIES, VodFilter.All).single(); val episodes = rig.vod.episodes(show); assertEquals(listOf("1x1", "1x2"), episodes.map { it.key })
        assertEquals("${base}series/alice/s3cret/6.mkv", rig.vod.stream(show, episodes[0], 0)!!.url); assertFalse(dump().contains("s3cret"))
        rig.vod.saveProgress(show, "1x2", 60_000, 600_000, null); rig.playlists.refreshVod(p.id); assertEquals("1x2", rig.vod.row(show)!!.episodeKey); assertEquals(2, rig.vod.episodes(show).size)
    }

    @Test fun `fifty thousand movies`() = runBlocking<Unit> {
        provider(); val body = buildString { append('['); repeat(50_000) { if (it > 0) append(','); append("""{"num":$it,"name":"EN - Film number $it (${1950 + it % 75})","stream_id":$it,"stream_icon":"https://image.tmdb.org/t/p/w600_and_h900_bestv2/$it.jpg","rating":"${it % 10}","added":"${1_600_000_000 + it}","category_id":"10","container_extension":"mkv"}""") }; append(']') }
        api("get_vod_streams", body); val start = System.nanoTime(); val p = add(); val first = (System.nanoTime() - start) / 1_000_000
        val again = System.nanoTime(); rig.playlists.refreshVod(p.id); val second = (System.nanoTime() - again) / 1_000_000
        val look = System.nanoTime(); assertEquals(50_000, rig.vod.ids(VodKind.MOVIE, VodFilter.All).size); val list = (System.nanoTime() - look) / 1_000_000
        println("VOD50K first=$first ms again=$second ms list=$list ms"); assertTrue(first < 60_000)
    }

    /** Version 0.2.0 is on people's devices. Its database has to open with everything they made in it. */
    @Test fun `the database of version 0_2_0 upgrades with favorites kept`() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>(); val file = context.getDatabasePath("old.db").apply { parentFile!!.mkdirs(); delete() }
        val schema = JSONObject(File("schemas/tv.kliq.app.data.db.KliqDatabase/1.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) { val e = entities.getJSONObject(i); val table = e.getString("tableName"); fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
                run(e.getString("createSql")); e.optJSONArray("indices")?.let { for (n in 0 until it.length()) run(it.getJSONObject(n).getString("createSql")) }; e.optJSONArray("contentSyncTriggers")?.let { for (n in 0 until it.length()) run(it.getString(n)) } }
            schema.getJSONArray("setupQueries").let { for (n in 0 until it.length()) db.execSQL(it.getString(n)) }
            fun insert(table: String, vararg values: Pair<String, Any>) { // fills whatever else the table insists on
                val all = LinkedHashMap<String, Any>(); val fields = (0 until entities.length()).map(entities::getJSONObject).first { it.getString("tableName") == table }.getJSONArray("fields")
                for (n in 0 until fields.length()) { val f = fields.getJSONObject(n); if (f.optBoolean("notNull")) all[f.getString("columnName")] = if (f.getString("affinity") == "BLOB") ByteArray(1) else if (f.getString("affinity") == "TEXT") "" else 0 }
                all.putAll(values); db.execSQL("INSERT INTO $table (${all.keys.joinToString { "`$it`" }}) VALUES (${all.keys.joinToString { "?" }})", all.values.toTypedArray())
            }
            insert("playlists", "id" to 1, "name" to "Mine", "type" to "XTREAM", "enabled" to 1, "refreshHours" to 24, "lastAttempt" to rig.now, "lastSuccess" to rig.now, "onDemandSkipped" to 12)
            insert("channels", "id" to 5, "playlistId" to 1, "key" to "p:1", "name" to "FR: TF1", "url" to "u", "present" to 1)
            insert("channel_prefs", "channelId" to 5, "favorite" to 1)
            db.version = 1
        }
        val db = Room.databaseBuilder(context, KliqDatabase::class.java, "old.db").allowMainThreadQueries().build()
        try {
            val p = db.playlists().all().single(); assertEquals("Mine", p.name); assertNull("due at once", p.lastAttempt); assertEquals(0, p.movieCount); assertEquals(2, db.openHelper.readableDatabase.version)
            db.openHelper.readableDatabase.query("SELECT favorite FROM channel_prefs WHERE channelId = 5").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
        } finally { db.close() }
    }
}
