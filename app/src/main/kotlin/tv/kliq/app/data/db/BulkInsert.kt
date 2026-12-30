package tv.kliq.app.data.db

/**
 * Inserts many rows per statement. Android spends more time starting a statement than SQLite spends
 * on a row, so this is several times faster than one insert per row on a TV. Call it inside a
 * transaction, and keep the columns in step with the entity. ImportTest checks that they are.
 */
class BulkInsert<T>(private val table: String, private val columns: List<String>, private val orIgnore: Boolean = false, private val values: (T) -> Array<Any?>) {
    fun run(db: KliqDatabase, rows: List<T>) {
        for (part in rows.chunked(MAX_VALUES / columns.size)) {
            val row = columns.joinToString(",", "(", ")") { "?" }
            val sql = buildString {
                append("INSERT ").append(if (orIgnore) "OR IGNORE " else "").append("INTO `").append(table).append("` (").append(columns.joinToString { "`$it`" }).append(") VALUES ")
                repeat(part.size) { if (it > 0) append(','); append(row) }
            }
            val args = arrayOfNulls<Any?>(part.size * columns.size)
            part.forEachIndexed { i, r -> values(r).copyInto(args, i * columns.size) }
            // The database keeps the compiled form of recent statements, so full parts reuse one.
            db.openHelper.writableDatabase.execSQL(sql, args)
        }
    }

    private companion object { /** Older Android versions accept at most 999 values in one statement. */ const val MAX_VALUES = 999 }
}

val ChannelInsert = BulkInsert<ChannelEntity>("channels", listOf("playlistId", "key", "name", "url", "providerId", "logo", "groupTitle", "number", "country", "category", "tvgId", "tvgName", "userAgent", "referrer", "radio", "position", "addedAt", "present")) { c ->
    arrayOf(c.playlistId, c.key, c.name, c.url, c.providerId, c.logo, c.groupTitle, c.number, c.country, c.category?.name, c.tvgId, c.tvgName, c.userAgent, c.referrer, if (c.radio) 1 else 0, c.position, c.addedAt, if (c.present) 1 else 0)
}

val ProgrammeInsert = BulkInsert<ProgrammeEntity>("programmes", listOf("epgChannelId", "start", "stop", "title", "subtitle", "description", "category", "episode", "artwork"), orIgnore = true) { p ->
    arrayOf(p.epgChannelId, p.start, p.stop, p.title, p.subtitle, p.description, p.category, p.episode, p.artwork)
}
