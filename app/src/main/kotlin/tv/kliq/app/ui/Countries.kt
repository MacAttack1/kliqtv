package tv.kliq.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import tv.kliq.app.data.Settings
import tv.kliq.app.ui.components.KButton
import tv.kliq.app.ui.components.KCheckMark
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KTextField
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.app.work.RefreshWorker
import tv.kliq.core.country.Countries
import tv.kliq.core.country.Country

const val COUNTRY_NOTE = "Countries decide which TV guides KLIQ TV looks for. They do not add channels, and they never remove any from your playlists."

/** Searchable, multiple-choice country list, shared by setup and settings. */
fun LazyListScope.countryPicker(query: String, onQuery: (String) -> Unit, selected: Set<String>, onChange: (Set<String>) -> Unit) {
    item(key = "search") { KTextField(query, onQuery, "", Modifier.padding(horizontal = Space.s), hint = "Search countries", leading = KIcons.Search, imeAction = ImeAction.Done) }
    val found = Countries.search(query)
    item(key = "bulk") {
        Row(Modifier.padding(Space.s, Space.m), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
            val codes = found.map { it.code }.toSet()
            KButton("Select all", { onChange(selected + codes) }, enabled = !selected.containsAll(codes)); KButton("Clear", { onChange(if (query.isBlank()) emptySet() else selected - codes) }, enabled = selected.any(codes::contains))
        }
    }
    if (found.isEmpty()) { note("No country matches \"$query\"."); return }
    if (query.isBlank()) {
        items(Countries.popular.mapNotNull { Countries[it] }, key = { "popular:${it.code}" }) { CountryRow(it, it.code in selected) { on -> onChange(if (on) selected + it.code else selected - it.code) } }
        section("All countries")
    }
    items(found, key = { it.code }) { CountryRow(it, it.code in selected) { on -> onChange(if (on) selected + it.code else selected - it.code) } }
}

@Composable
private fun CountryRow(country: Country, checked: Boolean, onChange: (Boolean) -> Unit) =
    KRow("${country.flag}   ${country.name}", { onChange(!checked) }, Modifier.semantics { role = Role.Checkbox; stateDescription = if (checked) "Selected" else "Not selected" }) { KCheckMark(checked) }

fun countrySummary(codes: Set<String>): String = when {
    codes.isEmpty() -> "None chosen"
    codes.size <= 2 -> codes.mapNotNull { Countries[it]?.name }.sorted().joinToString(" and ")
    else -> "${codes.size} countries"
}

@Composable
fun CountriesPage(app: AppModel, settings: Settings) {
    var query by rememberSaveable { mutableStateOf("") }
    val initial = remember { settings.countries }; var chosen by rememberSaveable { mutableStateOf(settings.countries.toList()) }
    fun leave() {
        val new = chosen.toSet()
        if (new != initial) app.launch { app.graph.settings.update { it.copy(countries = new) }; app.graph.epg.onCountriesChanged(initial, new); RefreshWorker.runNow(app.getApplication()) }
        app.pop()
    }
    androidx.activity.compose.BackHandler(onBack = ::leave)
    PageScaffold("Countries", ::leave, detail = COUNTRY_NOTE, aside = { Text(countrySummary(chosen.toSet()), Modifier.padding(bottom = 8.dp), style = Kliq.type.item) }) { countryPicker(query, { query = it }, chosen.toSet()) { chosen = it.toList() } }
}
