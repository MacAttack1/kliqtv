package tv.kliq.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.kliq.app.data.EpgRepository
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.EpgSourceEntity
import tv.kliq.app.data.db.SourceKind
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.ui.components.InlineError
import tv.kliq.app.ui.components.KCheckMark
import tv.kliq.app.ui.components.KDialog
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.KSwitchRow
import tv.kliq.app.ui.components.KTextField
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.ago
import tv.kliq.app.ui.util.count
import tv.kliq.app.work.RefreshWorker
import tv.kliq.core.epg.RegistrySource
import tv.kliq.core.epg.SourceHealth
import tv.kliq.core.epg.SourceState

const val GUIDE_NOTE = "These guides are published by independent projects, not by KLIQ TV. Listings can be missing or wrong, and a guide can stop at any time."

fun guideStatus(s: EpgSourceEntity, refreshing: Boolean, now: Long = System.currentTimeMillis()): String = when {
    refreshing -> "Updating now"
    !s.enabled -> "Off"
    else -> when (SourceHealth(s.lastSuccess, s.lastAttempt, s.failures).state(now, s.intervalHours)) {
        SourceState.NEVER_LOADED -> "Waiting for its first update"
        SourceState.FAILING -> if (s.lastSuccess == null) "Not working. ${s.lastError.orEmpty()}" else "Not updating since ${ago(s.lastSuccess)}. Saved listings are still shown."
        SourceState.STALE -> "Out of date, last updated ${ago(s.lastSuccess)}"
        SourceState.HEALTHY -> "Lists ${count(s.matchedCount, "of your channels", "of your channels")}, updated ${ago(s.lastSuccess).replaceFirstChar(Char::lowercase)}"
    }
}

/** Checklist of the guides known for the chosen countries. */
fun LazyListScope.guidePicker(sources: List<RegistrySource>, chosen: Set<String>, onChange: (Set<String>) -> Unit) = items(sources, key = { "guide:${it.id}" }) { s ->
    val on = s.id in chosen
    KRow(s.name, { onChange(if (on) chosen - s.id else chosen + s.id) }, Modifier.semantics { role = Role.Checkbox; stateDescription = if (on) "Selected" else "Not selected" },
        detail = listOfNotNull(java.net.URI(s.url).host, s.sizeMb?.takeIf { it >= 10 }?.let { "large download, about $it MB" }, s.note).joinToString(", ")) { KCheckMark(on) }
}

@Composable
fun GuideSourcesPage(app: AppModel, settings: Settings) {
    val sources by app.graph.epg.sources.collectAsState(null); val refreshing by app.graph.epg.refreshing.collectAsState(); val entitlement by app.graph.entitlements.entitlement.collectAsState()
    val suggested by produceState(emptyList<RegistrySource>(), settings.countries) { value = app.graph.epg.suggested(settings.countries) }
    var open by remember { mutableStateOf<Long?>(null) }; var adding by remember { mutableStateOf(false) }
    PageScaffold("TV guide", app::pop, detail = "Listings are matched to your channels by name. Channels keep working without them.") {
        val list = sources ?: return@PageScaffold
        item(key = "refresh") { KRow("Update guides now", { RefreshWorker.runNow(app.getApplication(), force = true) }, icon = KIcons.Refresh, detail = if (refreshing != null) "Updating in the background" else list.mapNotNull { it.lastSuccess }.maxOrNull()?.let { "Last updated ${ago(it).replaceFirstChar(Char::lowercase)}" }, enabled = list.isNotEmpty()) }
        item(key = "countries") { KRow("Countries", { app.push(Page.Countries) }, icon = KIcons.Globe, value = countrySummary(settings.countries)) }
        if (list.isNotEmpty()) section("In use")
        items(list, key = { it.id }) { s -> KRow(s.name, { open = s.id }, detail = guideStatus(s, refreshing == s.id), icon = if (s.failures >= 3) KIcons.Warning else KIcons.Guide) }
        section("Add a guide")
        val free = !entitlement.isPremium && list.count { it.kind == SourceKind.CUSTOM } >= 1
        item(key = "own") { KRow("Enter a guide address", { if (free) app.push(Page.Premium) else adding = true }, icon = KIcons.Link, detail = if (free) "The free version includes one guide address of your own" else "An XMLTV file, .xml or .gz") }
        val used = list.mapNotNull { it.registryId }.toSet(); val more = suggested.filter { it.id !in used }
        if (more.isNotEmpty()) { note(GUIDE_NOTE); guidePicker(more, emptySet()) { picked -> app.launch { app.graph.epg.chooseRegistrySources(used + picked); RefreshWorker.runNow(app.getApplication()) } } }
        else if (settings.countries.isEmpty()) note("Choose your countries to see guides for them.")
    }
    sources?.find { it.id == open }?.let { s -> GuideSourceSheet(app, s, refreshing == s.id, entitlement.isPremium) { open = null } }
    if (adding) AddGuideDialog(app) { adding = false }
}

