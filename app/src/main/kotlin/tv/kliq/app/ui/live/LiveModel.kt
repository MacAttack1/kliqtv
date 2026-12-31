package tv.kliq.app.ui.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import tv.kliq.app.AppGraph
import tv.kliq.app.data.ChannelFilter
import tv.kliq.app.data.LiveLayout
import tv.kliq.app.data.NowNext
import tv.kliq.app.data.Settings
import tv.kliq.app.data.db.CategoryCount
import tv.kliq.app.data.db.ChannelRow
import tv.kliq.app.data.db.CountryCount
import tv.kliq.app.data.db.CustomGroupEntity
import tv.kliq.app.data.db.GroupCount
import tv.kliq.app.data.db.ProgrammeRow
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.ui.util.tr
import tv.kliq.core.guide.GuideAxis
import tv.kliq.core.guide.GuideCell
import tv.kliq.core.guide.GuideRow

class LiveRow(val channel: ChannelRow, val programmes: List<ProgrammeRow>) {
    fun nowNext(at: Long): NowNext {
        val now = programmes.firstOrNull { at in it.start until it.stop }
        return NowNext(now, programmes.firstOrNull { it.start > at && it !== now })
    }
}

/** Everything a person can narrow Live TV down to, with empty choices already removed. */
data class FilterChoices(
    val hasFavorites: Boolean = false, val hasRecent: Boolean = false, val custom: List<CustomGroupEntity> = emptyList(), val categories: List<CategoryCount> = emptyList(),
    val countries: List<CountryCount> = emptyList(), val groups: List<GroupCount> = emptyList(),
)

/**
 * State of the single Live TV destination. The list, the guide and the player are views of this one
 * object, so switching between them keeps the channel, the place in the list and the picture.
 *
 * Holds the full channel order as ids and only a few pages of rows around what is on screen.
 */
@OptIn(FlowPreview::class)
class LiveModel(private val graph: AppGraph, private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis) {
    var filter by mutableStateOf<ChannelFilter>(ChannelFilter.All); private set
    var ids by mutableStateOf(LongArray(0)); private set
    var ready by mutableStateOf(false); private set
    var layout by mutableStateOf(LiveLayout.LIST); private set
    var choices by mutableStateOf(FilterChoices()); private set

    /** Place in the list. Lives here so it survives full screen, view switches and tab changes. */
    var cursor by mutableIntStateOf(0)
    var now by mutableLongStateOf(clock()); private set
    var axis by mutableStateOf(GuideAxis.around(clock())); private set
    /** Left edge of the visible guide. */
    var guideStart by mutableLongStateOf(axis.start)
    /** The moment the guide cursor points at. */
    var guideTime by mutableLongStateOf(clock())

