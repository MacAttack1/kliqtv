package tv.kliq.app.billing

import android.app.Activity
import android.content.Context
import android.util.Base64
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.acknowledgePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.kliq.app.BuildConfig
import tv.kliq.core.entitlement.Plan
import tv.kliq.core.entitlement.PurchaseSignature
import tv.kliq.core.entitlement.StorePurchase

fun createStoreGateway(context: Context): StoreGateway = PlayStoreGateway(context.applicationContext)

/**
 * Google Play Billing. Product ids must match the Play Console: one subscription, `kliq_premium`,
 * with base plans `monthly` and `annual`, and one one-time product, `kliq_premium_lifetime`.
 */
class PlayStoreGateway(context: Context) : StoreGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = Mutex()
    private var details: Map<String, ProductDetails> = emptyMap()

    override val available = true
    override val purchaseUpdates = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events = MutableSharedFlow<StoreEvent>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val client = BillingClient.newBuilder(context)
        .setListener { result, _ ->
            when (result.responseCode) {
                BillingResponseCode.OK, BillingResponseCode.ITEM_ALREADY_OWNED -> purchaseUpdates.tryEmit(Unit)
                BillingResponseCode.USER_CANCELED -> events.tryEmit(StoreEvent.Cancelled)
                else -> events.tryEmit(StoreEvent.Failed(explain(result)))
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().enablePrepaidPlans().build())
        .enableAutoServiceReconnection().build()

    private suspend fun connect(): Boolean = connection.withLock {
        if (client.isReady) return true
        suspendCancellableCoroutine { cont ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) { if (cont.isActive) cont.resume(result.responseCode == BillingResponseCode.OK) }
                override fun onBillingServiceDisconnected() { if (cont.isActive) cont.resume(false) }
            })
        }
    }

    override suspend fun purchases(): List<StorePurchase>? {
        if (!connect()) return null
        val subscriptions = client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.SUBS).includeSuspendedSubscriptions(true).build())
        val lifetime = client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build())
        if (subscriptions.billingResult.responseCode != BillingResponseCode.OK || lifetime.billingResult.responseCode != BillingResponseCode.OK) return null
        return (subscriptions.purchasesList + lifetime.purchasesList).mapNotNull(::read)
    }

    private fun read(purchase: Purchase): StorePurchase? {
        val product = purchase.products.firstOrNull { it == SUBSCRIPTION || it == LIFETIME } ?: return null
        val valid = verify(purchase)
        val bought = purchase.purchaseState == Purchase.PurchaseState.PURCHASED
        // Google refunds any purchase that is not acknowledged within three days.
        if (bought && valid && !purchase.isAcknowledged) scope.launch { client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()) }
        return StorePurchase(
            productId = product, plan = if (product == LIFETIME) Plan.LIFETIME else Plan.MONTHLY, purchased = bought, pending = purchase.purchaseState == Purchase.PurchaseState.PENDING,
            acknowledged = purchase.isAcknowledged, autoRenewing = purchase.isAutoRenewing, suspended = purchase.isSuspended, signatureValid = valid,
        )
    }

    private fun verify(purchase: Purchase): Boolean {
        if (BuildConfig.PLAY_LICENSE_KEY.isEmpty()) return BuildConfig.DEBUG // release builds refuse to build without it
        return runCatching { PurchaseSignature.verify(Base64.decode(BuildConfig.PLAY_LICENSE_KEY, Base64.DEFAULT), purchase.originalJson, Base64.decode(purchase.signature, Base64.DEFAULT)) }.getOrDefault(false)
    }

    override suspend fun offers(): List<Offer> {
        if (!connect()) return emptyList()
        val found = listOf(SUBSCRIPTION to ProductType.SUBS, LIFETIME to ProductType.INAPP).flatMap { (id, type) ->
            client.queryProductDetails(QueryProductDetailsParams.newBuilder().setProductList(listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(type).build())).build()).productDetailsList.orEmpty()
        }
        details = found.associateBy { it.productId }
        val plans = details[SUBSCRIPTION]?.subscriptionOfferDetails.orEmpty()
        return listOf("monthly" to Plan.MONTHLY, "annual" to Plan.ANNUAL).mapNotNull { (basePlan, plan) ->
            // Prefer an offer with a free trial, which Play only returns to people who are eligible.
            val offer = plans.filter { it.basePlanId == basePlan }.maxByOrNull { o -> o.pricingPhases.pricingPhaseList.count { it.priceAmountMicros == 0L } } ?: return@mapNotNull null
            val phases = offer.pricingPhases.pricingPhaseList
            Offer(plan, SUBSCRIPTION, phases.last().formattedPrice, offer.offerToken, phases.firstOrNull { it.priceAmountMicros == 0L }?.let { days(it.billingPeriod) } ?: 0)
        } + listOfNotNull(details[LIFETIME]?.oneTimePurchaseOfferDetails?.let { Offer(Plan.LIFETIME, LIFETIME, it.formattedPrice, it.offerToken) })
    }

    override fun buy(activity: Activity, offer: Offer) {
        val product = details[offer.productId] ?: run { events.tryEmit(StoreEvent.Failed("Google Play could not load this product. Try again.")); return }
        val params = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).apply { offer.token?.let(::setOfferToken) }.build()
        val result = client.launchBillingFlow(activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(params)).build())
        if (result.responseCode != BillingResponseCode.OK && result.responseCode != BillingResponseCode.USER_CANCELED) events.tryEmit(StoreEvent.Failed(explain(result)))
    }

    private fun days(period: String): Int = Regex("P(?:(\\d+)W)?(?:(\\d+)D)?(?:(\\d+)M)?").find(period)?.groupValues?.let { (_, w, d, m) -> (w.toIntOrNull() ?: 0) * 7 + (d.toIntOrNull() ?: 0) + (m.toIntOrNull() ?: 0) * 30 } ?: 0

    private fun explain(result: BillingResult) = when (result.responseCode) {
        BillingResponseCode.BILLING_UNAVAILABLE -> "Google Play purchases are not available on this device or account."
        BillingResponseCode.NETWORK_ERROR, BillingResponseCode.SERVICE_UNAVAILABLE, BillingResponseCode.SERVICE_DISCONNECTED -> "Google Play could not be reached. Check your connection and try again."
        else -> "The purchase could not be completed. You have not been charged."
    }

    private companion object { const val SUBSCRIPTION = "kliq_premium"; const val LIFETIME = "kliq_premium_lifetime" }
}
