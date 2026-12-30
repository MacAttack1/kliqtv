package tv.kliq.app.ui.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.ProgrammeEntity
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.Page
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.minutesLeft
import tv.kliq.app.ui.util.rememberClockFormat
import tv.kliq.app.ui.util.rememberDayFormat
import tv.kliq.core.guide.progress

/** What can be done with a channel. Opened by holding OK, or a long press. */
@Composable
fun ChannelActions(app: AppModel, channel: ChannelRow, onClose: () -> Unit) {
    val hidden by produceState(false, channel.id) { value = app.graph.channels.prefs(channel.id).hidden }
    KSheet(onClose, channel.name) {
        KRow("Watch", { app.watch(channel.id, true); onClose() }, icon = KIcons.Play)
        KRow(if (channel.favorite) "Remove from favorites" else "Add to favorites", { app.live.toggleFavorite(channel.id, !channel.favorite); onClose() }, icon = if (channel.favorite) KIcons.StarFilled else KIcons.Star)
        KRow("Edit channel", { app.live.fullscreen = false; app.push(Page.ChannelEditor(channel.id)); onClose() }, detail = "Name, logo, country and groups", icon = KIcons.Edit)
        KRow("Match to the guide", { app.live.fullscreen = false; app.push(Page.GuideMatch(channel.id)); onClose() }, detail = if (channel.epgChannelId == null) "No listings are linked yet" else "Listings are linked", icon = KIcons.Guide)
        KRow(if (hidden) "Show in lists again" else "Hide channel", { app.launch { app.graph.channels.setHidden(channel.id, !hidden) }; onClose() }, detail = if (hidden) null else "Bring it back from Settings", icon = if (hidden) KIcons.Show else KIcons.Hide)
    }
}

/** Programme details. Offers Watch only while the programme is on, and promises nothing it cannot do. */
@Composable
fun ProgrammeDetails(app: AppModel, channel: ChannelRow, programme: ProgrammeRow, onClose: () -> Unit) {
    val full by produceState<ProgrammeEntity?>(null, programme.id) { value = app.graph.channels.programme(programme.id) }
    val now = app.live.now; val live = now in programme.start until programme.stop
    KSheet(onClose, programme.title) {
        ProgrammeText(programme, full, now, Modifier.padding(horizontal = Space.l).padding(bottom = Space.m), channel.name)
        if (live) KRow("Watch now", { app.watch(channel.id, true); onClose() }, icon = KIcons.Play)
        else KRow("Watch ${channel.name}", { app.watch(channel.id, true); onClose() }, detail = app.live.row(app.live.cursor)?.takeIf { it.channel.id == channel.id }?.nowNext(now)?.now?.let { "On now: ${it.title}" }, icon = KIcons.Play)
        KRow(if (channel.favorite) "Remove channel from favorites" else "Add channel to favorites", { app.live.toggleFavorite(channel.id, !channel.favorite); onClose() }, icon = if (channel.favorite) KIcons.StarFilled else KIcons.Star)
    }
}

@Composable
fun ProgrammeText(p: ProgrammeRow, full: ProgrammeEntity?, now: Long, modifier: Modifier = Modifier, channelName: String? = null, lines: Int = 10) {
    val clock = rememberClockFormat(); val day = rememberDayFormat(); val live = now in p.start until p.stop
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        val extra = listOfNotNull(p.episode, p.subtitle).joinToString(", ")
        if (extra.isNotEmpty()) Text(extra, style = Kliq.type.label, maxLines = 1)
        Text(listOfNotNull(channelName, "${if (live) "" else day(p.start) + ", "}${clock(p.start)} to ${clock(p.stop)}", p.category, if (live) minutesLeft(p.stop, now) else null).joinToString(", "), style = Kliq.type.time, color = Kliq.colors.muted)
        if (live) ProgressLine(progress(p.start, p.stop, now), Modifier.padding(vertical = 4.dp))
        full?.description?.let { Text(it, style = Kliq.type.body, maxLines = lines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
    }
}
