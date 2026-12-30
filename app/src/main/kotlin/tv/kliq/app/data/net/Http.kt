package tv.kliq.app.data.net

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import tv.kliq.app.BuildConfig

/** A failure explained in words a viewer can act on. Never carries an address or account. */
class FriendlyException(val problem: Problem, cause: Throwable? = null) : Exception(problem.name, cause)

enum class Problem(val message: String) {
    OFFLINE("There is no internet connection. Check your network and try again."),
    HOST_NOT_FOUND("That server could not be found. Check the address for typing mistakes."),
    REFUSED("The server refused the connection. Check the address and port."),
    TIMEOUT("The server took too long to answer. Try again in a moment."),
    TLS("A secure connection could not be made. If your provider uses http://, enter the address that way."),
    LOGIN("The user name or password was not accepted."),
    BLOCKED("The provider's server turned the app away. The login may be wrong, or the provider may block this app or your network."),
    EXPIRED("This account has expired. Contact your provider."),
    DISABLED("This account is switched off. Contact your provider."),
    NOT_FOUND("Nothing was found at that address. Ask your provider for the current one."),
    SERVER("The server has a problem right now. Try again later."),
    NOT_A_PLAYLIST("That address did not return a playlist. Check that you copied all of it."),
    NOT_A_GUIDE("That address did not return a TV guide."),
    EMPTY("The playlist loaded, but it has no live channels."),
    UNREADABLE("The server's answer could not be read."),
    FILE("That file could not be read. Choose it again."),
    LOCKED("The saved login can no longer be unlocked on this device. Edit the playlist and enter it again."),
    UNKNOWN("Something went wrong. Try again."),
    ;

    companion object {
        fun of(error: Throwable): Problem = when (error) {
            is FriendlyException -> error.problem
            is tv.kliq.core.playlist.NotAPlaylistException -> NOT_A_PLAYLIST
            is tv.kliq.core.epg.NotAGuideException -> NOT_A_GUIDE
            is UnknownHostException -> HOST_NOT_FOUND
            is SocketTimeoutException -> TIMEOUT
            is ConnectException -> REFUSED
            is SSLException -> TLS
            is kotlinx.serialization.SerializationException -> UNREADABLE
            is IOException -> if (error.message?.contains("timeout", true) == true) TIMEOUT else SERVER
            else -> UNKNOWN
        }

        fun ofStatus(code: Int): Problem = when (code) {
            401 -> LOGIN
            403, 406, 444, 451 -> BLOCKED
            404, 410 -> NOT_FOUND
            408, 504 -> TIMEOUT
            else -> SERVER
        }
    }
}

object Http {
    val userAgent = "KLIQTV/${BuildConfig.VERSION_NAME}"

    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(if (request.header("User-Agent") == null) request.newBuilder().header("User-Agent", userAgent).build() else request)
        }.build()
}

/** Runs the call without holding a thread while waiting, and cancels it with the coroutine. */
suspend fun OkHttpClient.await(request: Request): Response = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) { _, r, _ -> r.close() } }
    })
}

data class Download(val file: File?, val etag: String?, val lastModified: String?) { val unchanged get() = file == null }

class Downloader(private val client: OkHttpClient, private val cacheDir: File) {

    /** Opens [url] and hands over the body stream. */
    suspend fun <T> open(url: String, read: (InputStream) -> T): T = client.await(request(url)).use { response ->
        if (!response.isSuccessful) throw FriendlyException(Problem.ofStatus(response.code))
        read(response.body.byteStream())
    }

    /**
     * Saves [url] to a temporary file so the connection is not held open while the database catches
     * up. Sends validators, so an unchanged guide costs one small request. The caller deletes the file.
     */
    suspend fun toFile(url: String, etag: String? = null, lastModified: String? = null): Download {
        val request = request(url).newBuilder().apply {
            etag?.let { header("If-None-Match", it) }; lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        return client.await(request).use { response ->
            if (response.code == 304) return Download(null, etag, lastModified)
            if (!response.isSuccessful) throw FriendlyException(Problem.ofStatus(response.code))
            val file = File.createTempFile("kliq", ".tmp", cacheDir)
            try {
                file.outputStream().use { out -> response.body.byteStream().copyTo(out, 32 * 1024) }
            } catch (e: Throwable) { file.delete(); throw e }
            Download(file, response.header("ETag"), response.header("Last-Modified"))
        }
    }

    private fun request(url: String): Request = try { Request.Builder().url(url).build() } catch (e: IllegalArgumentException) { throw FriendlyException(Problem.HOST_NOT_FOUND, e) }
}
