package tv.kliq.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import tv.kliq.app.BuildConfig
import tv.kliq.app.data.net.await

fun createUpdater(context: Context, http: OkHttpClient): AppUpdater? = GitHubUpdater(context.applicationContext, http)

/**
 * Updates the direct download from GitHub releases. The file must match the SHA-256 that GitHub
 * publishes for it, and Android itself refuses an APK not signed with the installed app's key.
 */
class GitHubUpdater(private val context: Context, private val http: OkHttpClient, private val releasesUrl: String = BuildConfig.RELEASES_URL) : AppUpdater {
    override val state = MutableStateFlow<UpdateState>(UpdateState.Idle)

    override suspend fun check() {
        state.value = UpdateState.Checking
        state.value = try {
            http.await(Request.Builder().url(releasesUrl).header("Accept", "application/vnd.github+json").build()).use { response ->
                when {
                    response.code == 404 -> UpdateState.UpToDate // nothing published yet
                    !response.isSuccessful -> UpdateState.Failed("Updates could not be checked. Try again later.")
                    else -> withContext(Dispatchers.IO) { Releases.newest(response.body.string(), BuildConfig.VERSION_NAME) }?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { UpdateState.Failed("Updates could not be checked. Check your connection.") }
    }

    override suspend fun install(context: Context, update: AvailableUpdate) {
        val file = File(this.context.cacheDir, "update.apk")
        try {
            state.value = UpdateState.Downloading(update, 0f)
            withContext(Dispatchers.IO) { download(update, file) }
            withContext(Dispatchers.IO) { handOver(file) }
            state.value = UpdateState.Available(update)
        } catch (e: CancellationException) { throw e } catch (e: ChecksumException) {
            state.value = UpdateState.Failed("The update was damaged during download, so it was not installed.")
        } catch (_: Exception) {
            state.value = UpdateState.Failed("The update could not be downloaded. Try again.")
        } finally { file.delete() }
    }

    private suspend fun download(update: AvailableUpdate, file: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        http.await(Request.Builder().url(update.apkUrl).build()).use { response ->
            check(response.isSuccessful)
            file.outputStream().use { out ->
                val input = response.body.byteStream(); val buffer = ByteArray(64 * 1024); var done = 0L; var shown = 0
                while (true) {
                    val n = input.read(buffer); if (n < 0) break
                    out.write(buffer, 0, n); digest.update(buffer, 0, n); done += n
                    val percent = if (update.sizeBytes > 0) (done * 100 / update.sizeBytes).toInt() else 0
                    if (percent != shown) { shown = percent; state.value = UpdateState.Downloading(update, percent / 100f) }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (update.sha256 == null || !update.sha256.equals(actual, true)) throw ChecksumException()
    }

    private fun handOver(file: File) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // From Android 12, updates after the first one need no second question.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        installer.openSession(id).use { session ->
            session.openWrite("kliq", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
        }
    }

    private class ChecksumException : Exception()
}

/** Android asks the person to confirm every install. This opens that question. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object Releases {
    /** Returns the release when it is newer than [current] and carries an APK with a published checksum. */
    fun newest(json: String, current: String): AvailableUpdate? {
        val release = Json.parseToJsonElement(json).jsonObject
        val version = release["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return null
        if (release["draft"]?.jsonPrimitive?.content == "true" || compare(version, current) <= 0) return null
        val asset = release["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true } ?: return null
        val url = asset["browser_download_url"]?.jsonPrimitive?.content?.takeIf { it.startsWith("https://github.com/") } ?: return null
        val sha = asset["digest"]?.jsonPrimitive?.content?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:") ?: return null
        return AvailableUpdate(version, release["body"]?.jsonPrimitive?.content.orEmpty().take(2000), url, sha, asset["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0)
    }

    fun compare(a: String, b: String): Int {
        val x = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }; val y = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val c = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0); if (c != 0) return c }
        return 0
    }
}
