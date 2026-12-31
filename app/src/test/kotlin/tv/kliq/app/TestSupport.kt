package tv.kliq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import javax.crypto.spec.SecretKeySpec
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import tv.kliq.app.data.AesGcm
import tv.kliq.app.data.ChannelRepository
import tv.kliq.app.data.EpgRepository
import tv.kliq.app.data.PlaylistRepository
import tv.kliq.app.data.RegistryStore
import tv.kliq.app.data.SecretBox
import tv.kliq.app.data.db.KliqDatabase
import tv.kliq.app.data.net.Downloader
import tv.kliq.app.data.net.Http

/** Keeps the real application's background work out of tests. */
class TestApplication : Application()

/** Same cipher as production, with a fixed key because Robolectric has no Android Keystore. */
class FakeSecretBox : SecretBox {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    override fun seal(text: String) = AesGcm.seal(key, text)
    override fun open(sealed: ByteArray): String? = runCatching { AesGcm.open(key, sealed) }.getOrNull()
}

/** Real repositories and database against a local HTTP server. */
class DataRig(var now: Long = 1_767_268_800_000L /* 2026-01-01T12:00Z */) : AutoCloseable {
    val context: Context = ApplicationProvider.getApplicationContext()
    val db = Room.inMemoryDatabaseBuilder(context, KliqDatabase::class.java).build()
    val routes = HashMap<String, () -> MockResponse>()
    val requests = ArrayList<RecordedRequest>()
    val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { synchronized(requests) { requests += request }; val url = request.url
                val key = url.encodedPath + (url.queryParameter("action")?.let { "?$it" } ?: ""); return routes[key]?.invoke() ?: MockResponse(code = 404) }
        }
        start()
    }
    val secrets = FakeSecretBox()
    private val downloader = Downloader(Http.client().newBuilder().addInterceptor { chain ->
        // "tv.example" is the test server over http, with nothing listening for https.
        val url = chain.request().url
        when { url.host != "tv.example" -> chain.proceed(chain.request()); url.isHttps -> throw java.net.ConnectException("refused"); else -> chain.proceed(chain.request().newBuilder().url(url.newBuilder().host(server.hostName).port(server.port).build()).build()) }
    }.build(), File(context.cacheDir, "t").apply { mkdirs() })
    var registryJson = """{"schema":1,"revision":1,"updated":"","sources":[{"id":"us","name":"US","countries":["US"],"url":"https://e.example/us"},{"id":"gb","name":"GB","countries":["GB"],"url":"https://e.example/gb"},{"id":"gbx","name":"GB extra","countries":["GB"],"url":"https://e.example/x","priority":80}]}"""
    val registry = RegistryStore({ registryJson.replace("\"priority\"", "\"priority\"").replace("\"url\":\"https://e.example/us\"", "\"url\":\"https://e.example/us\",\"priority\":50").replace("\"url\":\"https://e.example/gb\"", "\"url\":\"https://e.example/gb\",\"priority\":50") }, File(context.cacheDir, "registry-${System.nanoTime()}"), "https://e.example/r", downloader)
    val playlists = PlaylistRepository(db, secrets, downloader, context.contentResolver, File(context.filesDir, "playlists")) { now }
    val countries = kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>())
    val channels = ChannelRepository(db, countries) { now }
    val vod = tv.kliq.app.data.VodRepository(db, playlists, downloader, countries) { now }
    val epg = EpgRepository(db, secrets, downloader, registry, clock = { now })

    fun url(path: String) = server.url(path).toString()
    fun serve(path: String, body: String, gzip: Boolean = false, headers: Map<String, String> = emptyMap()) {
        routes[path] = { MockResponse.Builder().apply { headers.forEach { (k, v) -> addHeader(k, v) }
            if (gzip) body(Buffer().write(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(body.toByteArray()) } }.toByteArray())) else body(body) }.build() }
    }
    override fun close() { db.close(); server.close() }
}
