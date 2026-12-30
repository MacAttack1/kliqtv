package tv.kliq.core.entitlement

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

enum class Plan { MONTHLY, ANNUAL, LIFETIME }

/** A purchase as reported by the store, reduced to what decides access. */
data class StorePurchase(
    val productId: String,
    val plan: Plan,
    val purchased: Boolean,
    val pending: Boolean,
    val acknowledged: Boolean,
    val autoRenewing: Boolean,
    val suspended: Boolean = false,
    val signatureValid: Boolean,
)

/** The last answer from the store, kept so premium survives a short time offline. */
data class CachedEntitlement(val plan: Plan, val verifiedAt: Long)

sealed interface Entitlement {
    data object Free : Entitlement
    data class Premium(val plan: Plan, val renews: Boolean, val offline: Boolean = false) : Entitlement
    /** Paid for, but the payment has not cleared (cash or slow methods). Unlocks nothing yet. */
    data object Pending : Entitlement
    /** The renewal payment failed and the store has paused the subscription. */
    data class OnHold(val plan: Plan) : Entitlement

    val isPremium get() = this is Premium
}

/**
 * Decides access from what the store reports. The store stops returning a subscription once it
 * expires and keeps returning it through a grace period, so a fresh answer is always authoritative.
 * The cache only bridges time without a connection.
 */
object EntitlementResolver {
    const val OFFLINE_GRACE = 7 * 24 * 3_600_000L

    fun fromStore(purchases: List<StorePurchase>): Entitlement {
        val valid = purchases.filter { it.signatureValid }
        val active = valid.filter { it.purchased && !it.suspended }.maxByOrNull { it.plan.ordinal }
        if (active != null) return Entitlement.Premium(active.plan, active.autoRenewing)
        valid.firstOrNull { it.suspended }?.let { return Entitlement.OnHold(it.plan) }
        return if (valid.any { it.pending }) Entitlement.Pending else Entitlement.Free
    }

    fun offline(cached: CachedEntitlement?, now: Long): Entitlement {
        if (cached == null) return Entitlement.Free
        // A cache stamped in the future means the clock was moved, so it proves nothing.
        val age = now - cached.verifiedAt
        return if (age in 0..OFFLINE_GRACE) Entitlement.Premium(cached.plan, renews = false, offline = true) else Entitlement.Free
    }
}

object PurchaseSignature {
    /** Verifies Google Play's SHA1withRSA purchase signature. [publicKey] and [signature] are decoded bytes. */
    fun verify(publicKey: ByteArray, signedData: String, signature: ByteArray): Boolean = runCatching {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey))
        Signature.getInstance("SHA1withRSA").run { initVerify(key); update(signedData.toByteArray()); verify(signature) }
    }.getOrDefault(false)
}

/** What each tier may do. The single place where free and premium differ. */
data class Limits(val playlists: Int, val customGroups: Int, val advancedGuide: Boolean, val homeLayout: Boolean, val pictureInPicture: Boolean, val advancedPlayer: Boolean, val customAccent: Boolean) {
    companion object {
        val FREE = Limits(playlists = 1, customGroups = 1, advancedGuide = false, homeLayout = false, pictureInPicture = false, advancedPlayer = false, customAccent = false)
        val PREMIUM = Limits(Int.MAX_VALUE, Int.MAX_VALUE, advancedGuide = true, homeLayout = true, pictureInPicture = true, advancedPlayer = true, customAccent = true)
        fun of(entitlement: Entitlement) = if (entitlement.isPremium) PREMIUM else FREE
    }
}
