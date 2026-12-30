package tv.kliq.core.security

import java.net.URLDecoder

/**
 * Many M3U playlists repeat the account's user name and password in every stream address. Writing
 * those to the channel table would leave thousands of plain-text copies of a credential on disk.
 * [mask] swaps them for placeholders at import. [unmask] restores them only when a stream opens.
 */
class CredentialMask(private val username: String, private val password: String) {
    private val usable = username.length >= MIN && password.length >= MIN

    fun mask(url: String): String {
        if (!usable) return url
        return url.replaceSegment(password, PASSWORD).replaceSegment(username, USERNAME)
    }

    fun unmask(url: String): String = url.replace(USERNAME, username).replace(PASSWORD, password)

    // Only whole path segments or query values are replaced, so an account named "sports" cannot
    // corrupt a path such as /sportsnet/.
    private fun String.replaceSegment(value: String, placeholder: String): String {
        var out = this
        var from = 0
        while (true) {
            val at = out.indexOf(value, from)
            if (at < 0) return out
            val end = at + value.length
            val before = out.getOrNull(at - 1)
            val after = out.getOrNull(end)
            if (before in BEFORE && (after == null || after in AFTER)) {
                out = out.substring(0, at) + placeholder + out.substring(end)
                from = at + placeholder.length
            } else from = at + 1
        }
    }

    companion object {
        private const val MIN = 3
        private const val USERNAME = "{kliq-user}"
        private const val PASSWORD = "{kliq-pass}"
        private val BEFORE = charArrayOf('/', '=').toTypedArray()
        private val AFTER = charArrayOf('/', '&', '?', '#').toTypedArray()

        /** Finds an account in a playlist address such as `get.php?username=a&password=b`. */
        fun fromPlaylistUrl(url: String): CredentialMask? {
            val query = url.substringAfter('?', "").substringBefore('#')
            val values = query.split('&').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
            val user = values["username"].orEmpty()
            val pass = values["password"].orEmpty()
            return if (user.length >= MIN && pass.length >= MIN) CredentialMask(user, pass) else null
        }
    }
}

/** Removes anything that could identify an account from text bound for a log or an error message. */
object Redactor {
    private val url = Regex("([a-zA-Z][a-zA-Z0-9+.-]*)://([^\\s/?#\"']+)[^\\s\"']*")
    private val pair = Regex("(?i)\\b(username|password|user|pass|pwd|token|auth|key)=([^&\\s\"']+)")

    fun redact(text: String): String = text
        .replace(url) { "${it.groupValues[1]}://${it.groupValues[2].substringAfterLast('@')}/…" }
        .replace(pair) { "${it.groupValues[1]}=…" }
}

/** Checks and tidies addresses typed by people, often with a TV remote. */
object AddressInput {
    sealed interface Result {
        data class Valid(val url: String, val encrypted: Boolean) : Result
        data class Invalid(val reason: Reason) : Result
    }

    enum class Reason { EMPTY, UNSUPPORTED_SCHEME, NO_HOST, CONTAINS_SPACE }

    private val host = Regex("^(\\[[0-9a-fA-F:]+]|[\\p{L}0-9]([\\p{L}0-9._-]*[\\p{L}0-9])?)(:\\d{1,5})?$")

    fun normalize(raw: String): Result {
        val text = raw.trim().trim('"', '\'', '<', '>')
        if (text.isEmpty()) return Result.Invalid(Reason.EMPTY)
        if (text.any(Char::isWhitespace)) return Result.Invalid(Reason.CONTAINS_SPACE)
        val scheme = text.substringBefore("://", "").lowercase()
        if (scheme.isNotEmpty() && scheme != "http" && scheme != "https") return Result.Invalid(Reason.UNSUPPORTED_SCHEME)
        // Providers overwhelmingly serve plain HTTP on custom ports, so an address typed without a
        // scheme is taken as HTTP when it names a port and HTTPS otherwise.
        val rest = if (scheme.isEmpty()) text else text.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        if (!host.matches(hostPort) || (hostPort != "localhost" && !hostPort.contains('.') && !hostPort.startsWith('[') && !hostPort.startsWith("localhost:"))) {
            return Result.Invalid(Reason.NO_HOST)
        }
        val effective = scheme.ifEmpty { if (Regex(":\\d+$").containsMatchIn(hostPort) && !hostPort.endsWith(":443")) "http" else "https" }
        return Result.Valid("$effective://$rest", effective == "https")
    }

    /**
     * Addresses to try, best guess first. Without a scheme the first one is only a guess, so the
     * other follows it. An address typed with https:// is never tried without encryption.
     */
    fun candidates(raw: String): List<String> {
        val first = (normalize(raw) as? Result.Valid)?.url ?: return emptyList()
        if (raw.contains("://")) return listOf(first)
        val rest = first.substringAfter("://")
        return listOf(first, if (first.startsWith("https")) "http://$rest" else "https://$rest")
    }

    internal fun decode(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
