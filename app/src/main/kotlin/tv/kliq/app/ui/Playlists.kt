package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import tv.kliq.app.ui.util.awaitFrame
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tv.kliq.app.data.PlaylistInput
import tv.kliq.app.data.PlaylistSecret
import tv.kliq.app.data.db.PlaylistEntity
import tv.kliq.app.data.db.PlaylistType
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.ui.components.InlineError
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KChoiceRow
import tv.kliq.app.ui.components.KDialog
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSwitchRow
import tv.kliq.app.ui.components.KTextField
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.ago
import tv.kliq.app.ui.util.count
import tv.kliq.app.work.RefreshWorker

private fun typeName(t: PlaylistType) = when (t) { PlaylistType.M3U_URL -> tr("M3U address"); PlaylistType.M3U_FILE -> tr("M3U file"); PlaylistType.XTREAM -> tr("Xtream login") }

fun playlistStatus(p: PlaylistEntity): String = when {
    !p.enabled -> tr("Off")
    p.lastError != null -> tr("Could not refresh, showing the last saved channels")
    else -> tr("{0}, updated {1}", count(p.channelCount, "channel"), ago(p.lastSuccess).replaceFirstChar(Char::lowercase))
}

@Composable
fun PlaylistsPage(app: AppModel) {
    val playlists by app.graph.playlists.playlists.collectAsState(null); val entitlement by app.graph.entitlements.entitlement.collectAsState()
    val limit = remember(entitlement) { app.graph.entitlements.limits.playlists }
    PageScaffold(tr("Playlists"), app::pop, detail = tr("Your channels come from the playlists you add here.")) {
        val list = playlists ?: return@PageScaffold
        items(list, key = { it.id }) { p -> KRow(p.name, { app.push(Page.PlaylistDetail(p.id)) }, detail = playlistStatus(p), icon = KIcons.Playlist, value = typeName(p.type)) }
        item(key = "add") { KRow(tr("Add playlist"), { app.push(if (list.size < limit) Page.PlaylistForm(null) else Page.Premium) }, icon = KIcons.Add, detail = if (list.size < limit) null else tr("The free version includes one playlist")) }
        if (list.any { it.enabled && it.type != PlaylistType.M3U_FILE }) item(key = "refresh") { KRow(tr("Refresh everything now"), { RefreshWorker.runNow(app.getApplication(), force = true) }, icon = KIcons.Refresh, detail = tr("Updates playlists and guides in the background")) }
    }
}

@Composable
fun PlaylistFormPage(app: AppModel, id: Long?) = PageScaffold(if (id == null) tr("Add playlist") else tr("Edit playlist"), app::pop, detail = tr("Use the details from your TV provider. They are encrypted on this device and only sent to that provider.")) {
    item(key = "form") { PlaylistForm(app, id) { app.pop() } }
}

/** Adds or edits one playlist. Checks it by importing it, so an accepted playlist is one that works. */
@Composable
fun PlaylistForm(app: AppModel, id: Long?, onBusy: (Boolean) -> Unit = {}, onSaved: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var type by rememberSaveable { mutableStateOf(PlaylistType.M3U_URL) }; var name by rememberSaveable { mutableStateOf("") }
    // Account details stay out of saved instance state, which Android writes to disk.
    var address by remember { mutableStateOf("") }; var user by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }; var fileName by rememberSaveable { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }; var error by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(id) {
        val p = id?.let { app.graph.db.playlists().get(it) } ?: return@LaunchedEffect
        type = p.type; name = p.name
        app.graph.playlists.secretOf(p)?.let { address = it.url; user = it.username; password = it.password }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { file = uri; error = null; fileName = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: tr("Chosen file") }
    }

    fun save() {
        error = when {
            type == PlaylistType.M3U_FILE && file == null && id == null -> tr("Choose a playlist file first.")
            type != PlaylistType.M3U_FILE && address.isBlank() -> if (type == PlaylistType.XTREAM) tr("Enter the server address.") else tr("Enter the playlist address.")
            type == PlaylistType.XTREAM && (user.isBlank() || password.isBlank()) -> tr("Enter the user name and password.")
            else -> null
        }
        if (error != null) return
        onBusy(true)
        job = scope.launch {
            try {
                if (id == null) app.graph.playlists.add(when (type) { PlaylistType.M3U_URL -> PlaylistInput.Url(name, address); PlaylistType.XTREAM -> PlaylistInput.Xtream(name, address, user, password); PlaylistType.M3U_FILE -> PlaylistInput.LocalFile(name.ifBlank { fileName?.substringBeforeLast('.').orEmpty() }, file!!) })
                else app.graph.playlists.edit(id, name, if (type == PlaylistType.M3U_FILE) null else PlaylistSecret(address.trim(), user.trim(), password.trim()))
                app.launch { app.graph.epg.onChannelsChanged(); RefreshWorker.runNow(app.getApplication()) }
                onSaved()
            } catch (e: FriendlyException) { error = tr(e.problem.message) } finally { job = null; onBusy(false) }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = Space.s), Arrangement.spacedBy(Space.l)) {
        if (id == null) Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            KChip(tr("M3U address"), type == PlaylistType.M3U_URL, { type = PlaylistType.M3U_URL; error = null }); KChip(tr("Xtream login"), type == PlaylistType.XTREAM, { type = PlaylistType.XTREAM; error = null }); KChip(tr("File"), type == PlaylistType.M3U_FILE, { type = PlaylistType.M3U_FILE; error = null })
        }
        when (type) {
            PlaylistType.M3U_URL -> KTextField(address, { address = it }, tr("Playlist address"), hint = "http://example.com/playlist.m3u", keyboard = KeyboardType.Uri)
            PlaylistType.XTREAM -> { KTextField(address, { address = it }, tr("Server address"), hint = "http://example.com:8080", keyboard = KeyboardType.Uri); KTextField(user, { user = it }, tr("User name")); KTextField(password, { password = it }, tr("Password"), password = true) }
            PlaylistType.M3U_FILE -> if (id == null) KRow(fileName ?: tr("Choose a file"), { try { picker.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { error = tr("This device has no file browser. Use a playlist address, or install a file manager.") } }, icon = KIcons.Folder, detail = if (fileName == null) tr("An .m3u or .m3u8 file on this device") else tr("Choose again to change it"))
        }
        KTextField(name, { name = it }, tr("Name (optional)"), hint = tr("My playlist"), imeAction = ImeAction.Done)
        error?.let { InlineError(it) }
        if (job != null) Row(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            // Saving replaces the button that had focus, so hand it to Cancel.
            val cancel = remember { FocusRequester() }; val tv = Kliq.form.isTv
            KButton(tr("Cancel"), { job?.cancel(); job = null; onBusy(false) }, Modifier.focusRequester(cancel)); Loading(); Text(tr("Reading your channels"), style = Kliq.type.body, color = Kliq.colors.muted)
            if (tv) LaunchedEffect(Unit) { awaitFrame(); runCatching { cancel.requestFocus() } }
        }
        else KButton(if (id == null) tr("Add playlist") else tr("Save changes"), ::save, primary = true)
    }
}

