package tv.kliq.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.kliq.app.data.db.ChannelEntity
import tv.kliq.app.data.db.ChannelInsert
import tv.kliq.core.category.Category
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.data.PlaylistSecret
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.data.net.Problem

@RunWith(AndroidJUnit4::class)
class PlaylistImportTest {
    private val rig = DataRig()
    @After fun close() = rig.close()

    private fun m3u(vararg names: String) = "#EXTM3U\n" + names.joinToString("\n") { "#EXTINF:-1 tvg-id=\"$it.us\" group-title=\"US | Sports\",$it\n${rig.url("/live/alice/s3cret/$it.ts")}" }
    private suspend fun names(filter: ChannelFilter = ChannelFilter.All) = rig.channels.rows(rig.channels.ids(filter).toList()).map { it.name }
    private fun problem(block: suspend () -> Unit) = runBlocking { try { block(); null } catch (e: FriendlyException) { e.problem } }
    private fun dump() = rig.db.openHelper.readableDatabase.query("SELECT name || url || COALESCE(logo,'') FROM channels").use { c -> buildString { while (c.moveToNext()) append(c.getString(0)) } }

    @Test fun `imports and keeps every customization through a refresh`() = runBlocking<Unit> {
        rig.serve("/list", m3u("ESPN", "CNN", "FOX"))
        val p = rig.playlists.add(PlaylistInput.Url("Home", rig.url("/list")))
        assertEquals(listOf("ESPN", "CNN", "FOX"), names()); assertEquals(3, p.channelCount)
        val ids = rig.channels.ids(ChannelFilter.All)
        rig.channels.setFavorite(ids[1], true); rig.channels.savePrefs(rig.channels.prefs(ids[2]).copy(customName = "My Fox", customPosition = -1)); rig.channels.setHidden(ids[0], true)
        val group = rig.channels.createGroup("Mine"); rig.channels.setInGroup(group, ids[1], true)

        rig.now += 86_400_000; rig.serve("/list", m3u("ABC", "CNN", "FOX", "ESPN")); rig.playlists.refresh(p.id)
        assertEquals("ids are stable", ids.toSet(), rig.channels.ids(ChannelFilter.All).toSet().intersect(ids.toSet()) + ids[0])
        assertEquals(listOf("My Fox", "ABC", "CNN"), names()); assertEquals(listOf("CNN"), names(ChannelFilter.Favorites)); assertEquals(listOf("ESPN"), names(ChannelFilter.Hidden))
        assertEquals(listOf("CNN"), names(ChannelFilter.Custom(group))); assertEquals(listOf("ABC"), names(ChannelFilter.Added))

        // CNN disappears for a day and comes back with its favorite intact.
        rig.serve("/list", m3u("ABC", "FOX")); rig.playlists.refresh(p.id); assertEquals(emptyList<String>(), names(ChannelFilter.Favorites))
        rig.serve("/list", m3u("ABC", "CNN", "FOX")); rig.playlists.refresh(p.id); assertEquals(listOf("CNN"), names(ChannelFilter.Favorites))
    }

    @Test fun `bulk inserts store every column and a quiet refresh writes nothing`() = runBlocking<Unit> {
        rig.serve("/list", m3u("ESPN", "CNN")); val p = rig.playlists.add(PlaylistInput.Url("Home", rig.url("/list")))
        val full = ChannelEntity(playlistId = p.id, key = "k", name = "n", url = "u", providerId = "p", logo = "l", groupTitle = "g", number = 7, country = "US", category = Category.NEWS, tvgId = "t", tvgName = "tn", userAgent = "ua", referrer = "r", radio = true, position = 9, addedAt = 5, present = false)
        ChannelInsert.run(rig.db, List(120) { full.copy(key = "k$it") }); val rows = rig.db.channels().pageOf(p.id, 0, 500).filter { it.key.startsWith("k") }
        assertEquals(120, rows.size); rows.forEachIndexed { i, r -> assertEquals(full.copy(id = r.id, key = "k$i"), r) }
        rig.playlists.refresh(p.id)
        fun changes() = rig.db.openHelper.writableDatabase.query("SELECT total_changes()").use { it.moveToFirst(); it.getInt(0) }
        val before = changes(); rig.playlists.refresh(p.id); assertTrue("only bookkeeping is written", changes() - before < 5)
    }

    @Test fun `a failed refresh keeps the channels and explains itself`() = runBlocking<Unit> {
        rig.serve("/list", m3u("ESPN")); val p = rig.playlists.add(PlaylistInput.Url("Home", rig.url("/list")))
        rig.routes["/list"] = { MockResponse(code = 503) }
        assertEquals(Problem.SERVER, problem { rig.playlists.refresh(p.id) })
        assertEquals(listOf("ESPN"), names()); assertEquals(Problem.SERVER.message, rig.playlists.playlists.first().single().lastError)
        rig.serve("/list", "<!DOCTYPE html><html>"); assertEquals(Problem.NOT_A_PLAYLIST, problem { rig.playlists.refresh(p.id) }); assertEquals(listOf("ESPN"), names())
        rig.serve("/list", "#EXTM3U\n"); assertEquals(Problem.EMPTY, problem { rig.playlists.refresh(p.id) }); assertEquals(listOf("ESPN"), names())
    }

