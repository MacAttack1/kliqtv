package tv.kliq.app.ui

import tv.kliq.app.ui.util.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import tv.kliq.app.ui.components.FocusScope
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KliqMark
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.Wordmark
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.ui.util.count
import tv.kliq.core.country.Countries
import tv.kliq.core.epg.RegistrySource

private enum class Step { WELCOME, COUNTRIES, PLAYLIST, GUIDE, DONE }

/** First run. Only the welcome screen is unavoidable, everything after it can be skipped. */
@Composable
fun Onboarding(app: AppModel) {
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    // The device's own region is the likeliest answer, and one tap clears it.
    var countries by rememberSaveable { mutableStateOf(listOfNotNull(Locale.getDefault().country.uppercase().takeIf { it in Countries.codes })) }
    var query by rememberSaveable { mutableStateOf("") }; var adding by rememberSaveable { mutableStateOf(false) }; var saving by remember { mutableStateOf(false) }
    // A playlist exists from the moment its first import starts. It counts once that has worked.
    val all by app.graph.playlists.playlists.collectAsState(emptyList()); val playlists = all.filter { it.lastSuccess != null }; val sources by app.graph.epg.sources.collectAsState(emptyList())

    fun saveCountries() { val set = countries.toSet(); app.change { it.copy(countries = set) } }
    fun back() { if (adding) adding = false else if (step != Step.WELCOME) step = Step.entries[step.ordinal - 1] }
    BackHandler(step != Step.WELCOME || adding, ::back)

    when (step) {
        Step.WELCOME -> Welcome { step = Step.COUNTRIES }
        Step.COUNTRIES -> PageScaffold(tr("Which countries do you watch?"), ::back, detail = tr(COUNTRY_NOTE), actions = { StepButtons(if (countries.isEmpty()) tr("Continue without") else tr("Continue with {0}", countries.size), { saveCountries(); step = Step.PLAYLIST }) }) {
            countryPicker(query, { query = it }, countries.toSet()) { countries = it.toList() }
        }
        Step.PLAYLIST -> {
            val limit = app.graph.entitlements.limits.playlists
            if (adding || saving || playlists.isEmpty()) PageScaffold(tr("Add your playlist"), ::back, startInList = true, detail = tr("KLIQ TV plays channels from your own TV provider. Use the details they gave you. They are encrypted on this device and only sent to that provider."), actions = if (playlists.isEmpty()) ({ StepButtons(null, {}, tr("Skip for now")) { step = Step.GUIDE } }) else null) {
                item(key = "form") { PlaylistForm(app, null, { saving = it }) { adding = false } }
            } else PageScaffold(tr("Your playlist is ready"), ::back, actions = { StepButtons(tr("Continue"), { step = Step.GUIDE }) }) {
                items(playlists, key = { it.id }) { p -> KRow(p.name, {}, detail = playlistStatus(p), icon = KIcons.Check) }
                if (playlists.size < limit) item(key = "more") { KRow(tr("Add another playlist"), { adding = true }, icon = KIcons.Add) }
            }
        }
        Step.GUIDE -> GuideStep(app, countries.toSet(), ::back) { step = Step.DONE }
        Step.DONE -> Done(playlists.sumOf { it.channelCount }, sources.count { it.enabled }) { app.finishOnboarding() }
    }
}

@Composable
private fun StepButtons(primary: String?, onPrimary: () -> Unit, skip: String? = null, onSkip: () -> Unit = {}) = Row(Modifier.padding(vertical = Space.s), Arrangement.spacedBy(Space.s)) {
    if (primary != null) KButton(primary, onPrimary, primary = true)
    if (skip != null) KButton(skip, onSkip)
}