@Composable
fun PlaylistDetailPage(app: AppModel, id: Long) {
    val playlists by app.graph.playlists.playlists.collectAsState(null); val p = playlists?.find { it.id == id }
    val scope = rememberCoroutineScope(); var working by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }
    PageScaffold(p?.name ?: tr("Playlist"), app::pop, detail = p?.let { "${typeName(it.type)}${if (it.type != PlaylistType.M3U_FILE) tr(" at {0}", it.host) else ""}" }) {
        if (p == null) return@PageScaffold
        item(key = "refresh") {
            KRow(if (working) tr("Refreshing") else tr("Refresh now"), {
                if (!working) scope.launch { working = true; try { app.graph.playlists.refresh(id); app.graph.epg.onChannelsChanged(); RefreshWorker.runNow(app.getApplication()) } catch (_: FriendlyException) { /* shown from the saved status */ } finally { working = false } }
            }, icon = KIcons.Refresh, detail = tr("Last updated {0}", ago(p.lastSuccess).replaceFirstChar(Char::lowercase)))
        }
        if (p.lastError != null) item(key = "error") { InlineError(tr(p.lastError), Modifier.fillMaxWidth().padding(Space.s)) }
        item(key = "on") { KSwitchRow(tr("Show its channels"), p.enabled, { on -> app.launch { app.graph.playlists.setEnabled(id, on); app.graph.epg.onChannelsChanged() } }) }
        if (p.type != PlaylistType.M3U_FILE) item(key = "interval") { KChoiceRow(tr("Refresh automatically"), listOf(6, 12, 24, 72, 168, 0), p.refreshHours, ::hoursName, { h -> app.launch { app.graph.playlists.setRefreshHours(id, h) } }) }
        item(key = "edit") { KRow(tr("Edit"), { app.push(Page.PlaylistForm(id)) }, icon = KIcons.Edit, detail = if (p.type == PlaylistType.M3U_FILE) tr("Name") else tr("Name and login")) }
        section(tr("About this playlist"))
        item(key = "count") { KRow(tr("Channels"), { app.live.choose(tv.kliq.app.data.ChannelFilter.Playlist(id)); app.open(Tab.LIVE) }, value = "%,d".format(p.channelCount), detail = tr("See them in Live TV")) }
        if (p.onDemandSkipped > 0) note(tr("{0} in this playlist are left out. KLIQ TV plays live channels.", count(p.onDemandSkipped, "film or episode", "films and episodes")))
        p.expiresAt?.let { at -> item(key = "expiry") { KRow(tr("Account ends"), {}, value = java.text.DateFormat.getDateInstance().format(java.util.Date(at))) } }
        item(key = "delete") { KRow(tr("Delete playlist"), { deleting = true }, icon = KIcons.Delete, danger = true) }
    }
    if (deleting && p != null) KDialog({ deleting = false }, tr("Delete {0}?", p.name), tr("Its channels, favorites and groups are removed from this device. Your account with the provider is not affected."), tr("Delete"), { deleting = false; app.live.stop(); app.pop(); app.launch { app.graph.playlists.delete(id) } }, danger = true)
}

fun hoursName(h: Int) = when (h) { 0 -> tr("Never"); 24 -> tr("Every day"); 72 -> tr("Every 3 days"); 168 -> tr("Every week"); else -> tr("Every {0} hours", h) }