    @Test fun `a playlist that cannot load is not added`() = runBlocking<Unit> {
        assertEquals(Problem.NOT_FOUND, problem { rig.playlists.add(PlaylistInput.Url("x", rig.url("/none"))) })
        rig.routes["/auth"] = { MockResponse(code = 401) }; assertEquals(Problem.LOGIN, problem { rig.playlists.add(PlaylistInput.Url("x", rig.url("/auth"))) })
        assertEquals(Problem.HOST_NOT_FOUND, problem { rig.playlists.add(PlaylistInput.Url("x", "nonsense")) })
        assertTrue(rig.playlists.playlists.first().isEmpty())
    }

    @Test fun `account details never reach the channel table`() = runBlocking<Unit> {
        rig.serve("/get.php", m3u("ESPN"), gzip = true)
        rig.playlists.add(PlaylistInput.Url("", rig.url("/get.php?username=alice&password=s3cret")))
        assertFalse(dump(), "s3cret" in dump()); assertFalse("alice" in dump())
        val raw = rig.db.playlists().all().single(); assertFalse("s3cret" in String(raw.secret, Charsets.ISO_8859_1))
        assertEquals(rig.url("/live/alice/s3cret/ESPN.ts"), rig.playlists.stream(rig.channels.ids(ChannelFilter.All)[0])!!.url)
    }

    @Test fun `an address without http or https finds the one that answers`() = runBlocking<Unit> {
        rig.serve("/player_api.php", """{"user_info":{"auth":1,"status":"Active"}}"""); rig.serve("/player_api.php?get_live_categories", "[]"); rig.serve("/player_api.php?get_live_streams", """[{"num":1,"name":"CNN","stream_id":5}]""")
        assertEquals("encryption that was asked for is kept", Problem.REFUSED, problem { rig.playlists.add(PlaylistInput.Xtream("TV", "https://tv.example", "alice", "s3cret")) }); assertEquals(0, rig.requests.size)
        val p = rig.playlists.add(PlaylistInput.Xtream("TV", "tv.example", "alice", "s3cret"))
        assertEquals("http://tv.example", rig.playlists.secretOf(p)?.url); assertEquals(1, p.channelCount); assertEquals(1, rig.playlists.playlists.first().size)
        rig.playlists.edit(p.id, "TV", PlaylistSecret("tv.example", "alice", "s3cret")); assertEquals("http://tv.example", rig.playlists.secretOf(rig.playlists.playlists.first().single())?.url)
        rig.serve("/player_api.php", """{"user_info":{"auth":0}}"""); assertEquals("the useful answer is shown", Problem.LOGIN, problem { rig.playlists.add(PlaylistInput.Xtream("B", "tv.example", "alice", "wrong")) })
        rig.routes["/player_api.php"] = { MockResponse(code = 403) }; assertEquals(Problem.BLOCKED, problem { rig.playlists.add(PlaylistInput.Xtream("B", "tv.example", "alice", "s3cret")) })
    }

    @Test fun `imports Xtream and builds both stream formats`() = runBlocking<Unit> {
        rig.serve("/player_api.php", """{"user_info":{"auth":1,"status":"Active","exp_date":"1999999999","max_connections":"1"}}""")
        rig.serve("/player_api.php?get_live_categories", """[{"category_id":"1","category_name":"UK | News"}]""")
        rig.serve("/player_api.php?get_live_streams", """[{"num":1,"name":"Sky News","stream_type":"live","stream_id":77,"epg_channel_id":"SkyNews.uk","category_id":"1"}]""")
        val p = rig.playlists.add(PlaylistInput.Xtream("TV", rig.url("/"), "alice", "s3cret"))
        assertEquals(1_999_999_999_000L, p.expiresAt); assertEquals(listOf("Sky News"), names(ChannelFilter.InCountry("GB"))); assertFalse("s3cret" in dump())
        val s = rig.playlists.stream(rig.channels.ids(ChannelFilter.All)[0])!!
        assertEquals(rig.url("/live/alice/s3cret/77.ts"), s.url); assertEquals(rig.url("/live/alice/s3cret/77.m3u8"), s.alternateUrl)
        assertEquals("provider guide is registered", 1, rig.epg.sources.first().size)
        rig.serve("/player_api.php", """{"user_info":{"auth":0}}"""); assertEquals(Problem.LOGIN, problem { rig.playlists.refresh(p.id) })
        rig.serve("/player_api.php", """{"user_info":{"auth":1,"status":"Expired"}}"""); assertEquals(Problem.EXPIRED, problem { rig.playlists.refresh(p.id) })
    }

