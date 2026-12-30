package tv.kliq.core.playlist

/**
 * Gives every imported channel a key that survives a playlist refresh, so favorites, custom names,
 * ordering, hidden state and guide mappings stay attached to it.
 *
 * Stream addresses are a poor key because providers rotate tokens and hosts. The key is built from
 * the provider's own id when there is one, then the guide id and name, then the name alone. Repeats
 * within a playlist (backup feeds, for instance) are numbered in playlist order.
 */
class ChannelIdentity {
    private val seen = HashMap<String, Int>()

    fun keyFor(providerId: String?, tvgId: String?, name: String): String {
        val normalizedName = name.trim().lowercase().let { n -> if (n.indices.any { i -> n[i].isWhitespace() && (n[i] != ' ' || n[i + 1].isWhitespace()) }) n.replace(whitespace, " ") else n }
        val base = when {
            !providerId.isNullOrBlank() -> "p:$providerId"
            !tvgId.isNullOrBlank() -> "t:${tvgId.trim().lowercase()}|$normalizedName"
            else -> "n:$normalizedName"
        }
        val occurrence = (seen[base] ?: 0) + 1
        seen[base] = occurrence
        return if (occurrence == 1) base else "$base#$occurrence"
    }

    private companion object { val whitespace = Regex("\\s+") }
}
