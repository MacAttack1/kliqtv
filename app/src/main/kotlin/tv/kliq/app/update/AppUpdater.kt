package tv.kliq.app.update

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

data class AvailableUpdate(val version: String, val notes: String, val apkUrl: String, val sha256: String?, val sizeBytes: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Null in the Google Play build, where Play installs updates and policy forbids doing it here. */
interface AppUpdater {
    val state: StateFlow<UpdateState>
    suspend fun check()
    suspend fun install(context: Context, update: AvailableUpdate)
}
