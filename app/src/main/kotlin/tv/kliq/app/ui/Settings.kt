package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import tv.kliq.app.ui.util.Strings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.launch
import tv.kliq.app.BuildConfig
import tv.kliq.app.CrashLog
import tv.kliq.app.data.Accent
import tv.kliq.app.data.AspectMode
import tv.kliq.app.data.BufferMode
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.HomeSection
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.data.LogoSize
import tv.kliq.app.data.Settings
import tv.kliq.app.data.StartScreen
import tv.kliq.app.data.ThemeMode
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.ui.components.KChoiceRow
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.KSwitchRow
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.live.aspectDetail
import tv.kliq.app.ui.live.aspectName
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.accentSwatch
import tv.kliq.app.ui.util.count
import tv.kliq.app.update.UpdateState
import tv.kliq.app.work.RefreshWorker
import tv.kliq.core.entitlement.Entitlement
import tv.kliq.core.entitlement.Plan

const val SUPPORT_URL = "https://github.com/MacAttack1/kliqtv/issues"

fun premiumStatus(e: Entitlement): String = when (e) {
    is Entitlement.Premium -> if (e.plan == Plan.LIFETIME) tr("Lifetime") else tr("Active")
    Entitlement.Pending -> tr("Payment pending"); is Entitlement.OnHold -> tr("Payment problem"); Entitlement.Free -> tr("Free version")
}
private fun themeName(t: ThemeMode) = when (t) { ThemeMode.DARK -> tr("Dark"); ThemeMode.LIGHT -> tr("Light"); ThemeMode.SYSTEM -> tr("Same as device") }
private fun accentName(a: Accent) = when (a) { Accent.AMBER -> tr("Amber"); Accent.TIDE -> tr("Teal"); Accent.IRIS -> tr("Violet"); Accent.CORAL -> tr("Coral"); Accent.SKY -> tr("Sky blue") }
private fun interfaceLanguage(code: String?) = code?.let(Strings.languages::get) ?: tr("Same as device")
private fun startName(s: StartScreen) = when (s) { StartScreen.HOME -> tr("Home"); StartScreen.LIVE -> tr("Live TV"); StartScreen.LAST_CHANNEL -> tr("Last channel, full screen") }

@Composable
fun SettingsScreen(app: AppModel, settings: Settings, entry: FocusRequester) {
    val playlists by app.graph.playlists.playlists.collectAsState(emptyList()); val sources by app.graph.epg.sources.collectAsState(emptyList()); val entitlement by app.graph.entitlements.entitlement.collectAsState()
    PageScaffold(tr("Settings"), null, entry = entry) {
        app.updater?.let { u -> item(key = "update") { UpdateRow(app, onlyWhenAvailable = true) } }
        item(key = "playlists") { KRow(tr("Playlists"), { app.push(Page.Playlists) }, icon = KIcons.Playlist, value = playlists.size.toString(), detail = tr("Add, refresh and edit")) }
        item(key = "guide") { KRow(tr("TV guide"), { app.push(Page.GuideSources) }, icon = KIcons.Guide, value = count(sources.count { it.enabled }, "source"), detail = tr("Where listings come from")) }
        item(key = "countries") { KRow(tr("Countries"), { app.push(Page.Countries) }, icon = KIcons.Globe, value = countrySummary(settings.countries)) }
        item(key = "playback") { KRow(tr("Playback"), { app.push(Page.Playback) }, icon = KIcons.Play, detail = tr("Picture size, audio, subtitles, buffering")) }
        item(key = "appearance") { KRow(tr("Appearance"), { app.push(Page.Appearance) }, icon = KIcons.Palette, detail = tr("Theme, accent color, lists")) }
        section(tr("Channels"))
        item(key = "groups") { KRow(tr("Your groups"), { app.push(Page.Groups) }, icon = KIcons.Folder, detail = tr("Collect channels from any playlist")) }
        item(key = "hidden") { KRow(tr("Hidden channels"), { app.push(Page.HiddenChannels) }, icon = KIcons.Hide) }
        section(tr("General"))
        item(key = "language") { KChoiceRow(tr("Language"), listOf<String?>(null) + Strings.languages.keys, settings.language, ::interfaceLanguage, { v -> app.change { it.copy(language = v) } }) }
        item(key = "home") { KRow(tr("Home screen"), { app.push(Page.HomeLayout) }, icon = KIcons.Home, detail = tr("Choose and arrange its rows")) }
        item(key = "start") { KChoiceRow(tr("When KLIQ TV opens"), StartScreen.entries, settings.startScreen, ::startName, { v -> app.change { it.copy(startScreen = v) } }) }
        item(key = "wifi") { KSwitchRow(tr("Refresh on Wi-Fi only"), settings.refreshOnWifiOnly, { v -> app.change { it.copy(refreshOnWifiOnly = v) }; RefreshWorker.schedule(app.getApplication(), v) }, detail = tr("Applies to automatic updates")) }
        item(key = "history") { KRow(tr("Clear watch history"), { app.launch { app.graph.channels.clearHistory() } }, icon = KIcons.Clock) }
        if (app.graph.entitlements.storeAvailable) item(key = "premium") { KRow(tr("KLIQ TV Premium"), { app.push(Page.Premium) }, icon = KIcons.Premium, value = premiumStatus(entitlement)) }
        item(key = "about") { KRow(tr("About"), { app.push(Page.About) }, icon = KIcons.Info, value = BuildConfig.VERSION_NAME) }
    }
}

