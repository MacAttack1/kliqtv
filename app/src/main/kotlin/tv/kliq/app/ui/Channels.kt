package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.db.ChannelEntity
import tv.kliq.app.data.db.ChannelPrefsEntity
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.ui.components.KCheckMark
import tv.kliq.app.ui.components.KChoiceRow
import tv.kliq.app.ui.components.KDialog
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KTextField
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Space
import tv.kliq.core.country.Countries

/** Everything a person can change about one channel. Saved as they go, and kept across refreshes. */
@Composable
fun ChannelEditorPage(app: AppModel, id: Long) {
    val repo = app.graph.channels; var channel by remember { mutableStateOf<ChannelEntity?>(null) }; var prefs by remember { mutableStateOf<ChannelPrefsEntity?>(null) }
    var name by remember { mutableStateOf("") }; var logo by remember { mutableStateOf("") }
    val groups by repo.customGroups.collectAsState(emptyList()); val member by remember { repo.groupsOf(id) }.collectAsState(emptyList()); var naming by remember { mutableStateOf(false) }
    LaunchedEffect(id) { val c = repo.channel(id); val p = repo.prefs(id); name = p.customName ?: c?.name.orEmpty(); logo = p.customLogo.orEmpty(); channel = c; prefs = p }
    fun save(change: (ChannelPrefsEntity) -> ChannelPrefsEntity) { val p = change(prefs ?: return); prefs = p; app.launch { repo.savePrefs(change(repo.prefs(id))) } }
    fun leave() {
        val p = prefs; val c = channel
        if (p != null && c != null) { val n = name.trim().takeIf { it.isNotEmpty() && it != c.name }; val l = logo.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }; if (n != p.customName || l != p.customLogo) save { it.copy(customName = n, customLogo = l) } }
        app.pop()
    }
    androidx.activity.compose.BackHandler(onBack = ::leave)
    PageScaffold(tr("Edit channel"), ::leave, detail = channel?.let { tr("From the playlist: {0}{1}", it.name, it.groupTitle?.let { g -> tr(", in {0}", g) }.orEmpty()) }) {
        val c = channel ?: return@PageScaffold; val p = prefs ?: return@PageScaffold
        item(key = "name") { KTextField(name, { name = it }, tr("Name"), Modifier.padding(Space.s), hint = c.name) }
        item(key = "logo") { KTextField(logo, { logo = it }, tr("Logo address"), Modifier.padding(Space.s), hint = tr("Uses the playlist's logo"), keyboard = KeyboardType.Uri, imeAction = ImeAction.Done) }
        item(key = "country") {
            val options = listOf<String?>(null) + (app.live.choices.countries.map { it.country } + Countries.popular).distinct()
            KChoiceRow(tr("Country"), options, p.countryOverride, { if (it == null) tr("Automatic{0}", c.country?.let { d -> " (${Countries[d]?.shown()})" }.orEmpty()) else Countries[it]?.shown() ?: it }, { v -> save { it.copy(countryOverride = v) }; app.launch { app.graph.epg.onChannelsChanged() } })
        }
        item(key = "guide") { KRow(tr("TV guide match"), { app.push(Page.GuideMatch(id)) }, icon = KIcons.Guide, detail = tr("Choose which listings this channel shows")) }
        item(key = "audio") { KChoiceRow(tr("Audio"), languageOptions, p.audioLanguage, { if (it == null) tr("Same as Playback settings") else languageName(it) }, { v -> save { it.copy(audioLanguage = v) } }) }
        item(key = "subtitles") { KChoiceRow(tr("Subtitles"), languageOptions, p.subtitleLanguage, { if (it == null) tr("Same as Playback settings") else languageName(it) }, { v -> save { it.copy(subtitleLanguage = v) } }) }
        item(key = "place") { KChoiceRow(tr("Place in the list"), listOf<Boolean?>(null, true, false), when { p.customPosition == null -> null; p.customPosition < c.position -> true; else -> false }, { when (it) { null -> tr("Playlist order"); true -> tr("First"); false -> tr("Last") } }, { v -> app.launch { repo.place(id, v); prefs = repo.prefs(id) } }) }
        section(tr("Your groups"))
        items(groups, key = { it.id }) { g -> val on = g.id in member; KRow(g.name, { app.launch { repo.setInGroup(g.id, id, !on) } }, Modifier.semantics { role = Role.Checkbox; stateDescription = if (on) tr("In this group") else tr("Not in this group") }) { KCheckMark(on) } }
        item(key = "new") { KRow(tr("New group"), { if (groups.size < app.graph.entitlements.limits.customGroups) naming = true else app.push(Page.Premium) }, icon = KIcons.Add) }
        section(tr("Reset"))
        item(key = "reset") { KRow(tr("Undo every change to this channel"), { app.launch { val kept = repo.prefs(id); repo.savePrefs(ChannelPrefsEntity(id, favorite = kept.favorite, favoritePosition = kept.favoritePosition)); app.graph.epg.unassign(id); prefs = repo.prefs(id); name = c.name; logo = "" } }, icon = KIcons.Refresh, detail = tr("It stays in your favorites and groups")) }
    }
    if (naming) NameDialog(tr("New group"), "", { naming = false }) { n -> app.launch { repo.setInGroup(repo.createGroup(n), id, true) } }
}