@Composable
private fun GuideSourceSheet(app: AppModel, s: EpgSourceEntity, refreshing: Boolean, premium: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    KSheet(onClose, s.name) {
        KRow(if (refreshing) "Updating" else "Update now", { if (!refreshing) app.launch { runCatching { app.graph.epg.refresh(s.id) } } }, icon = KIcons.Refresh, detail = guideStatus(s, refreshing))
        KSwitchRow("Use this guide", s.enabled, { on -> app.launch { app.graph.epg.setEnabled(s.id, on) } })
        val next = listOf(6, 12, 24, 72).let { it[(it.indexOf(s.intervalHours) + 1) % it.size] }
        KRow("Update", { if (premium) app.launch { app.graph.epg.setInterval(s.id, next) } else { onClose(); app.push(Page.Premium) } }, value = hoursName(s.intervalHours), detail = if (premium) null else "Part of Premium", icon = KIcons.Clock)
        KRow("Prefer this guide", { if (premium) { app.launch { app.graph.epg.prefer(s.id) }; onClose() } else { onClose(); app.push(Page.Premium) } }, detail = if (premium) "Wins when several guides list the same channel" else "Part of Premium", icon = KIcons.Up)
        if (s.kind != SourceKind.PLAYLIST) KRow("Remove", { scope.launch { onClose() }; app.launch { app.graph.epg.remove(s.id) } }, icon = KIcons.Delete, danger = true)
    }
}

@Composable
fun AddGuideDialog(app: AppModel, onClose: () -> Unit) {
    var address by remember { mutableStateOf("") }; var error by remember { mutableStateOf<String?>(null) }; var working by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    KDialog(onClose, "Add a guide", null, if (working) "Checking" else "Add guide", {
        scope.launch { working = true; error = null; try { app.graph.epg.addCustom("", address); onClose() } catch (e: FriendlyException) { error = e.problem.message } finally { working = false } }
    }, confirmEnabled = address.isNotBlank() && !working) {
        KTextField(address, { address = it }, "Guide address", Modifier.fillMaxWidth(), hint = "https://example.com/guide.xml.gz", keyboard = KeyboardType.Uri, imeAction = ImeAction.Done)
        error?.let { InlineError(it) }
    }
}

/** Links one channel to a guide entry by hand. */
@Composable
fun GuideMatchPage(app: AppModel, channelId: Long) {
    val epg = app.graph.epg; var query by rememberSaveable { mutableStateOf("") }; var version by remember { mutableIntStateOf(0) }; var working by remember { mutableStateOf(false) }
    val name by produceState("") { value = app.graph.channels.row(channelId)?.name.orEmpty() }
    val linked by produceState<Pair<String, Boolean>?>(null, version) { value = epg.linked(channelId) }
    var found by remember { mutableStateOf<List<EpgRepository.Suggestion>?>(null) }
    LaunchedEffect(query) { if (query.isNotEmpty()) delay(300); found = epg.suggestions(channelId, query) }
    PageScaffold("Match to the guide", app::pop, detail = "Choose the listings for $name. Your choice is kept when playlists and guides update.") {
        linked?.let { (guide, manual) ->
            item(key = "linked") { KRow(guide, {}, detail = if (manual) "Linked by you" else "Linked automatically", icon = KIcons.Check) }
            if (manual) item(key = "auto") { KRow("Go back to automatic", { app.launch { epg.unassign(channelId); version++ } }, icon = KIcons.Refresh) }
        }
        item(key = "query") { KTextField(query, { query = it }, "", Modifier.padding(Space.s), hint = "Search guide channels", leading = KIcons.Search, imeAction = ImeAction.Done) }
        if (working) item(key = "working") { Loading(Modifier.fillMaxWidth().padding(Space.xl), "Getting its listings") }
        val list = found
        if (list != null && list.isEmpty()) note(if (query.isBlank()) "Nothing similar was found. Search for the channel's name, or add a guide that covers it." else "No guide channel matches \"$query\".")
        items(list.orEmpty(), key = { it.epgChannelId }) { s ->
            KRow(s.name, { if (!working) app.launch { working = true; runCatching { epg.assign(channelId, s.epgChannelId) }; working = false; version++ } }, detail = "${s.xmltvId}, ${s.source}")
        }
    }
}
