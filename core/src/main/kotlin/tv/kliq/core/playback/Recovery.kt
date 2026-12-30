package tv.kliq.core.playback

enum class Failure { NETWORK, TIMEOUT, BEHIND_LIVE, SERVER_BUSY, UNAUTHORIZED, NOT_FOUND, DECODER, UNSUPPORTED, UNKNOWN }

sealed interface Recovery {
    /** Try the same stream again after [delayMs]. */
    data class Retry(val delayMs: Long) : Recovery
    data object JumpToLive : Recovery
    /** Re-create the decoder, preferring software if the hardware one failed. */
    data object SwitchDecoder : Recovery
    /** Xtream servers offer each channel as MPEG-TS and HLS. When one fails, the other often works. */
    data object SwitchFormat : Recovery
    data class GiveUp(val failure: Failure) : Recovery
}

/** Chooses what to do after a playback error. Retries back off, and a permanent error is not retried. */
class RecoveryPolicy(private val maxRetries: Int = 6) {
    private var retries = 0
    private var switchedDecoder = false
    private var switchedFormat = false

    fun next(failure: Failure, hasAlternateFormat: Boolean): Recovery = when (failure) {
        Failure.BEHIND_LIVE -> Recovery.JumpToLive
        Failure.NETWORK, Failure.TIMEOUT, Failure.SERVER_BUSY, Failure.UNKNOWN -> when {
            retries == 2 && hasAlternateFormat && !switchedFormat -> { switchedFormat = true; Recovery.SwitchFormat }
            retries < maxRetries -> Recovery.Retry(minOf(15_000L, 1_000L shl retries++.coerceAtMost(4)))
            else -> Recovery.GiveUp(failure)
        }
        Failure.DECODER -> if (!switchedDecoder) { switchedDecoder = true; Recovery.SwitchDecoder } else Recovery.GiveUp(failure)
        Failure.NOT_FOUND, Failure.UNSUPPORTED -> if (hasAlternateFormat && !switchedFormat) { switchedFormat = true; Recovery.SwitchFormat } else Recovery.GiveUp(failure)
        Failure.UNAUTHORIZED -> Recovery.GiveUp(failure)
    }

    /** Called after playback has been healthy for a while, so tomorrow's hiccup gets a full set of retries. */
    fun onStable() { retries = 0; switchedFormat = false }
}