@Composable
fun UpdateRow(app: AppModel, onlyWhenAvailable: Boolean) {
    val updater = app.updater ?: return; val state by updater.state.collectAsState(); val context = LocalContext.current
    when (val s = state) {
        is UpdateState.Available -> KRow(tr("Update to {0}", s.update.version), { app.launch { updater.install(context, s.update) } }, icon = KIcons.Update, detail = tr("Downloads the new version, then asks before installing"))
        is UpdateState.Downloading -> KRow(tr("Downloading {0}", s.update.version), {}, icon = KIcons.Update, value = "${(s.progress * 100).toInt()}%")
        else -> if (!onlyWhenAvailable) KRow(tr("Check for updates"), { app.launch { updater.check() } }, icon = KIcons.Update, detail = when (s) { UpdateState.Checking -> tr("Checking"); UpdateState.UpToDate -> tr("You have the newest version"); is UpdateState.Failed -> tr(s.message); else -> null })
    }
}

private val languages = listOf("en", "es", "fr", "de", "it", "pt", "nl", "pl", "ro", "el", "tr", "ru", "uk", "ar", "he", "fa", "hi", "ur", "pa", "bn", "ta", "te", "zh", "ja", "ko", "vi", "th", "id", "sv", "no", "da", "fi", "cs", "hu", "bg", "sr", "hr", "sq")
fun languageName(code: String?): String = if (code == null) tr("Channel's own choice") else Locale.forLanguageTag(code).getDisplayLanguage(Strings.locale).replaceFirstChar(Char::uppercase)
val languageOptions: List<String?> get() = listOf<String?>(null) + languages.sortedBy { languageName(it) }

