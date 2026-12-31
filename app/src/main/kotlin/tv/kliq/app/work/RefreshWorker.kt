package tv.kliq.app.work

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import tv.kliq.app.KliqApplication
import tv.kliq.app.data.db.PlaylistType

/** Refreshes whatever is due. One source failing does not stop the others. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as KliqApplication).graph
        if (applicationContext.getSystemService(ConnectivityManager::class.java).activeNetwork == null) return Result.retry()
        val force = inputData.getBoolean(FORCE, false)
        guarded { graph.registry.update() }
        val lists = if (force) graph.playlists.enabledRemote() else graph.playlists.due()
        // An M3U address carries movies too, so one download serves both once the first import is behind.
        for (playlist in lists) guarded { graph.playlists.refresh(playlist.id, withVod = playlist.type == PlaylistType.M3U_URL && playlist.vodSuccess != null) }
        if (lists.isNotEmpty() || force) guarded { graph.epg.onChannelsChanged() }
        for (source in if (force) graph.epg.enabledSources() else graph.epg.due()) guarded { graph.epg.refresh(source.id) }
        guarded { graph.epg.cleanUp() }
        // Last, because a large library takes minutes and live TV should not wait for it.
        for (playlist in graph.playlists.vodDue()) guarded { graph.playlists.refreshVod(playlist.id, onlyIfDue = true) }
        return Result.success()
    }

    private suspend fun guarded(block: suspend () -> Unit) = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* recorded on the playlist or source */ }

    companion object {
        private const val PERIODIC = "refresh"
        private const val NOW = "refresh-now"
        private const val FORCE = "force"

        /** Checks every six hours. Each playlist and source keeps its own interval within that. */
        fun schedule(context: Context, wifiOnly: Boolean) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(6, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).setRequiresStorageNotLow(true).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun runNow(context: Context, force: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>().setInputData(androidx.work.workDataOf(FORCE to force))
                .build()
            // No network constraint: Android counts a network as connected only after reaching Google, which fails on
            // local networks and in some countries, and the guide would then never load. doWork checks for itself.
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