@Composable
private fun Welcome(onStart: () -> Unit) = FocusScope(modifier = Modifier.fillMaxSize()) {
    val tv = Kliq.form.isTv
    if (tv) Row(Modifier.fillMaxSize().padding(horizontal = 72.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.widthIn(max = 440.dp), Arrangement.spacedBy(Space.l)) { Wordmark(height = 44.dp); WelcomeText(); KButton(tr("Get started"), onStart, primary = true) }
        KliqMark(300.dp)
    } else Column(Modifier.fillMaxSize().padding(Space.xl), Arrangement.SpaceBetween, Alignment.Start) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { KliqMark(176.dp) }
        Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(Space.l)) { Wordmark(height = 36.dp); WelcomeText(); KButton(tr("Get started"), onStart, Modifier.fillMaxWidth(), primary = true) }
    }
}
@Composable private fun WelcomeText() = Text(tr("Your channels and your TV guide on one screen. Bring a playlist from your provider and start watching."), style = Kliq.type.body.copy(fontSize = Kliq.type.heading.fontSize, lineHeight = Kliq.type.heading.lineHeight * 1.2f), color = Kliq.colors.muted)

@Composable
private fun GuideStep(app: AppModel, countries: Set<String>, onBack: () -> Unit, onDone: () -> Unit) {
    val epg = app.graph.epg; val inUse by epg.sources.collectAsState(emptyList()); var own by remember { mutableStateOf(false) }
    val suggested by produceState<List<RegistrySource>?>(null) { value = epg.suggested(countries) }
    var chosen by rememberSaveable { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(suggested) { if (chosen == null) suggested?.let { l -> chosen = l.filter { it.recommended }.map { it.id } } }
    val picked = chosen.orEmpty().toSet()
    PageScaffold(tr("Add a TV guide"), onBack, detail = tr("A guide shows what is on now and next. It is matched to your channels automatically."), actions = {
        StepButtons(if (picked.isNotEmpty()) tr("Use {0}", count(picked.size, "guide")) else if (inUse.isNotEmpty()) tr("Continue") else null, { app.launch { epg.chooseRegistrySources(picked) }; onDone() }, if (picked.isNotEmpty() || inUse.isEmpty()) tr("Skip for now") else null) { onDone() }
    }) {
        items(inUse, key = { "used:${it.id}" }) { s -> KRow(s.shown(), {}, detail = if (s.playlistId != null) tr("Comes with your playlist and is already on") else tr("Added by you"), icon = KIcons.Check) }
        val list = suggested ?: return@PageScaffold
        if (list.isNotEmpty()) { section(tr("Free guides for {0}", countrySummary(countries))); note(tr(GUIDE_NOTE)); guidePicker(list, picked) { chosen = it.toList() } }
        else note(if (countries.isEmpty()) tr("Go back and choose a country to see free guides for it.") else tr("No free guide is known for {0} yet. You can enter an address yourself.", countrySummary(countries)))
        section(tr("Your own guide"))
        if (inUse.none { it.playlistId == null }) item(key = "own") { KRow(tr("Enter a guide address"), { own = true }, icon = KIcons.Link, detail = tr("An XMLTV file, .xml or .gz")) }
    }
    if (own) AddGuideDialog(app) { own = false }
}

@Composable
private fun Done(channels: Int, guides: Int, onStart: () -> Unit) = FocusScope(modifier = Modifier.fillMaxSize()) {
    val tv = Kliq.form.isTv
    Column(Modifier.fillMaxSize().padding(if (tv) 72.dp else Space.xl), Arrangement.spacedBy(Space.l, Alignment.CenterVertically), Alignment.Start) {
        KliqMark(56.dp)
        Text(tr("You are all set"), Modifier.semantics { heading() }, style = Kliq.type.display, textAlign = TextAlign.Start)
        Text(
            listOfNotNull(if (channels > 0) tr("Ready to watch: {0}.", count(channels, "channel")) else tr("Add a playlist whenever you like, from Home or Settings."), if (guides > 0) tr("Your TV guide is loading in the background and appears as it arrives.") else null).joinToString(" "),
            Modifier.widthIn(max = 520.dp), style = Kliq.type.body, color = Kliq.colors.muted,
        )
        KButton(tr("Go to Home"), onStart, primary = true)
    }
}