    @Test fun `imports a file and works without the original`() = runBlocking<Unit> {
        val f = File(rig.context.cacheDir, "a.m3u").apply { writeText(m3u("ESPN")) }
        val p = rig.playlists.add(PlaylistInput.LocalFile("File", Uri.fromFile(f))); f.delete(); rig.playlists.refresh(p.id); assertEquals(listOf("ESPN"), names())
        assertTrue(rig.playlists.due().isEmpty()); rig.playlists.delete(p.id); assertEquals(0, File(rig.context.filesDir, "playlists").listFiles().orEmpty().size)
    }

    @Test fun `several playlists stay separate, and disabling hides channels`() = runBlocking<Unit> {
        rig.serve("/a", m3u("ESPN")); rig.serve("/b", m3u("ESPN", "BBC"))
        val a = rig.playlists.add(PlaylistInput.Url("A", rig.url("/a"))); val b = rig.playlists.add(PlaylistInput.Url("B", rig.url("/b")))
        assertEquals(listOf("ESPN", "ESPN", "BBC"), names()); assertEquals(listOf("ESPN", "BBC"), names(ChannelFilter.Playlist(b.id)))
        rig.playlists.setEnabled(a.id, false); assertEquals(listOf("ESPN", "BBC"), names())
        rig.playlists.edit(b.id, "Renamed", null); assertEquals("Renamed", rig.db.playlists().get(b.id)!!.name)
        rig.serve("/c", m3u("CNN")); rig.playlists.edit(b.id, "", PlaylistSecret(rig.url("/c"))); assertEquals(listOf("CNN"), names())
        rig.playlists.delete(b.id); assertEquals(emptyList<String>(), names())
    }

    @Test fun `an update with better country rules asks for one more import`() = runBlocking<Unit> {
        val settings = tv.kliq.app.data.SettingsStore(androidx.datastore.preferences.core.PreferenceDataStoreFactory.create { java.io.File.createTempFile("rules", ".preferences_pb").apply { delete() } })
        rig.serve("/a", m3u("ESPN")); rig.playlists.add(PlaylistInput.Url("A", rig.url("/a"))); assertTrue(rig.playlists.due().isEmpty())
        rig.playlists.applyNewRules(settings); assertEquals(1, rig.playlists.due().size); rig.playlists.refresh(rig.playlists.due().single().id)
        rig.playlists.applyNewRules(settings); assertTrue("only once", rig.playlists.due().isEmpty())
    }

    @Test fun `ten thousand channels import, list and search quickly`() = runBlocking<Unit> {
        rig.serve("/big", m3u(*Array(10_000) { "Channel $it" })); val t0 = System.nanoTime()
        val p = rig.playlists.add(PlaylistInput.Url("Big", rig.url("/big"))); val t1 = System.nanoTime()
        rig.playlists.refresh(p.id); val t2 = System.nanoTime()
        val ids = rig.channels.ids(ChannelFilter.All); val t3 = System.nanoTime(); rig.channels.rows(ids.slice(5000..5059)); val t4 = System.nanoTime()
        val hits = rig.channels.search("channel 77"); val t5 = System.nanoTime()
        assertEquals(10_000, ids.size); assertTrue(hits.channels.any { it.name == "Channel 77" })
        println("10k channels: import ${(t1 - t0) / 1_000_000} ms, refresh ${(t2 - t1) / 1_000_000} ms, ids ${(t3 - t2) / 1_000_000} ms, 60 rows ${(t4 - t3) / 1_000_000} ms, search ${(t5 - t4) / 1_000_000} ms")
    }

    /** One slow query here once kept Home empty for minutes. Desktop speed is far beyond a TV's, so the limit only catches work that grows with the square of the list. */
    @Test fun `no channel list slows down with the square of its size`() = runBlocking<Unit> {
        rig.serve("/big", m3u(*Array(10_000) { "Channel $it" })); val p = rig.playlists.add(PlaylistInput.Url("Big", rig.url("/big")))
        val filters = listOf(ChannelFilter.All, ChannelFilter.Favorites, ChannelFilter.Recent, ChannelFilter.Added, ChannelFilter.Hidden, ChannelFilter.Standard(Category.SPORTS), ChannelFilter.InCountry("US"), ChannelFilter.Group("US | Sports"), ChannelFilter.Custom(1), ChannelFilter.Playlist(p.id))
        rig.channels.ids(ChannelFilter.All)
        for (f in filters) { val t = System.nanoTime(); rig.channels.ids(f, 20); val ms = (System.nanoTime() - t) / 1_000_000; assertTrue("${f.key} took $ms ms", ms < 400) }
    }
}
