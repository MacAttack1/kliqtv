package tv.kliq.app.ui

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tv.kliq.app.billing.Offer
import tv.kliq.app.billing.StoreEvent
import tv.kliq.app.ui.components.InlineError
import tv.kliq.app.ui.components.KIcons
import tv.kliq.app.ui.components.KRow
import tv.kliq.app.ui.components.KSurface
import tv.kliq.app.ui.components.Loading
import tv.kliq.app.ui.components.PageScaffold
import tv.kliq.app.ui.components.mutedColor
import tv.kliq.app.ui.components.note
import tv.kliq.app.ui.components.section
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Space
import tv.kliq.core.entitlement.Entitlement
import tv.kliq.core.entitlement.Plan

private val benefits = listOf(
    "Every playlist you have" to "Free includes one", "Your own channel groups" to "Free includes one", "Your own home screen" to "Choose the rows and their order",
    "More guide control" to "Several guide addresses, update times and a preferred guide", "Picture in picture" to "Keep watching over other apps on phones and tablets", "Buffering and accent colors" to "Tune KLIQ TV to your connection and taste",
)

fun planName(p: Plan) = when (p) { Plan.MONTHLY -> "Monthly"; Plan.ANNUAL -> "Yearly"; Plan.LIFETIME -> "Lifetime" }
fun planPrice(o: Offer) = when (o.plan) { Plan.MONTHLY -> "${o.price} a month"; Plan.ANNUAL -> "${o.price} a year"; Plan.LIFETIME -> "${o.price} once" }
fun planTerms(o: Offer) = when (o.plan) {
    Plan.LIFETIME -> "One payment, no renewal"
    else -> (if (o.trialDays > 0) "Free for ${o.trialDays} days, then ${planPrice(o)}. " else "") + "Renews until you cancel"
}

@Composable
fun PremiumPage(app: AppModel, activity: Activity?) {
    val e = app.graph.entitlements; val status by e.entitlement.collectAsState(); val scope = rememberCoroutineScope()
    var offers by remember { mutableStateOf<List<Offer>?>(null) }; var message by remember { mutableStateOf<String?>(null) }; var restoring by remember { mutableStateOf(false) }; var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) { offers = null; offers = e.offers() }
    LaunchedEffect(Unit) { e.events.collect { if (it is StoreEvent.Failed) message = it.message } }
    val premium = status as? Entitlement.Premium
    PageScaffold("KLIQ TV Premium", app::pop, detail = if (premium != null) "Thank you. Everything below is unlocked." else "Watching, favorites, the guide and playback stay free. Premium adds room and control.", spacing = 4.dp) {
        when {
            premium != null -> {
                item(key = "status") { KRow(if (premium.plan == Plan.LIFETIME) "Lifetime access" else "Subscription active", {}, icon = KIcons.Check, detail = when { premium.offline -> "Google Play cannot be reached, so this is your last confirmed status"; premium.plan == Plan.LIFETIME -> "Yours to keep"; premium.renews -> "Renews automatically"; else -> "Cancelled. It stays active until the paid time ends." }) }
                if (premium.plan != Plan.LIFETIME) item(key = "manage") { ManageRow() }
            }
            !e.storeAvailable -> note("Premium is sold through the Google Play version of KLIQ TV. This version was downloaded directly and includes everything in the free version.")
            else -> {
                if (status is Entitlement.OnHold) { item(key = "hold") { InlineError("Your last payment did not go through, so Premium is paused. Update your payment method in Google Play to get it back.", Modifier.fillMaxWidth()) }; item(key = "manage") { ManageRow() } }
                if (status == Entitlement.Pending) note("Your payment is being processed. Premium unlocks as soon as Google Play confirms it.")
                message?.let { item(key = "message") { InlineError(it, Modifier.fillMaxWidth()) } }
                val list = offers
                when {
                    list == null -> item(key = "loading") { Loading(Modifier.fillMaxWidth().padding(Space.xl), "Getting prices from Google Play") }
                    list.isEmpty() -> item(key = "none") { KRow("Prices could not be loaded", { attempt++ }, icon = KIcons.Refresh, detail = "Check your connection and that you are signed in to Google Play, then try again") }
                    else -> items(list, key = { it.plan }) { o -> OfferRow(o) { message = null; activity?.let { e.buy(it, o) } } }
                }
            }
        }
        if (e.storeAvailable) item(key = "restore") { KRow(if (restoring) "Checking your purchases" else "Restore purchases", { scope.launch { restoring = true; val reached = e.sync(); restoring = false; message = if (!reached) "Google Play could not be reached. Check your connection and try again." else if (!e.entitlement.value.isPremium) "No purchase was found for this Google account." else null } }, icon = KIcons.Refresh) }
        section("What Premium adds")
        items(benefits, key = { it.first }) { (title, detail) -> Benefit(title, detail) }
        section("Always free")
        terms("Live TV with the full guide, one playlist (M3U or Xtream), automatic guides for your countries, channel matching, favorites, search, audio and subtitle choices, and dark and light themes.")
        if (e.storeAvailable) {
            terms("Payment is taken by Google Play. Subscriptions renew at the price shown unless you cancel at least 24 hours before the period ends. Cancel any time in Google Play under Payments and subscriptions. If a free trial is offered, you are charged when it ends unless you cancel first.")
            terms("Premium unlocks features of this app. It does not include any channels or TV subscription.")
            item(key = "terms") { KRow("Terms of service", { app.push(Page.Document("Terms of service", "legal/terms.txt")) }) }
            item(key = "privacy") { KRow("Privacy policy", { app.push(Page.Document("Privacy policy", "legal/privacy.txt")) }) }
        }
    }
}

@Composable
private fun ManageRow() { val context = androidx.compose.ui.platform.LocalContext.current; KRow("Manage in Google Play", { openLink(context, "https://play.google.com/store/account/subscriptions?sku=kliq_premium&package=${context.packageName}") }, icon = KIcons.Premium) }

@Composable
private fun OfferRow(o: Offer, onClick: () -> Unit) = KSurface(onClick, Modifier.fillMaxWidth(), memo = o.plan.name, color = Kliq.colors.raised) {
    Row(Modifier.padding(Space.l, 14.dp), Arrangement.spacedBy(Space.l), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Text(planName(o.plan), style = Kliq.type.heading); Text(planTerms(o), style = Kliq.type.small, color = mutedColor) }
        Text(planPrice(o), style = Kliq.type.heading)
    }
}

/** On TV each line takes focus, because a remote can only scroll by moving to the next thing. */
@Composable
private fun Benefit(title: String, detail: String) {
    if (Kliq.form.isTv) { KRow(title, {}, icon = KIcons.Check, detail = detail); return }
    Row(Modifier.padding(Space.l, Space.s), Arrangement.spacedBy(Space.l)) {
        Icon(KIcons.Check, null, Modifier.size(20.dp), tint = Kliq.colors.accentText)
        Column { Text(title, style = Kliq.type.item); Text(detail, style = Kliq.type.small, color = Kliq.colors.muted) }
    }
}

private fun LazyListScope.terms(text: String) = item(key = text) {
    if (Kliq.form.isTv) KSurface({}, Modifier.fillMaxWidth(), memo = text) { Text(text, Modifier.padding(Space.l, Space.s), style = Kliq.type.small, color = mutedColor) }
    else Text(text, Modifier.padding(Space.l, Space.s), style = Kliq.type.small, color = Kliq.colors.muted)
}
