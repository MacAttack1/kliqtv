package tv.kliq.app

import kotlinx.coroutines.flow.MutableStateFlow
import tv.kliq.app.update.AppUpdater
import tv.kliq.app.update.AvailableUpdate
import tv.kliq.app.update.UpdateState
import kotlinx.coroutines.Job
import androidx.lifecycle.viewModelScope
import android.app.Activity
import android.content.Context
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import org.robolectric.shadows.ShadowDialog
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import tv.kliq.app.data.SecretBox
import tv.kliq.app.data.Settings
import tv.kliq.app.data.SettingsStore
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.KliqApp
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.KliqTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.core.app.ApplicationProvider

/** An updater that finds only what a test gives it. */
class FakeUpdater : AppUpdater {
    override val state = MutableStateFlow<UpdateState>(UpdateState.Idle); var installed: String? = null
    override suspend fun check() = Unit
    override suspend fun install(context: Context, update: AvailableUpdate) { installed = update.version }
}

class TestGraph(context: Context) : AppGraph(context) {
    override val db: KliqDatabase by lazy { Room.inMemoryDatabaseBuilder(context, KliqDatabase::class.java).build() }
    override val secrets: SecretBox = FakeSecretBox()
    override val updater = FakeUpdater()
    override val settings = SettingsStore(PreferenceDataStoreFactory.create { File(context.cacheDir, "s${System.nanoTime()}.preferences_pb") })
}
class UiTestApplication : KliqApplication() { override fun onCreate() { graph = TestGraph(this); androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(this); super.onCreate() } }

/** Drives the whole app, from key presses down to the database, with a local server as the provider. */
class UiRig(private val rule: ComposeContentTestRule, private val form: FormFactor, private val group: String) : AutoCloseable {
    val application: UiTestApplication = ApplicationProvider.getApplicationContext()
    val graph = application.graph as TestGraph
    val web = DataRig(System.currentTimeMillis())
    lateinit var app: AppModel

    fun seed(channels: Int = 60, name: String = "Living room") = runBlocking {
        web.serve("/list", Demo.playlist(channels, web.url("/guide"), web.url("")))
        web.serve("/guide", Demo.guide(minOf(channels, 200)), gzip = true)
        graph.playlists.add(PlaylistInput.Url(name, web.url("/list")))
        graph.epg.enabledSources().forEach { graph.epg.refresh(it.id) }
    }
    /** A provider login with [Demo.films] and a few series, every one of them made up. */
    fun seedVod(poster: (Int) -> String? = { null }) = runBlocking {
        fun api(action: String?, body: String) = web.serve("/player_api.php" + (action?.let { "?$it" } ?: ""), body)
        fun icon(i: Int) = poster(i)?.let { ""","stream_icon":"$it","cover":"$it" """ }.orEmpty()
        api(null, """{"user_info":{"auth":1,"status":"Active"}}"""); api("get_live_categories", """[{"category_id":"1","category_name":"News"}]"""); api("get_live_streams", """[{"num":1,"name":"US: Beacon News","stream_id":1,"category_id":"1"},{"num":2,"name":"FR: Phare Info","stream_id":2,"category_id":"1"}]""")
        val shelves = listOf("Drama", "Adventure", "Family", "FR | Cinema"); val json = { list: List<String> -> list.joinToString(",", "[", "]") }
        api("get_vod_categories", json(shelves.mapIndexed { i, n -> """{"category_id":"${i + 10}","category_name":"$n"}""" }))
        api("get_vod_streams", json(List(96) { i -> """{"name":"${Demo.films[i % Demo.films.size]}${if (i < Demo.films.size) "" else " ${i / Demo.films.size + 1}"} (${2025 - i % 30})","stream_id":${i + 1},"rating":"${5 + i % 5}.${i % 10}","added":"${1_760_000_000 - i * 5000}","category_id":"${i % 4 + 10}","container_extension":"mp4"${icon(i)}}""" }))
        api("get_series_categories", """[{"category_id":"20","category_name":"Drama series"},{"category_id":"21","category_name":"Documentaries"}]""")
        api("get_series", json(List(24) { i -> """{"name":"${Demo.series[i % Demo.series.size]}${if (i < Demo.series.size) "" else " ${i / Demo.series.size + 1}"}","series_id":${i + 1},"rating":"8","last_modified":"${1_760_000_000 - i * 5000}","category_id":"${20 + i % 2}"${icon(i + 7)}}""" }))
        api("get_vod_info", """{"info":{"plot":"A mapmaker follows an unfinished chart across the mountains and finds who left it behind. The road is longer than anyone told her, and winter is early.","cast":"Ada Moor, Tomas Lind, Ines Calder","director":"R. Hale","genre":"Drama, Adventure","duration_secs":"6480"},"movie_data":{}}""")
        fun season(s: Int, n: Int) = (1..n).joinToString(",", "\"$s\":[", "]") { """{"id":"${s * 100 + it}","episode_num":$it,"title":"${Demo.episodes[(s * 3 + it) % Demo.episodes.size]}","container_extension":"mp4","season":$s,"info":{"duration_secs":2700,"plot":"Old friends meet again, and one of them has been keeping a secret about the house."}}""" }
        api("get_series_info", """{"info":{"plot":"Three families share one old house and one kitchen table.","genre":"Drama","cast":"Ada Moor, Tomas Lind","rating":"8.1","releaseDate":"2022-03-01"},"episodes":{${season(1, 6)},${season(2, 4)}}}""")
        graph.playlists.add(PlaylistInput.Xtream("Films", web.url(""), "demo", "demo")).also { graph.playlists.refreshVod(it.id) }
    }
    fun settings(change: (Settings) -> Settings) = runBlocking { graph.settings.update(change) }

