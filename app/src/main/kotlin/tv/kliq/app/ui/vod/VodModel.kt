package tv.kliq.app.ui.vod

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import tv.kliq.app.AppGraph
import tv.kliq.app.data.VodFilter
import tv.kliq.app.data.VodRepository
import tv.kliq.app.data.VodSort
import tv.kliq.app.data.db.VodCategoryEntity
import tv.kliq.app.data.db.VodEpisodeEntity
import tv.kliq.app.data.db.VodItemEntity
import tv.kliq.app.data.db.VodRow
import tv.kliq.app.data.net.FriendlyException
import tv.kliq.app.ui.util.tr
import tv.kliq.core.vod.VodKind

/** What is on the screen now: a movie, or one episode with its neighbours. */
class VodPlaying(val item: VodItemEntity, val episode: VodEpisodeEntity?, val previous: VodEpisodeEntity?, val next: VodEpisodeEntity?)

/** A long list of titles that holds only ids and the few pages of rows around what is on screen. */
class VodList(private val repo: VodRepository, private val scope: CoroutineScope, val kind: VodKind, val filter: VodFilter) {
    var sort by mutableStateOf(VodSort.NEWEST); private set
    /** Null until the first load. */
    var ids by mutableStateOf<LongArray?>(null); private set
    private val pages = mutableStateMapOf<Int, List<VodRow>>(); private val recent = ArrayDeque<Int>(); private val loading = HashSet<Int>(); private val stale = HashSet<Int>()
    private var generation = 0

    suspend fun reload() { val next = repo.ids(kind, filter, sort); val waiting = loading.toList(); generation++; loading.clear(); if (ids?.contentEquals(next) == true) { stale += pages.keys } else { pages.clear(); recent.clear(); stale.clear() }; ids = next; (stale + waiting).forEach(::load) }
    fun sortBy(new: VodSort) { if (new != sort) { sort = new; scope.launch { reload() } } }

    fun row(index: Int): VodRow? { val page = index / PAGE; val rows = pages[page]; if (rows == null) load(page); return rows?.getOrNull(index % PAGE) }

    private fun load(page: Int) {
        val all = ids ?: return; if (!loading.add(page)) return; val mine = generation
        scope.launch {
            val rows = repo.rows(all.copyOfRange((page * PAGE).coerceAtMost(all.size), minOf((page + 1) * PAGE, all.size)).asList())
            if (mine != generation) return@launch
            loading -= page; stale -= page; pages[page] = rows; recent.remove(page); recent.addLast(page)
            while (recent.size > 8) pages.remove(recent.removeFirst())
        }
    }
    private companion object { const val PAGE = 30 }
}

/** State shared by the Movies and Series screens and their player. */
@OptIn(FlowPreview::class)
class VodModel(private val graph: AppGraph, private val scope: CoroutineScope, private val stopLive: () -> Unit) {
    val repo get() = graph.vod
    var categories by mutableStateOf<Map<VodKind, List<VodCategoryEntity>>>(emptyMap()); private set
    /** Goes up when titles, favorites or places change, so screens know to look again. */
    var version by mutableLongStateOf(0); private set
    var playing by mutableStateOf<VodPlaying?>(null); private set
    var problem by mutableStateOf<String?>(null); private set
    private val shelves = mutableStateMapOf<String, List<VodRow>>()
    private val lists = object : LinkedHashMap<String, VodList>(8, 0.75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, VodList>) = size > 3 }
    private var opening: Job? = null

    fun start() {
        VodKind.entries.forEach { kind -> scope.launch { repo.categories(kind).collect { categories = categories + (kind to it) } } }
        scope.launch { repo.changes.debounce(150).collect { version++ } }
        graph.player.onPlace = { s, position, duration -> val next = playing?.takeIf { it.item.id == s.channelId && it.episode?.key.orEmpty() == s.key }?.next?.key; graph.scope.launch { repo.saveProgress(s.channelId, s.key, position, duration, next) } }
        graph.player.onDemandSkip = { if (it) next() else restart() }
    }

    /** Somebody is looking at an empty tab, so its titles go ahead of the TV guide. */
    fun hurry() { graph.scope.launch { graph.playlists.vodDue().forEach { graph.playlists.refreshVod(it.id, onlyIfDue = true) } } }

    /** The first titles of a row. The last answer shows at once while a new one loads. */
    fun shelf(kind: VodKind?, filter: VodFilter): List<VodRow>? = shelves["$kind:$filter"]
    suspend fun loadShelf(kind: VodKind?, filter: VodFilter) { shelves["$kind:$filter"] = repo.rows(repo.ids(kind, filter, most = SHELF).asList()) }
    fun list(kind: VodKind, filter: VodFilter): VodList = lists.getOrPut("$kind:$filter") { VodList(repo, scope, kind, filter) }

    /** Plays a title. Without an [episode] a series goes on where it was left, or begins. */
    fun play(id: Long, episode: String? = null, fromStart: Boolean = false) {
        opening?.cancel(); problem = null
        opening = scope.launch {
            val item = repo.item(id) ?: return@launch; val places = repo.progress(id); var chosen: VodEpisodeEntity? = null; var around: List<VodEpisodeEntity> = emptyList()
            stopLive()
            try {
                if (item.kind == VodKind.SERIES) {
                    around = repo.episodes(id).ifEmpty { repo.load(id); repo.episodes(id) }
                    val key = episode ?: places.values.maxByOrNull { it.watchedAt }?.let { p -> if (p.finished) around.getOrNull(around.indexOfFirst { it.key == p.episodeKey } + 1)?.key else p.episodeKey }
                    chosen = around.find { it.key == key } ?: around.firstOrNull() ?: run { playing = VodPlaying(item, null, null, null); problem = tr("The provider lists no episodes for this series."); return@launch }
                }
                val at = around.indexOf(chosen); playing = VodPlaying(item, chosen, around.getOrNull(at - 1), if (chosen == null) null else around.getOrNull(at + 1))
                val from = places[chosen?.key.orEmpty()]?.takeIf { !fromStart && !it.finished }?.positionMs ?: 0
                graph.player.play(repo.stream(id, chosen, (from - REWIND).coerceAtLeast(0)) ?: return@launch)
            } catch (e: FriendlyException) { playing = playing ?: VodPlaying(item, chosen, null, null); problem = tr(e.problem.message) }
        }
    }

    fun next() { playing?.let { p -> p.next?.let { play(p.item.id, it.key, fromStart = false) } } }
    private fun restart() { val p = playing ?: return; if (graph.player.positionMs > 10_000 || p.previous == null) graph.player.seekTo(0) else play(p.item.id, p.previous.key) }
    fun retry() { val p = playing ?: return; if (problem != null) play(p.item.id, p.episode?.key) else graph.player.retry() }
    fun stop() { opening?.cancel(); if (playing != null) graph.player.stop(); playing = null; problem = null }

    fun setFavorite(id: Long, favorite: Boolean) { scope.launch { repo.setFavorite(id, favorite) } }

    companion object { const val SHELF = 20; private const val REWIND = 3_000L }
}