    var playing by mutableStateOf<ChannelRow?>(null); private set
    var playingGuide by mutableStateOf(NowNext(null, null)); private set
    var fullscreen by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null); private set
    /** Digits typed on a remote so far. */
    var typedNumber by mutableStateOf(""); private set
    var previousChannel: Long? = null; private set

    private val pages = mutableStateMapOf<Int, List<LiveRow>>()
    private val loading = HashSet<Int>()
    private val recentPages = ArrayDeque<Int>()
    private var generation = 0
    private var tuning: Job? = null
    private var typing: Job? = null
    private var settings = Settings()

    fun start(initial: Settings) {
        settings = initial
        layout = initial.liveLayout
        filter = ChannelFilter.parse(initial.lastFilter)
        scope.launch { reloadIds(keepPlace = false); initial.lastChannel?.let { id -> ids.indexOf(id).takeIf { it >= 0 }?.let { cursor = it } }; ready = true }
        // Imports write in hundreds of small batches. Waiting for a pause avoids reloading for each.
        scope.launch { graph.channels.changes.drop(1).debounce(400).collect { reloadIds(keepPlace = true) } }
        scope.launch { graph.epg.sources.drop(1).debounce(400).collect { invalidate() } }
        scope.launch {
            val c = graph.channels
            combine(combine(c.favoriteCount, c.historyCount, c.customGroups, ::Triple), c.categories, c.countries, c.groups) { (favorites, history, custom), categories, countries, groups ->
                FilterChoices(favorites > 0, history > 0, custom, categories, countries, groups)
            }.debounce(200).collect { choices = it }
        }
        scope.launch { while (true) { delay(60_000 - clock() % 60_000); tick() } }
        graph.player.onSkip = { zap(if (it) 1 else -1) }
    }

    fun onSettings(new: Settings) { settings = new; if (new.guideHours * 3_600_000L != axis.end - axis.start) resetAxis() }

    private suspend fun tick() {
        val previous = now
        now = clock()
        // Roll the timeline forward on the half hour, unless someone is reading further ahead.
        if (GuideAxis.floorSlot(now) != axis.start) { val following = guideStart == axis.start; val onNow = guideTime in previous - 60_000..previous + 60_000; resetAxis(); if (following) guideStart = axis.start; if (onNow || guideTime < axis.start) guideTime = now; if (guideStart < axis.start) guideStart = axis.start; invalidate() }
        refreshPlayingGuide()
    }

    private fun resetAxis() { axis = GuideAxis.around(clock(), settings.guideHours); invalidate() }

    // List

    /** The row at [index], or null while its page loads. */
    fun row(index: Int): LiveRow? {
        if (index !in ids.indices) return null
        val page = index / PAGE
        val rows = pages[page]
        if (rows == null || page in stale) load(page)
        return rows?.getOrNull(index % PAGE)
    }

    private val stale = HashSet<Int>()

    private fun load(page: Int) {
        if (!loading.add(page)) return
        val mine = generation
        scope.launch {
            try {
                val from = page * PAGE
                val slice = ids.copyOfRange(from.coerceAtMost(ids.size), minOf(from + PAGE, ids.size)).asList()
                val rows = graph.channels.rows(slice)
                val guide = graph.channels.programmes(rows.mapNotNull { it.epgChannelId }, axis.start, axis.end)
                if (mine != generation) return@launch
                pages[page] = rows.map { LiveRow(it, it.epgChannelId?.let(guide::get).orEmpty()) }
                stale -= page
                recentPages.remove(page); recentPages.addLast(page)
                while (recentPages.size > MAX_PAGES) pages.remove(recentPages.removeFirst())
            } finally { if (mine == generation) loading -= page }
        }
    }

    /** Marks pages for reload but keeps showing them, so the list never flashes empty. */
    private fun invalidate() {
        // Pages still on their way are asked for again too. Their first answer is thrown away, and no row would ask twice.
        val wanted = pages.keys + loading
        generation++; loading.clear(); stale += pages.keys; wanted.forEach(::load)
    }

    private suspend fun reloadIds(keepPlace: Boolean) {
        val anchor = if (keepPlace) ids.getOrNull(cursor) else null
        var next = graph.channels.ids(filter)
        if (next.isEmpty() && filter != ChannelFilter.All && keepPlace.not()) { filter = ChannelFilter.All; next = graph.channels.ids(filter) }
        if (!next.contentEquals(ids)) {
            ids = next
            cursor = (anchor?.let { id -> next.indexOf(id).takeIf { it >= 0 } } ?: cursor).coerceIn(0, maxOf(0, next.lastIndex))
            pages.keys.filter { it * PAGE >= next.size }.forEach { pages.remove(it); recentPages.remove(it) }
        }
        invalidate()
        playing?.let { p -> playing = graph.channels.row(p.id); if (playing == null) stop() else refreshPlayingGuide() }
    }

    fun choose(new: ChannelFilter) {
        if (new == filter) return
        filter = new
        scope.launch {
            val next = graph.channels.ids(new)
            if (filter != new) return@launch
            // One step, with no suspension inside, so a row can never be drawn from the previous list.
            generation++; loading.clear(); stale.clear(); pages.clear(); recentPages.clear()
            ids = next
            cursor = playing?.let { p -> ids.indexOf(p.id).takeIf { it >= 0 } } ?: 0
            graph.settings.update { it.copy(lastFilter = new.key) }
        }
    }

    fun switchLayout(new: LiveLayout) { layout = new; if (new == LiveLayout.GUIDE) jumpToNow(); scope.launch { graph.settings.update { it.copy(liveLayout = new) } } }

    // Guide

    fun cells(row: LiveRow): List<GuideCell<ProgrammeRow>> = GuideRow.cells(row.programmes, axis, { it.start }, { it.stop })
    fun jumpToNow() { now = clock(); guideStart = GuideAxis.floorSlot(now).coerceAtLeast(axis.start); guideTime = now }
    val atNow get() = guideStart <= now && guideTime - now < 60_000 && now - guideTime < 3_600_000

    // Playback

    /** Starts a channel. Repeated calls while zapping only open the last one. */
    fun tune(id: Long, immediate: Boolean = true) {
        problem = null
        if (playing?.id != id) previousChannel = playing?.id ?: previousChannel
        ids.indexOf(id).takeIf { it >= 0 }?.let { cursor = it }
        tuning?.cancel()
        tuning = scope.launch {
            graph.channels.row(id)?.let { playing = it }
            refreshPlayingGuide()
            if (!immediate) delay(ZAP_DELAY)
            try {
                val stream = graph.playlists.stream(id) ?: return@launch
                val prefs = graph.channels.prefs(id)
                graph.player.play(stream, prefs.audioLanguage, prefs.subtitleLanguage)
                graph.channels.recordWatch(id, 0)
                graph.settings.update { it.copy(lastChannel = id) }
            } catch (e: FriendlyException) { problem = tr(e.problem.message) }
        }
    }

    fun tuneIndex(index: Int) { ids.getOrNull(index)?.let { tune(it) } }

    fun zap(step: Int) {
        if (ids.isEmpty()) return
        val from = playing?.let { ids.indexOf(it.id) }?.takeIf { it >= 0 } ?: cursor
        tune(ids[Math.floorMod(from + step, ids.size)], immediate = false)
    }

    fun recall() { previousChannel?.let { tune(it) } }

    fun stop() { tuning?.cancel(); if (playing != null) graph.player.stop(); playing = null; fullscreen = false; playingGuide = NowNext(null, null) }

    fun digit(value: Int) {
        typedNumber = (typedNumber + value).takeLast(5)
        typing?.cancel()
        typing = scope.launch {
            delay(1_400)
            val number = typedNumber.toIntOrNull(); typedNumber = ""
            val id = number?.let { graph.channels.byNumber(it) } ?: number?.let { ids.getOrNull(it - 1) }
            if (id != null) tune(id)
        }
    }

    fun toggleFavorite(id: Long, favorite: Boolean) { scope.launch { graph.channels.setFavorite(id, favorite) } }

    private suspend fun refreshPlayingGuide() { playingGuide = playing?.epgChannelId?.let { graph.channels.nowNext(listOf(it), clock())[it] } ?: NowNext(null, null) }

    companion object { const val PAGE = 30; private const val MAX_PAGES = 8; private const val ZAP_DELAY = 300L }
}