    private val shown = androidx.compose.runtime.mutableStateOf(true)
    fun start(onboarded: Boolean = true) {
        settings { it.copy(onboarded = onboarded) }
        if (form.isTv) leaveTouchMode()
        app = AppModel(application)
        rule.setContent { val s by app.settings.collectAsState(); s?.takeIf { shown.value }?.let { KliqTheme(it.theme, it.accent, form) { KliqApp(app, it, null) } } }
        until("the app is ready") { app.settings.value != null && app.live.ready }
        rule.waitForIdle()
        if (runBlocking { graph.db.playlists().count() } > 0) until("categories") { app.live.choices.groups.isNotEmpty() }
    }

    /** A remote only moves focus outside touch mode, and the test rule opens its window in it. */
    private fun leaveTouchMode() = rule.runOnUiThread {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // for windows opened later, such as dialogs
        val view = activity().window.decorView
        val info = View::class.java.getDeclaredField("mAttachInfo").apply { isAccessible = true }.get(view)!!
        info.javaClass.getDeclaredField("mInTouchMode").apply { isAccessible = true }.setBoolean(info, false)
    }

    fun waitFor(text: String, exact: Boolean = true) = try { rule.waitUntil(30_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); rule.onAllNodesWithText(text, substring = !exact).fetchSemanticsNodes().isNotEmpty() || rule.onAllNodes(hasContentDescription(text, substring = !exact)).fetchSemanticsNodes().isNotEmpty() } }
    catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("\"$text\" never appeared", e) }
    fun until(what: String, condition: () -> Boolean) = try { rule.waitUntil(30_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); condition() } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Waited for: $what", e) }

    /** Sends a key the way Android does, to the front window, so Back handlers and dialogs take part. */
    fun press(code: Int, times: Int = 1, hold: Boolean = false) = repeat(times) {
        rule.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            var used = false
            fun send(e: KeyEvent) { used = (dialog?.window ?: activity().window).superDispatchKeyEvent(e) || used }
            val t = SystemClock.uptimeMillis()
            send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            if (hold) send(KeyEvent(t, t + 600, KeyEvent.ACTION_DOWN, code, 1, 0, 0, 0, KeyEvent.FLAG_LONG_PRESS))
            if (!hold) send(KeyEvent(t, t + 700, KeyEvent.ACTION_UP, code, 0))
            // The step Android takes itself when no view wants the Back key.
            if (code == KeyEvent.KEYCODE_BACK && !used) ((dialog as? ComponentDialog)?.onBackPressedDispatcher ?: activity().onBackPressedDispatcher).onBackPressed()
        }
        rule.waitForIdle()
        // A held key goes on repeating into whatever opened, until it is let go.
        if (hold) {
            rule.runOnUiThread {
                val window = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: activity().window; val t = SystemClock.uptimeMillis()
                window.superDispatchKeyEvent(KeyEvent(t - 700, t, KeyEvent.ACTION_DOWN, code, 2)); window.superDispatchKeyEvent(KeyEvent(t - 700, t + 50, KeyEvent.ACTION_UP, code, 0))
            }
            rule.waitForIdle()
        }
    }
    fun activity(): ComponentActivity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first() as ComponentActivity
    fun back() = press(KeyEvent.KEYCODE_BACK)
    fun go(tab: tv.kliq.app.ui.Tab) { rule.runOnUiThread { app.open(tab) }; rule.waitForIdle() }
    private fun focusedText() = rule.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes().map { n -> (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString("|") }
    fun focused(text: String) = try { rule.waitUntil(20_000) { focusedText().any { text in it } } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Expected focus on \"$text\", found ${focusedText()}") }
    fun anythingFocused(where: String) = try { rule.waitUntil(20_000) { rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Nothing has focus on $where") }
    fun type(tag: String, text: String) { if (form.isTv) press(KeyEvent.KEYCODE_DPAD_CENTER); rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextInput(text); if (form.isTv) press(KeyEvent.KEYCODE_BACK); rule.waitForIdle() }
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class) fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("build/screens/$group-$name.png") }
    /** Everything that reads the database stops first, or a late read fails the test that has just passed. */
    override fun close() {
        val work = listOfNotNull(if (::app.isInitialized) app.viewModelScope.coroutineContext[Job] else null, graph.scope.coroutineContext[Job])
        rule.runOnUiThread { shown.value = false; if (::app.isInitialized) { app.vod.stop(); app.live.stop() } }
        if (::app.isInitialized) rule.waitForIdle()
        rule.runOnUiThread { work.forEach { it.cancel() } }
        val until = System.currentTimeMillis() + 5_000
        while (work.any { !it.isCompleted } && System.currentTimeMillis() < until) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
        graph.db.close(); web.close()
    }
}

