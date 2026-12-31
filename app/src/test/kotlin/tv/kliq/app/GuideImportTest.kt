package tv.kliq.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.data.db.SourceKind
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.core.epg.MatchMethod

@RunWith(AndroidJUnit4::class)
class GuideImportTest {
    private val rig = DataRig()
    @After fun close() = rig.close()

    private fun at(hours: Int) = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(rig.now + hours * 3_600_000L) + " +0000"
    private fun ch(id: String, name: String) = "<channel id=\"$id\"><display-name>$name</display-name></channel>"
    private fun pr(id: String, title: String, from: Int, to: Int?) = "<programme channel=\"$id\" start=\"${at(from)}\"${if (to != null) " stop=\"${at(to)}\"" else ""}><title>$title</title></programme>"
    private suspend fun playlist(vararg names: String) { rig.serve("/list", "#EXTM3U\n" + names.joinToString("\n") { "#EXTINF:-1,$it\nhttp://h.example/$it" }); rig.playlists.add(PlaylistInput.Url("P", rig.url("/list"))) }
    private suspend fun row(name: String) = rig.channels.rows(rig.channels.ids(ChannelFilter.All).toList()).first { it.name == name }
    private suspend fun titles(name: String) = row(name).epgChannelId?.let { rig.channels.programmes(listOf(it), 0, Long.MAX_VALUE)[it]?.map { p -> p.title } }
    private suspend fun add(path: String, xml: String, gzip: Boolean = false): Long { rig.serve(path, "<tv>$xml</tv>", gzip); return rig.epg.addCustom(path, rig.url(path)) }

    @Test fun `imports only matched channels inside the window, with now and next`() = runBlocking<Unit> {
        playlist("CNN HD", "Mystery")
        add("/g", ch("CNN.us", "CNN") + ch("Other.us", "Other") + pr("CNN.us", "Old", -30, -29) + pr("CNN.us", "Now", -1, 1) + pr("CNN.us", "Next", 1, null) + pr("CNN.us", "Later", 3, 4) + pr("CNN.us", "Far", 200, 201) + pr("Other.us", "Skip", 0, 1), gzip = true)
        assertEquals(listOf("Now", "Next", "Later"), titles("CNN HD")); assertNull("no guide is better than a wrong one", titles("Mystery"))
        val id = row("CNN HD").epgChannelId!!; val nn = rig.channels.nowNext(listOf(id)).getValue(id); assertEquals("Now" to "Next", nn.now!!.title to nn.next!!.title)
        assertEquals("open-ended programme ends when the next begins", rig.now + 3 * 3_600_000L, nn.next!!.stop); assertEquals(3, rig.db.epg().programmeCount())
    }

    @Test fun `every listing of a larger guide arrives with its own details`() = runBlocking<Unit> {
        val names = (1..13).map { "Station ${'a' + it}lpha" }; playlist(*names.toTypedArray())
        add("/g", names.joinToString("") { ch(it, it) } + names.joinToString("") { n -> (0 until 27).joinToString("") { h -> pr(n, "$n at $h", h, h + 1) } })
        assertEquals(13 * 27, rig.db.epg().programmeCount()); names.forEach { n -> assertEquals((0 until 27).map { "$n at $it" }, titles(n)) }
    }

    @Test fun `reads files that list channels last`() = runBlocking<Unit> { playlist("CNN"); add("/g", pr("CNN.us", "Now", 0, 1) + ch("CNN.us", "CNN")); assertEquals(listOf("Now"), titles("CNN")) }

    @Test fun `an entry without listings gives way to one that has them`() = runBlocking<Unit> {
        playlist("CNN"); add("/a", ch("CNN.us", "CNN") + ch("X.us", "X") + pr("X.us", "x", 0, 1)); assertNull(titles("CNN"))
        add("/b", ch("cnn", "CNN") + pr("cnn", "Now", 0, 1)); assertEquals(listOf("Now"), titles("CNN"))
    }

    @Test fun `a refresh replaces changed listings and a failure keeps them`() = runBlocking<Unit> {
        playlist("CNN"); val id = add("/g", ch("CNN.us", "CNN") + pr("CNN.us", "First", 0, 1))
        rig.serve("/g", "<tv>" + ch("CNN.us", "CNN") + pr("CNN.us", "Changed", 0, 1) + "</tv>"); rig.epg.refresh(id); assertEquals(listOf("Changed"), titles("CNN"))
        assertTrue("search index follows", rig.channels.search("first").onNow.isEmpty()); assertEquals("Changed", rig.channels.search("chang").onNow.single().title)
        rig.routes["/g"] = { MockResponse(code = 500) }; assertThrows(FriendlyException::class.java) { runBlocking { rig.epg.refresh(id) } }
        assertEquals(listOf("Changed"), titles("CNN")); val s = rig.epg.sources.first().single(); assertEquals(1, s.failures); assertNotNull(s.lastError); assertTrue(rig.epg.due().isEmpty())
        rig.now += 3_600_000; assertEquals("retries after a pause", 1, rig.epg.due().size)
    }

    @Test fun `an unchanged guide is not downloaded twice`() = runBlocking<Unit> {
        playlist("CNN"); rig.serve("/g", "<tv>" + ch("CNN.us", "CNN") + pr("CNN.us", "A", 0, 1) + "</tv>", headers = mapOf("ETag" to "\"1\"")); val id = rig.epg.addCustom("g", rig.url("/g"))
        rig.routes["/g"] = { MockResponse(code = 304) }; rig.epg.refresh(id)
        assertEquals("\"1\"", rig.requests.last().headers["If-None-Match"]); assertEquals(listOf("A"), titles("CNN"))
        playlistAgain("CNN", "BBC"); rig.epg.onChannelsChanged()
        rig.serve("/g", "<tv>" + ch("CNN.us", "CNN") + ch("BBC", "BBC") + pr("CNN.us", "A", 0, 1) + pr("BBC", "B", 0, 1) + "</tv>")
        rig.epg.refresh(id); assertEquals(listOf("B"), titles("BBC"))
    }
    private suspend fun playlistAgain(vararg names: String) { rig.serve("/list", "#EXTM3U\n" + names.joinToString("\n") { "#EXTINF:-1,$it\nhttp://h.example/$it" }); rig.playlists.refresh(rig.playlists.playlists.first().single().id) }

    @Test fun `manual mapping fetches listings, survives refresh, and can be undone`() = runBlocking<Unit> {
        playlist("Local One"); val source = add("/g", ch("Weird.us", "Completely Different") + ch("CNN", "CNN") + pr("Weird.us", "Mapped", 0, 1) + pr("CNN", "c", 0, 1)); assertNull(titles("Local One"))
        val pick = rig.epg.suggestions(row("Local One").id, "completely different").first(); rig.epg.assign(row("Local One").id, pick.epgChannelId); assertEquals(listOf("Mapped"), titles("Local One"))
        rig.epg.refresh(source); assertEquals(listOf("Mapped"), titles("Local One")); assertEquals(MatchMethod.MANUAL, rig.db.epg().match(row("Local One").id)!!.method)
        rig.epg.unassign(row("Local One").id); assertNull(titles("Local One"))
    }

    @Test fun `guides are suggested from the channels, and choosing never touches them`() = runBlocking<Unit> {
        suspend fun suggested() = rig.epg.suggested().map { it.id }
        suspend fun ids() = rig.epg.sources.first().filter { it.kind == SourceKind.REGISTRY }.map { it.registryId }.toSet()
        assertEquals("the device's region before there are channels", listOf("us"), suggested())
        playlist("UK: BBC", "UK: ITV", "CNN"); assertEquals(listOf("gb", "gbx"), suggested()); assertEquals(3, rig.epg.known().size)
        rig.epg.chooseRegistrySources(setOf("us", "gb")); assertEquals(setOf("us", "gb"), ids())
        rig.epg.chooseRegistrySources(setOf("gb")); assertEquals(setOf("gb"), ids()); assertEquals(3, rig.channels.ids(ChannelFilter.All).size)
    }

    @Test fun `old and unused listings are cleaned up`() = runBlocking<Unit> {
        playlist("CNN"); add("/g", ch("CNN.us", "CNN") + pr("CNN.us", "A", 0, 1) + pr("CNN.us", "B", 10, 11)); rig.now += 6 * 3_600_000L; rig.epg.cleanUp(); assertEquals(1, rig.db.epg().programmeCount())
        rig.playlists.delete(rig.playlists.playlists.first().single().id); rig.epg.cleanUp(); assertEquals(0, rig.db.epg().programmeCount())
    }

    @Test fun `a real sized guide imports in bounded time`() = runBlocking<Unit> {
        playlist(*Array(600) { "Station ${it}x" }); val xml = StringBuilder(); repeat(1000) { xml.append(ch("s$it", "Station ${it}x")) }; repeat(1000) { c -> for (h in 0 until 60) xml.append(pr("s$c", "Show $h", h, h + 1)) }
        val t = System.nanoTime(); add("/g", xml.toString(), gzip = true); println("Guide: 60,000 programmes read, ${rig.db.epg().programmeCount()} saved in ${(System.nanoTime() - t) / 1_000_000} ms"); assertEquals(36_000, rig.db.epg().programmeCount())
    }
}
