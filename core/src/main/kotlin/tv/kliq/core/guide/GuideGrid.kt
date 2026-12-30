package tv.kliq.core.guide

/**
 * Time axis of the programme guide. Pure arithmetic, shared by TV and touch layouts, so scrolling
 * needs no measuring pass over programmes.
 */
data class GuideAxis(val start: Long, val end: Long) {
    init { require(end > start) }

    fun fraction(time: Long): Float = ((time - start).toDouble() / (end - start)).toFloat()
    fun contains(time: Long) = time in start until end

    companion object {
        const val SLOT = 30 * 60_000L

        /** Begins on the half hour before [now], so the programme on air is at the left edge. */
        fun around(now: Long, hours: Int = 24, offset: Long = 0L): GuideAxis {
            val start = floorSlot(now + offset)
            return GuideAxis(start, start + hours * 3_600_000L)
        }

        fun floorSlot(time: Long) = Math.floorDiv(time, SLOT) * SLOT
    }
}

/** A stretch of the timeline for one channel. [programme] is null where the guide has a gap. */
data class GuideCell<T>(val start: Long, val end: Long, val programme: T?)

object GuideRow {
    /**
     * Turns stored programmes into contiguous cells covering the axis. Gaps become empty cells so
     * D-pad focus always has somewhere to land. Overlaps, common in community feeds, are trimmed.
     */
    fun <T> cells(items: List<T>, axis: GuideAxis, start: (T) -> Long, end: (T) -> Long): List<GuideCell<T>> {
        val out = ArrayList<GuideCell<T>>(items.size + 2)
        var cursor = axis.start
        for (item in items) {
            val from = maxOf(start(item), cursor)
            val to = minOf(end(item), axis.end)
            if (to <= from) continue
            if (from > cursor) out += GuideCell(cursor, from, null)
            out += GuideCell(from, to, item)
            cursor = to
        }
        if (cursor < axis.end) out += GuideCell(cursor, axis.end, null)
        return out
    }

    /** Where focus goes when moving to another row: the cell on air at the same moment. */
    fun <T> indexAt(cells: List<GuideCell<T>>, time: Long): Int {
        if (cells.isEmpty()) return -1
        var low = 0; var high = cells.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            when { time < cells[mid].start -> high = mid - 1; time >= cells[mid].end -> low = mid + 1; else -> return mid }
        }
        return low.coerceIn(0, cells.lastIndex)
    }
}

fun progress(start: Long, end: Long, now: Long): Float =
    if (end <= start) 0f else ((now - start).toDouble() / (end - start)).toFloat().coerceIn(0f, 1f)
