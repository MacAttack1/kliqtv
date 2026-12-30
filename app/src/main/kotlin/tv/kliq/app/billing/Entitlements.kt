package tv.kliq.app.billing

import android.app.Activity
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tv.kliq.core.entitlement.CachedEntitlement
import tv.kliq.core.entitlement.Entitlement
import tv.kliq.core.entitlement.EntitlementResolver
import tv.kliq.core.entitlement.Limits
import tv.kliq.core.entitlement.Plan
import tv.kliq.core.entitlement.StorePurchase

/** A product on sale. Prices come from the store, already formatted for the person's country. */
data class Offer(val plan: Plan, val productId: String, val price: String, val token: String?, val trialDays: Int = 0)

sealed interface StoreEvent {
    data object Cancelled : StoreEvent
    data class Failed(val message: String) : StoreEvent
}

/** The store behind this build. Google Play in one flavor, none in the direct download. */
interface StoreGateway {
    val available: Boolean
    /** Null means the store could not be reached, which is different from owning nothing. */
    suspend fun purchases(): List<StorePurchase>?
    suspend fun offers(): List<Offer>
    fun buy(activity: Activity, offer: Offer)
    val purchaseUpdates: Flow<Unit>
    val events: Flow<StoreEvent>
}

private val Context.entitlementStore by preferencesDataStore("entitlement")

/**
 * The single answer to "is this premium?". The store decides. The saved copy is only a bridge for
 * time offline, expires after a week, and is overwritten whenever the store can be reached.
 */
class Entitlements(private val store: StoreGateway, private val cache: DataStore<Preferences>, private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis) {
    constructor(store: StoreGateway, context: Context, scope: CoroutineScope) : this(store, context.applicationContext.entitlementStore, scope)

    private val current = MutableStateFlow<Entitlement>(Entitlement.Free)
    val entitlement: StateFlow<Entitlement> = current.asStateFlow()
    val limits: Limits get() = Limits.of(current.value)
    val storeAvailable get() = store.available
    val events get() = store.events

    fun start() {
        scope.launch { current.value = EntitlementResolver.offline(read(), clock()); sync() }
        scope.launch { store.purchaseUpdates.collect { sync() } }
    }

    /** Asks the store again. Returns false if it could not be reached. */
    suspend fun sync(): Boolean {
        val purchases = store.purchases()
        if (purchases == null) { current.value = EntitlementResolver.offline(read(), clock()); return false }
        val answer = EntitlementResolver.fromStore(purchases)
        cache.edit { p -> if (answer is Entitlement.Premium) { p[PLAN] = answer.plan.name; p[AT] = clock() } else { p.remove(PLAN); p.remove(AT) } }
        current.value = answer
        return true
    }

    suspend fun offers() = store.offers()
    fun buy(activity: Activity, offer: Offer) = store.buy(activity, offer)

    private suspend fun read(): CachedEntitlement? {
        val p = cache.data.first()
        val plan = p[PLAN]?.let { n -> Plan.entries.find { it.name == n } } ?: return null
        return CachedEntitlement(plan, p[AT] ?: return null)
    }

    private companion object { val PLAN = stringPreferencesKey("plan"); val AT = longPreferencesKey("verified_at") }
}