/** Made-up channels and listings. No real broadcaster appears in tests or store pictures. */
object Demo {
    val films = listOf("The Glass Harbour", "Night Train North", "Paper Moons", "The Cartographer", "Salt Road", "A Quiet Orbit", "The Last Lamplighter", "Copper Sky", "Winter Garden", "The Long Weekend", "Tidewater", "Seven Bridges", "The Understudy", "Falcon Ridge", "Letters to Nobody", "Small Hours")
    val series = listOf("House on Mill Lane", "Second Floor", "Wild Uplands", "The Bridge Builders", "Harbour Watch", "Cities at Night", "Kitchen Table", "Deep Water")
    val episodes = listOf("The Key", "A Long Drive", "Open Windows", "Flood", "The Visitor", "Old Photographs", "Two Suitcases", "Homecoming")
    private val groups = listOf("Entertainment", "News", "Sports", "Movies", "Kids", "Documentary", "Music", "Regional")
    private val first = listOf("North", "Harbour", "Copper", "Meridian", "Lantern", "Summit", "Orchard", "Beacon", "Cedar", "Atlas", "Willow", "Falcon", "Juniper", "Granite", "Coral", "Prairie")
    private val kind = listOf("One", "News", "Sport", "Cinema", "Kids", "Explorer", "Hits", "Local")
    private val shows = listOf(
        listOf("The Long Weekend", "Kitchen Table", "Second Floor", "Quiz Night", "The Understudy"), listOf("Morning Report", "World Today", "The Briefing", "Business Hour", "Evening News"), listOf("Live Football: City v Rovers", "Cycling: Mountain Stage", "Match Review", "Tennis: Semi-final"),
        listOf("The Glass Harbour", "Night Train North", "Paper Moons", "The Cartographer"), listOf("Pip and the Otter", "Robot School", "Tiny Explorers"), listOf("Deep Water", "Cities at Night", "The Bridge Builders", "Wild Uplands"), listOf("Top Forty", "Unplugged Sessions", "Late Jazz"), listOf("Local Matters", "Coast and Country", "Market Day"),
    )
    private val format = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    fun name(i: Int): String { val g = i % 8; val series = i / 128; return "${first[i / 8 % 16]} ${kind[g]}" + if (series > 0) " ${series + 1}" else "" }
    fun playlist(n: Int, guide: String, base: String) = buildString {
        append("#EXTM3U x-tvg-url=\"$guide\"\n")
        repeat(n) { append("#EXTINF:-1 tvg-id=\"ch$it.demo\" tvg-chno=\"${it + 1}\" group-title=\"${groups[it % 8]}\",${name(it)}\n${base}live/$it.ts\n") }
    }
    fun guide(n: Int) = buildString {
        append("<tv>"); repeat(n) { append("<channel id=\"ch$it.demo\"><display-name>${name(it)}</display-name></channel>") }
        val start = System.currentTimeMillis() / 1_800_000 * 1_800_000 - 2 * 3_600_000
        repeat(n) { c -> var t = start; var k = c; val list = shows[c % 8]
            while (t < start + 30 * 3_600_000L) { val length = listOf(30, 60, 90, 30, 45)[k % 5] * 60_000L; append("<programme channel=\"ch$c.demo\" start=\"${format.format(t)}\" stop=\"${format.format(t + length)}\"><title>${list[k % list.size]}</title><desc>A made-up listing for ${name(c)}, used to show how a description reads across two or three lines on a television.</desc><category>${groups[c % 8]}</category></programme>"); t += length; k++ } }
        append("</tv>")
    }
}