@Composable
fun NameDialog(title: String, initial: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    KDialog(onClose, title, null, tr("Save"), { onSave(name.trim()); onClose() }, confirmEnabled = name.isNotBlank()) { KTextField(name, { name = it.take(40) }, tr("Name"), Modifier.fillMaxWidth(), imeAction = ImeAction.Done) }
}

@Composable
fun GroupsPage(app: AppModel) {
    val groups by app.graph.channels.customGroups.collectAsState(null); var naming by remember { mutableStateOf(false) }
    PageScaffold(tr("Your groups"), app::pop, detail = tr("Groups appear in Live TV beside your playlist's own categories.")) {
        val list = groups ?: return@PageScaffold; val allowed = list.size < app.graph.entitlements.limits.customGroups
        items(list, key = { it.id }) { g -> KRow(g.name, { app.push(Page.Group(g.id)) }, icon = KIcons.Folder) }
        item(key = "new") { KRow(tr("New group"), { if (allowed) naming = true else app.push(Page.Premium) }, icon = KIcons.Add, detail = if (allowed) tr("Then hold a channel in Live TV and choose Edit channel to add it") else tr("The free version includes one group")) }
    }
    if (naming) NameDialog(tr("New group"), "", { naming = false }) { n -> app.launch { app.graph.channels.createGroup(n) } }
}

@Composable
fun GroupPage(app: AppModel, id: Long) {
    val repo = app.graph.channels; val groups by repo.customGroups.collectAsState(emptyList()); val name = groups.find { it.id == id }?.name.orEmpty(); val changes by repo.changes.collectAsState(0)
    var rows by remember { mutableStateOf<List<ChannelRow>>(emptyList()) }; var renaming by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(changes) { rows = repo.rows(repo.ids(ChannelFilter.Custom(id)).asList()) }
    PageScaffold(name, app::pop) {
        item(key = "browse") { KRow(tr("Open in Live TV"), { app.browse(ChannelFilter.Custom(id)) }, icon = KIcons.Live, value = "%,d".format(rows.size), enabled = rows.isNotEmpty()) }
        item(key = "rename") { KRow(tr("Rename"), { renaming = true }, icon = KIcons.Edit) }
        item(key = "order") { KRow(tr("Change order"), { app.push(Page.GroupOrder(id, name)) }, icon = KIcons.List, enabled = rows.size > 1) }
        item(key = "delete") { KRow(tr("Delete group"), { deleting = true }, icon = KIcons.Delete, danger = true) }
        if (rows.isNotEmpty()) section(tr("Channels"))
        items(rows, key = { it.id }) { c -> KRow(c.name, { app.launch { repo.setInGroup(id, c.id, false) } }, icon = KIcons.Close, detail = tr("Remove from this group")) }
    }
    if (renaming) NameDialog(tr("Rename group"), name, { renaming = false }) { n -> app.launch { repo.renameGroup(id, n) } }
    if (deleting) KDialog({ deleting = false }, tr("Delete {0}?", name), tr("The channels in it are not affected."), tr("Delete"), { deleting = false; app.pop(); app.launch { repo.deleteGroup(id) } }, danger = true)
}