@Composable
fun PlaybackPage(app: AppModel, settings: Settings) {
    val e by app.graph.entitlements.entitlement.collectAsState(); val limits = remember(e) { app.graph.entitlements.limits }
    val touch = Kliq.form.isTouch
    PageScaffold(tr("Playback"), app::pop, detail = tr("Applies to every channel. A channel's own audio and subtitle choices are in its Edit screen.")) {
        item(key = "aspect") { KChoiceRow(tr("Picture size"), AspectMode.entries, settings.aspect, ::aspectName, { v -> app.change { it.copy(aspect = v) } }, ::aspectDetail) }
        item(key = "audio") { KChoiceRow(tr("Preferred audio"), languageOptions, settings.audioLanguage, ::languageName, { v -> app.change { it.copy(audioLanguage = v) } }, summary = tr("Used when a channel offers it")) }
        item(key = "subs") { KSwitchRow(tr("Show subtitles"), settings.subtitlesOn, { v -> app.change { it.copy(subtitlesOn = v) } }, detail = tr("When a channel has them")) }
        item(key = "subtitle") { KChoiceRow(tr("Preferred subtitles"), languageOptions, settings.subtitleLanguage, ::languageName, { v -> app.change { it.copy(subtitleLanguage = v) } }) }
        item(key = "buffer") {
            val summary = if (limits.advancedPlayer) null else tr("Part of Premium")
            if (limits.advancedPlayer) KChoiceRow(tr("Buffering"), BufferMode.entries, settings.buffer, ::bufferName, { v -> app.change { it.copy(buffer = v) } }, ::bufferDetail, summary)
            else KRow(tr("Buffering"), { app.push(Page.Premium) }, value = bufferName(BufferMode.BALANCED), detail = summary)
        }
        if (touch) item(key = "pip") {
            if (limits.pictureInPicture) KSwitchRow(tr("Picture in picture"), settings.pictureInPicture, { v -> app.change { it.copy(pictureInPicture = v) } }, detail = tr("Keeps playing in a small window when you leave the app"))
            else KRow(tr("Picture in picture"), { app.push(Page.Premium) }, detail = tr("Part of Premium"))
        }
    }
}
private fun bufferName(b: BufferMode) = when (b) { BufferMode.LOW_DELAY -> tr("Less delay"); BufferMode.BALANCED -> tr("Balanced"); BufferMode.STABLE -> tr("Steadier") }
private fun bufferDetail(b: BufferMode) = when (b) { BufferMode.LOW_DELAY -> tr("Closest to live, for fast connections"); BufferMode.BALANCED -> tr("Right for most connections"); BufferMode.STABLE -> tr("Fewer interruptions on a slow connection, and slower channel changes") }

@Composable
fun AppearancePage(app: AppModel, settings: Settings) {
    val e by app.graph.entitlements.entitlement.collectAsState(); val limits = remember(e) { app.graph.entitlements.limits }; var accents by remember { mutableStateOf(false) }
    PageScaffold(tr("Appearance"), app::pop) {
        item(key = "theme") { KChoiceRow(tr("Theme"), ThemeMode.entries, settings.theme, ::themeName, { v -> app.change { it.copy(theme = v) } }) }
        item(key = "accent") { KRow(tr("Accent color"), { if (limits.customAccent) accents = true else app.push(Page.Premium) }, value = accentName(settings.accent), detail = if (limits.customAccent) null else tr("Part of Premium")) { Swatch(settings.accent) } }
        section(tr("Live TV"))
        item(key = "layout") { KChoiceRow(tr("Open Live TV as"), LiveLayout.entries, settings.liveLayout, { if (it == LiveLayout.LIST) tr("Channel list") else tr("Program guide") }, { app.live.switchLayout(it) }, summary = tr("Switch any time inside Live TV")) }
        item(key = "logo") { KChoiceRow(tr("Channel logos"), LogoSize.entries, settings.logoSize, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, { v -> app.change { it.copy(logoSize = v) } }) }
        item(key = "hours") { KChoiceRow(tr("Guide shows"), listOf(12, 24, 48), settings.guideHours, { tr("{0} hours", it) }, { v -> app.change { it.copy(guideHours = v) } }) }
    }
    if (accents) KSheet({ accents = false }, tr("Accent color")) { Accent.entries.forEach { a -> KRow(accentName(a), { app.change { it.copy(accent = a) }; accents = false }, selected = a == settings.accent) { Swatch(a) } } }
}
@Composable private fun Swatch(a: Accent) = Box(Modifier.size(24.dp).clip(Shapes.small).background(accentSwatch(a)))

