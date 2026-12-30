package tv.kliq.core

import org.junit.Assert.*
import org.junit.Test
import tv.kliq.core.playback.*
import tv.kliq.core.search.SearchQuery

class PolicyTest {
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
