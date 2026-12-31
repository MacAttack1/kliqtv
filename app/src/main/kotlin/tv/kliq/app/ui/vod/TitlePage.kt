package tv.kliq.app.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import tv.kliq.app.data.db.VodEpisodeEntity
import tv.kliq.app.data.db.VodItemEntity
import tv.kliq.app.data.db.VodProgressEntity
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.ui.AppModel
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.InlineError
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KChip
import tv.kliq.app.ui.components.KIconButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSheet
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.ProgressLine
import tv.kliq.app.ui.components.mutedColor
import tv.kliq.app.ui.theme.FormFactor
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.Strings
import tv.kliq.app.ui.util.tr
import tv.kliq.core.vod.VodKind
import tv.kliq.core.xtream.XtreamDetails

fun lengthText(seconds: Int): String { val m = (seconds + 30) / 60; return if (m >= 60 && m % 60 == 0) tr("{0} h", m / 60) else if (m >= 60) tr("{0} h {1} min", m / 60, m % 60) else tr("{0} min", m.coerceAtLeast(1)) }

/** Providers often repeat the series and number in an episode's title, which leaves nothing to show. */
fun episodeTitle(e: VodEpisodeEntity): String? = e.title?.let { t -> tv.kliq.core.vod.VodTitles.episode(t)?.let { it.title.orEmpty() } ?: t }?.ifBlank { null }

private class TitleData(val item: VodItemEntity, val favorite: Boolean, val places: Map<String, VodProgressEntity>, val episodes: List<VodEpisodeEntity>)