@Composable
fun HomeLayoutPage(app: AppModel, settings: Settings) {
    val e by app.graph.entitlements.entitlement.collectAsState(); val allowed = remember(e) { app.graph.entitlements.limits.homeLayout }; var moving by remember { mutableStateOf<HomeSection?>(null) }
    fun set(list: List<HomeSection>) = app.change { it.copy(homeSections = list) }
    fun move(s: HomeSection, by: Int) { val l = settings.homeSections.toMutableList(); val i = l.indexOf(s); val t = i + by; if (t in l.indices) { l.removeAt(i); l.add(t, s); set(l) } }
    PageScaffold(tr("Home screen"), app::pop, detail = tr("Rows with nothing in them stay out of the way by themselves.")) {
        if (!allowed) item(key = "premium") { KRow(tr("Arrange your home screen"), { app.push(Page.Premium) }, icon = KIcons.Premium, detail = tr("Part of Premium. These are the standard rows.")) }
        val hidden = HomeSection.entries - settings.homeSections.toSet()
        items(settings.homeSections, key = { it }) { s ->
            KRow(homeSectionName(s), { if (allowed) moving = s }, enabled = allowed, trailing = if (Kliq.form.isTouch && allowed) ({ KIconButton(KIcons.Up, tr("Move up"), { move(s, -1) }); KIconButton(KIcons.Down, tr("Move down"), { move(s, 1) }) }) else null)
        }
        if (hidden.isNotEmpty()) { section(tr("Not shown")); items(hidden, key = { it }) { s -> KRow(homeSectionName(s), { if (allowed) set(settings.homeSections + s) }, icon = KIcons.Add, enabled = allowed) } }
    }
    moving?.let { s ->
        KSheet({ moving = null }, homeSectionName(s)) {
            val at = settings.homeSections.indexOf(s)
            KRow(tr("Move up"), { move(s, -1) }, icon = KIcons.Up, enabled = at > 0); KRow(tr("Move down"), { move(s, 1) }, icon = KIcons.Down, enabled = at < settings.homeSections.lastIndex)
            KRow(tr("Do not show"), { set(settings.homeSections - s); moving = null }, icon = KIcons.Hide, enabled = settings.homeSections.size > 1); KRow(tr("Done"), { moving = null }, icon = KIcons.Check)
        }
    }
}

@Composable
fun HiddenChannelsPage(app: AppModel) {
    val changes by app.graph.channels.changes.collectAsState(0); var rows by remember { mutableStateOf<List<ChannelRow>?>(null) }
    LaunchedEffect(changes) { rows = app.graph.channels.rows(app.graph.channels.ids(ChannelFilter.Hidden).asList()) }
    PageScaffold(tr("Hidden channels"), app::pop, detail = tr("Choose a channel to show it in your lists again.")) {
        val list = rows ?: return@PageScaffold
        if (list.isEmpty()) item(key = "none") { KRow(tr("No channels are hidden"), { app.pop() }, detail = tr("To hide one, hold it in Live TV and choose Hide channel")) }
        items(list, key = { it.id }) { c -> KRow(c.name, { app.launch { app.graph.channels.setHidden(c.id, false) } }, detail = c.groupTitle, icon = KIcons.Show) }
    }
}

@Composable
fun AboutPage(app: AppModel) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); var message by remember { mutableStateOf<String?>(null) }
    PageScaffold(tr("About"), app::pop, detail = tr("KLIQ TV {0}. It plays the playlists you add and does not supply channels, subscriptions or streams.", BuildConfig.VERSION_NAME)) {
        if (app.updater != null) item(key = "update") { UpdateRow(app, onlyWhenAvailable = false) }
        item(key = "privacy") { KRow(tr("Privacy policy"), { app.push(Page.Document(tr("Privacy policy"), "legal/privacy.md")) }, icon = KIcons.Shield) }
        item(key = "terms") { KRow(tr("Terms of service"), { app.push(Page.Document(tr("Terms of service"), "legal/terms.md")) }, icon = KIcons.File) }
        item(key = "licenses") { KRow(tr("Open-source licenses"), { app.push(Page.Document(tr("Open-source licenses"), "legal/licenses.md")) }, icon = KIcons.File) }
        item(key = "support") { KRow(tr("Help and support"), { if (!openLink(context, SUPPORT_URL)) message = tr("On a phone or computer, go to {0}", SUPPORT_URL.removePrefix("https://")) }, icon = KIcons.Info, detail = message ?: SUPPORT_URL.removePrefix("https://")) }
        if (CrashLog.exists(context)) item(key = "crash") { KRow(tr("Report the last crash"), { scope.launch { if (!CrashLog.share(context)) app.push(Page.Document(tr("Last crash"), CrashLog.PAGE)) } }, icon = KIcons.Warning, detail = tr("Nothing is sent unless you send it. Addresses and logins are left out.")) }
    }
}

fun openLink(context: android.content.Context, url: String): Boolean = runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
