package tv.kliq.app

import kotlinx.coroutines.cancel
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
import tv.kliq.app.billing.Offer
import tv.kliq.app.billing.StoreEvent
import tv.kliq.app.billing.StoreGateway
import tv.kliq.app.data.SecretBox
import tv.kliq.app.data.Settings
import tv.kliq.app.data.SettingsStore
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.KliqApp
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.KliqTheme
import tv.kliq.core.entitlement.Plan
import tv.kliq.core.entitlement.StorePurchase
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.core.app.ApplicationProvider

/** A store whose answers the test decides. */
class FakeStore : StoreGateway {
    override var available = true
    var owned: List<StorePurchase>? = emptyList(); var bought: Offer? = null; var catalog = listOf(Offer(Plan.MONTHLY, "kliq_premium", "$2.99", "m"), Offer(Plan.ANNUAL, "kliq_premium", "$19.99", "a", trialDays = 7), Offer(Plan.LIFETIME, "kliq_premium_lifetime", "$49.99", null))
    override suspend fun purchases() = owned
    override suspend fun offers() = catalog
    override fun buy(activity: Activity, offer: Offer) { bought = offer }
    override val purchaseUpdates = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val events = MutableSharedFlow<StoreEvent>(extraBufferCapacity = 1)
}
fun purchase(plan: Plan = Plan.MONTHLY, suspended: Boolean = false, pending: Boolean = false, renewing: Boolean = true) = StorePurchase(if (plan == Plan.LIFETIME) "kliq_premium_lifetime" else "kliq_premium", plan, !pending, pending, true, renewing, suspended, true)

class TestGraph(context: Context) : AppGraph(context) {
    override val db: KliqDatabase by lazy { Room.inMemoryDatabaseBuilder(context, KliqDatabase::class.java).build() }
    override val secrets: SecretBox = FakeSecretBox()
    override val settings = SettingsStore(PreferenceDataStoreFactory.create { File(context.cacheDir, "s${System.nanoTime()}.preferences_pb") })
    val fake = FakeStore()
    override val store: StoreGateway = fake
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
    fun settings(change: (Settings) -> Settings) = runBlocking { graph.settings.update(change) }

    fun start(onboarded: Boolean = true) {
        settings { it.copy(onboarded = onboarded) }
        if (form.isTv) leaveTouchMode()
        app = AppModel(application)
        rule.setContent { val s by app.settings.collectAsState(); s?.let { KliqTheme(it.theme, it.accent, form) { KliqApp(app, it, null) } } }
        rule.waitUntil(10_000) { app.settings.value != null && app.live.ready }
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

    fun waitFor(text: String, exact: Boolean = true) = try { rule.waitUntil(15_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); rule.onAllNodesWithText(text, substring = !exact).fetchSemanticsNodes().isNotEmpty() || rule.onAllNodes(hasContentDescription(text, substring = !exact)).fetchSemanticsNodes().isNotEmpty() } }
    catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("\"$text\" never appeared", e) }
    fun until(what: String, condition: () -> Boolean) = try { rule.waitUntil(15_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); condition() } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Waited for: $what", e) }

    /** Sends a key the way Android does, to the front window, so Back handlers and dialogs take part. */
    fun press(code: Int, times: Int = 1, hold: Boolean = false) = repeat(times) {
        rule.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            var used = false
            fun send(e: KeyEvent) { used = (dialog?.window ?: activity().window).superDispatchKeyEvent(e) || used }
            val t = SystemClock.uptimeMillis()
            send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            if (hold) send(KeyEvent(t, t + 600, KeyEvent.ACTION_DOWN, code, 1, 0, 0, 0, KeyEvent.FLAG_LONG_PRESS))
            send(KeyEvent(t, t + 700, KeyEvent.ACTION_UP, code, 0))
            // The step Android takes itself when no view wants the Back key.
            if (code == KeyEvent.KEYCODE_BACK && !used) ((dialog as? ComponentDialog)?.onBackPressedDispatcher ?: activity().onBackPressedDispatcher).onBackPressed()
        }
        rule.waitForIdle()
    }
    fun activity(): ComponentActivity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first() as ComponentActivity
    fun back() = press(KeyEvent.KEYCODE_BACK)
    fun go(tab: tv.kliq.app.ui.Tab) { rule.runOnUiThread { app.open(tab) }; rule.waitForIdle() }
    private fun focusedText() = rule.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes().map { n -> (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString("|") }
    fun focused(text: String) = try { rule.waitUntil(5_000) { focusedText().any { text in it } } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Expected focus on \"$text\", found ${focusedText()}") }
    fun anythingFocused(where: String) = try { rule.waitUntil(5_000) { rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() } } catch (e: ComposeTimeoutException) { shot("failure-${System.currentTimeMillis() % 100000}"); throw AssertionError("Nothing has focus on $where") }
    fun type(tag: String, text: String) { if (form.isTv) press(KeyEvent.KEYCODE_DPAD_CENTER); rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextInput(text); if (form.isTv) press(KeyEvent.KEYCODE_BACK); rule.waitForIdle() }
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class) fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("build/screens/$group-$name.png") }
    override fun close() { rule.runOnUiThread { if (::app.isInitialized) { app.live.stop(); app.viewModelScope.cancel() }; graph.scope.cancel() }; graph.db.close(); web.close() }
}

/** Made-up channels and listings. No real broadcaster appears in tests or store pictures. */
object Demo {
    private val groups = listOf("Entertainment", "News", "Sports", "Movies", "Kids", "Documentary", "Music", "Regional")
    private val first = listOf("North", "Harbour", "Copper", "Meridian", "Lantern", "Summit", "Orchard", "Beacon", "Cedar", "Atlas", "Willow", "Falcon", "Juniper", "Granite", "Coral", "Prairie")
    private val kind = listOf("One", "News", "Sport", "Cinema", "Kids", "Discovery Hall", "Hits", "Local")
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
