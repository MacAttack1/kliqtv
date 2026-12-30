package tv.kliq.app.billing

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.flow.emptyFlow
import tv.kliq.core.entitlement.StorePurchase

fun createStoreGateway(@Suppress("UNUSED_PARAMETER") context: Context): StoreGateway = DirectGateway

/** The direct download has no store, so it runs the free tier. Premium is sold through Google Play only. */
object DirectGateway : StoreGateway {
    override val available = false
    override suspend fun purchases(): List<StorePurchase> = emptyList()
    override suspend fun offers(): List<Offer> = emptyList()
    override fun buy(activity: Activity, offer: Offer) = Unit
    override val purchaseUpdates = emptyFlow<Unit>()
    override val events = emptyFlow<StoreEvent>()
}