/** Everything about one movie or series, with Play where the remote already is. */
@Composable
fun TitlePage(app: AppModel, id: Long) {
    val model = app.vod; val repo = app.graph.vod; val tv = Kliq.form.isTv
    var data by remember { mutableStateOf<TitleData?>(null) }; var details by remember { mutableStateOf<XtreamDetails?>(null) }; var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }; var season by rememberSaveable { mutableStateOf<Int?>(null) }; var managing by remember { mutableStateOf<VodEpisodeEntity?>(null) }
    suspend fun read() { val item = repo.item(id) ?: return app.pop(); data = TitleData(item, repo.row(id)?.favorite == true, repo.progress(id), repo.episodes(id)) }
    LaunchedEffect(model.version) { read() }
    LaunchedEffect(attempt) { problem = null; try { details = repo.load(id); read() } catch (e: FriendlyException) { problem = tr(e.problem.message) } }
    val d = data ?: return Box(Modifier.fillMaxSize()); val item = d.item; val series = item.kind == VodKind.SERIES
    val waiting = details == null && problem == null

    val last = d.places.values.maxByOrNull { it.watchedAt }; val lastIndex = d.episodes.indexOfFirst { it.key == last?.episodeKey }
    val current: VodEpisodeEntity? = if (!series) null else if (last?.finished == true) d.episodes.getOrNull(lastIndex + 1) ?: d.episodes.firstOrNull() else d.episodes.getOrNull(lastIndex) ?: d.episodes.firstOrNull()
    val place = d.places[current?.key.orEmpty()]?.takeIf { !it.finished && it.positionMs > 0 }
    val seasons = d.episodes.map { it.season }.distinct(); val shown = season?.takeIf(seasons::contains) ?: current?.season ?: seasons.firstOrNull()

    val head: @Composable (Modifier) -> Unit = { m ->
        Column(m, Arrangement.spacedBy(Space.m)) {
            Text(item.title, Modifier.semantics { heading() }, style = if (tv) Kliq.type.display.copy(fontSize = Kliq.type.display.fontSize * 0.85f, lineHeight = Kliq.type.display.lineHeight * 0.85f) else Kliq.type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val facts = listOfNotNull((item.year ?: details?.year)?.toString(), details?.seconds?.takeIf { !series }?.let(::lengthText), if (series && seasons.isNotEmpty()) (if (seasons.size == 1) tr("1 season") else tr("{0} seasons", seasons.size)) else null, details?.genre, (details?.rating ?: item.rating)?.let { tr("rated {0}", "%.1f".format(Strings.locale, it)) })
            if (facts.isNotEmpty()) Text(facts.joinToString(", "), style = Kliq.type.label, color = Kliq.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (place != null) Row(Modifier.widthIn(max = 420.dp), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
                ProgressLine(place.fraction, Modifier.weight(1f), 4.dp); Text(tr("{0} left", lengthText(((place.durationMs - place.positionMs) / 1000).toInt())), style = Kliq.type.time, color = Kliq.colors.muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                val label = if (current != null) { if (place != null) tr("Continue {0}", shortEpisode(current.key)) else tr("Play {0}", shortEpisode(current.key)) } else if (place != null) tr("Continue") else tr("Play")
                KButton(label, { model.play(id, current?.key) }, Modifier.testTag("play"), icon = KIcons.Play, primary = true, enabled = !series || current != null)
                if (place != null) { if (tv) KButton(tr("Start over"), { model.play(id, current?.key, fromStart = true) }, icon = KIcons.Restart) else KIconButton(KIcons.Restart, tr("Start over"), { model.play(id, current?.key, fromStart = true) }) }
                KIconButton(if (d.favorite) KIcons.StarFilled else KIcons.Star, if (d.favorite) tr("Remove from favorites") else tr("Add to favorites"), { model.setFavorite(id, !d.favorite) }, tint = if (d.favorite) Kliq.colors.accentText else Color.Unspecified)
                if (!series) { val seen = d.places[""]?.finished == true; KIconButton(KIcons.Watched, if (seen) tr("Mark as not watched") else tr("Mark as watched"), { app.launch { repo.setWatched(id, "", !seen) } }, tint = if (seen) Kliq.colors.accentText else Color.Unspecified) }
            }
            details?.plot?.let { Text(it, Modifier.widthIn(max = 640.dp), style = Kliq.type.body, maxLines = if (tv && series) 4 else if (tv) 7 else 20, overflow = TextOverflow.Ellipsis) }
            val people = listOfNotNull(details?.director?.let { tr("Director: {0}", it) }, details?.cast?.let { tr("Cast: {0}", it) })
            people.forEach { Text(it, Modifier.widthIn(max = 640.dp), style = Kliq.type.small, color = Kliq.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (tv) Backdrop(details?.backdrop, item)
        FocusScope(modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().testTag("title"), rememberLazyListState(), PaddingValues(start = if (tv) 48.dp else 0.dp, end = if (tv) 40.dp else 0.dp, top = if (tv) 44.dp else 0.dp, bottom = Space.xxl), horizontalAlignment = if (tv) Alignment.Start else Alignment.CenterHorizontally) {
                if (!tv) item(key = "back") { Row(Modifier.fillMaxWidth().padding(Space.s, Space.s)) { KIconButton(KIcons.Back, tr("Back"), app::pop) } }
                item(key = "head") {
                    if (tv) head(Modifier.fillMaxWidth(0.62f).padding(bottom = Space.l))
                    else Row(Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(horizontal = Space.l).padding(bottom = Space.l), Arrangement.spacedBy(Space.l)) {
                        if (Kliq.form == FormFactor.TABLET) Poster(item.poster ?: details?.poster, item.title, Modifier.width(200.dp).aspectRatio(2f / 3f).clip(Shapes.medium))
                        Column(Modifier.weight(1f), Arrangement.spacedBy(Space.l)) { if (Kliq.form == FormFactor.PHONE) PhonePicture(details?.backdrop, item); head(Modifier.fillMaxWidth()) }
                    }
                }
                // Beside the poster on a TV, not over it.
                val row = Modifier.widthIn(max = if (tv) 620.dp else 840.dp).fillMaxWidth()
                if (series) {
                    if (waiting && d.episodes.isEmpty()) item(key = "loading") { Loading(row.padding(Space.xl), tr("Getting the episodes")) }
                    if (problem != null && d.episodes.isEmpty()) item(key = "problem") { Column(row.padding(horizontal = if (tv) 0.dp else Space.l), Arrangement.spacedBy(Space.m)) { InlineError(problem!!); KButton(tr("Try again"), { attempt++ }, icon = KIcons.Refresh) } }
                    if (!waiting && problem == null && d.episodes.isEmpty()) item(key = "none") { Text(tr("The provider lists no episodes for this series."), row.padding(horizontal = if (tv) 0.dp else Space.l), style = Kliq.type.body, color = Kliq.colors.muted) }
                    if (seasons.size > 1) item(key = "seasons") { LazyRow(row.focusGroup().padding(bottom = Space.m), contentPadding = PaddingValues(horizontal = if (tv) 0.dp else Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) { items(seasons, key = { it }) { s -> KChip(tr("Season {0}", s), s == shown, { season = s }) } } }
                    items(d.episodes.filter { it.season == shown }, key = { it.key }) { e -> Episode(e, item, d.places[e.key], row.padding(horizontal = if (tv) 0.dp else Space.s), { managing = e }) { model.play(id, e.key) } }
                }
            }
        }
    }
    managing?.let { e ->
        val seen = d.places[e.key]?.finished == true
        KSheet({ managing = null }, episodeLabel(e.key)) {
            KRow(tr("Play"), { managing = null; model.play(id, e.key) }, icon = KIcons.Play)
            KRow(tr("Start over"), { managing = null; model.play(id, e.key, fromStart = true) }, icon = KIcons.Restart)
            KRow(if (seen) tr("Mark as not watched") else tr("Mark as watched"), { managing = null; app.launch { repo.setWatched(id, e.key, !seen) } }, icon = KIcons.Watched)
        }
    }
}

/** The picture behind a title on TV, faded into the page so text stays readable on any image. */
@Composable
private fun Backdrop(url: String?, item: VodItemEntity) = Box(Modifier.fillMaxSize(), Alignment.TopEnd) {
    val back = Kliq.colors.background; var failed by remember(url) { mutableStateOf(false) }
    if (url != null && !failed) AsyncImage(remember(url) { backdropUrl(url) }, null, Modifier.fillMaxWidth(0.66f).aspectRatio(16f / 9f).drawWithContent {
        drawContent(); drawRect(Brush.horizontalGradient(0f to back, 0.75f to back.copy(alpha = 0.25f), 1f to back.copy(alpha = 0.1f))); drawRect(Brush.verticalGradient(0.45f to Color.Transparent, 1f to back))
    }, contentScale = ContentScale.Crop, onError = { failed = true })
    else Poster(item.poster, item.title, Modifier.padding(48.dp).width(220.dp).aspectRatio(2f / 3f).clip(Shapes.medium))
}

@Composable
private fun PhonePicture(url: String?, item: VodItemEntity) {
    var failed by remember(url) { mutableStateOf(false) }
    if (url != null && !failed) AsyncImage(remember(url) { backdropUrl(url) }, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Shapes.medium).background(Kliq.colors.surface), contentScale = ContentScale.Crop, onError = { failed = true })
    else Poster(item.poster, item.title, Modifier.width(150.dp).aspectRatio(2f / 3f).clip(Shapes.medium))
}

@Composable
private fun Episode(e: VodEpisodeEntity, item: VodItemEntity, place: VodProgressEntity?, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val title = remember(e) { episodeTitle(e) ?: tr("Episode {0}", e.number) }
    KSurface(onClick, modifier.semantics { contentDescription = "${episodeLabel(e.key)}, $title" }, onLongClick = onLong, memo = "episode:${e.key}") {
        Row(Modifier.padding(Space.m, Space.s), Arrangement.spacedBy(Space.l), Alignment.CenterVertically) {
            Box(Modifier.width(if (Kliq.form.isTv) 128.dp else 112.dp).aspectRatio(16f / 9f).clip(Shapes.small)) {
                Poster(e.image, "${e.number}", Modifier.fillMaxSize())
                if (place != null) ProgressLine(place.fraction, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), 4.dp)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text("${e.number}   $title", style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(e.seconds?.let(::lengthText), if (place?.finished == true) tr("Watched") else null)
                if (facts.isNotEmpty()) Text(facts.joinToString(", "), style = Kliq.type.small, color = mutedColor)
                e.plot?.let { Text(it, style = Kliq.type.small, color = mutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}
