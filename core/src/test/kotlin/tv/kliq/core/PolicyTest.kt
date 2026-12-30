package tv.kliq.core

import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.*
import org.junit.Test
import tv.kliq.core.entitlement.*
import tv.kliq.core.playback.*
import tv.kliq.core.search.SearchQuery

class PolicyTest {
    private fun p(plan: Plan, purchased: Boolean = true, pending: Boolean = false, suspended: Boolean = false, valid: Boolean = true) = StorePurchase("x", plan, purchased, pending, true, true, suspended, valid)

    @Test fun `store answers decide access`() {
        assertEquals(Entitlement.Free, EntitlementResolver.fromStore(emptyList()))
        assertEquals(Entitlement.Free, EntitlementResolver.fromStore(listOf(p(Plan.ANNUAL, valid = false))))
        assertEquals(Entitlement.Pending, EntitlementResolver.fromStore(listOf(p(Plan.MONTHLY, purchased = false, pending = true))))
        assertEquals(Entitlement.OnHold(Plan.MONTHLY), EntitlementResolver.fromStore(listOf(p(Plan.MONTHLY, suspended = true))))
        assertEquals(Plan.LIFETIME, (EntitlementResolver.fromStore(listOf(p(Plan.MONTHLY), p(Plan.LIFETIME))) as Entitlement.Premium).plan)
    }

    @Test fun `offline access is limited and ignores a changed clock`() {
        val c = CachedEntitlement(Plan.ANNUAL, 1_000_000_000L)
        assertTrue(EntitlementResolver.offline(c, c.verifiedAt + EntitlementResolver.OFFLINE_GRACE).isPremium)
        assertFalse(EntitlementResolver.offline(c, c.verifiedAt + EntitlementResolver.OFFLINE_GRACE + 1).isPremium)
        assertFalse(EntitlementResolver.offline(c, c.verifiedAt - 1).isPremium); assertFalse(EntitlementResolver.offline(null, 5).isPremium)
    }

    @Test fun `verifies purchase signatures`() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val sig = Signature.getInstance("SHA1withRSA").run { initSign(keys.private); update("data".toByteArray()); sign() }
        assertTrue(PurchaseSignature.verify(keys.public.encoded, "data", sig)); assertFalse(PurchaseSignature.verify(keys.public.encoded, "datb", sig)); assertFalse(PurchaseSignature.verify(ByteArray(3), "data", sig))
    }

    @Test fun `free tier keeps playback useful`() { assertEquals(1, Limits.of(Entitlement.Free).playlists); assertEquals(Limits.PREMIUM, Limits.of(Entitlement.Premium(Plan.MONTHLY, true))) }

    @Test fun `playback recovery backs off, switches and stops`() {
        val r = RecoveryPolicy()
        val steps = List(8) { r.next(Failure.NETWORK, true) }
        assertEquals(listOf(Recovery.Retry(1000), Recovery.Retry(2000), Recovery.SwitchFormat, Recovery.Retry(4000), Recovery.Retry(8000), Recovery.Retry(15000), Recovery.Retry(15000), Recovery.GiveUp(Failure.NETWORK)), steps)
        r.onStable(); assertEquals(Recovery.Retry(1000), r.next(Failure.TIMEOUT, false))
        assertEquals(Recovery.JumpToLive, r.next(Failure.BEHIND_LIVE, false)); assertEquals(Recovery.SwitchDecoder, r.next(Failure.DECODER, false)); assertEquals(Recovery.GiveUp(Failure.DECODER), r.next(Failure.DECODER, false)); assertEquals(Recovery.GiveUp(Failure.UNAUTHORIZED), r.next(Failure.UNAUTHORIZED, true))
    }

    @Test fun `search text cannot break the query`() {
        assertEquals("bbc* one*", SearchQuery.toFts("  BBC-One\"* ".lowercase())); assertNull(SearchQuery.toFts("\"*")); assertNull(SearchQuery.toFts("a")); assertEquals("5*", SearchQuery.toFts("5"))
    }
}
