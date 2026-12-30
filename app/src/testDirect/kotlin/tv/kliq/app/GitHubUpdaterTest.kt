package tv.kliq.app

import android.content.Context
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import tv.kliq.app.data.net.Http
import tv.kliq.app.update.AvailableUpdate
import tv.kliq.app.update.GitHubUpdater
import tv.kliq.app.update.Releases
import tv.kliq.app.update.UpdateState

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class)
class GitHubUpdaterTest {
    private val server = MockWebServer().apply { start() }
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val updater = GitHubUpdater(context, Http.client(), server.url("/latest").toString())
    private val installer get() = context.packageManager.packageInstaller
    private val apk = "not really an apk"
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk.toByteArray()).joinToString("") { "%02x".format(it) }
    @After fun close() = server.close()

    private fun release(tag: String, name: String = "kliq-tv.apk", url: String = "https://github.com/MacAttack1/kliqtv/releases/download/$tag/$name", digest: String = "\"sha256:abc\"", draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"body":"Notes","assets":[{"name":"notes.txt","browser_download_url":"https://github.com/x"},{"name":"$name","browser_download_url":"$url","digest":$digest,"size":17}]}"""
    private fun update(sha: String?) = AvailableUpdate("9.0.0", "", server.url("/apk").toString(), sha, apk.length.toLong())

    @Test fun `versions compare as numbers`() {
        assertTrue(Releases.compare("0.10.0", "0.9.9") > 0); assertTrue(Releases.compare("1.0", "1.0.0") == 0); assertTrue(Releases.compare("1.0.0", "1.0.1") < 0)
    }

    @Test fun `offers only a newer published apk from github`() {
        assertEquals("abc", Releases.newest(release("v0.2.0"), "0.1.0")?.sha256)
        assertNull(Releases.newest(release("v0.1.0"), "0.1.0")); assertNull(Releases.newest(release("v0.0.9"), "0.1.0")); assertNull(Releases.newest(release("v0.2.0", draft = true), "0.1.0"))
        assertNull(Releases.newest(release("v0.2.0", name = "source.zip"), "0.1.0")); assertNull(Releases.newest(release("v0.2.0", url = "https://elsewhere.example/a.apk"), "0.1.0"))
        assertNull("no checksum published", Releases.newest(release("v0.2.0", digest = "null"), "0.1.0"))
    }

    @Test fun `check reports newer, none, unpublished and broken answers`() = runBlocking {
        suspend fun answer(code: Int, body: String = ""): UpdateState { server.enqueue(MockResponse(code = code, body = body)); updater.check(); return updater.state.value }
        assertEquals("9.0.0", (answer(200, release("v9.0.0")) as UpdateState.Available).update.version)
        assertEquals(UpdateState.UpToDate, answer(200, release("v0.0.1"))); assertEquals(UpdateState.UpToDate, answer(404))
        assertTrue(answer(403) is UpdateState.Failed); assertTrue(answer(200, "<html>") is UpdateState.Failed)
    }

    @Test fun `a damaged or unverifiable download is never handed to the installer`() = runBlocking {
        for (sha in listOf("0".repeat(64), null)) {
            server.enqueue(MockResponse(body = apk)); updater.install(context, update(sha))
            assertTrue((updater.state.value as UpdateState.Failed).message.contains("damaged")); assertTrue(installer.mySessions.isEmpty())
        }
    }

    @Test fun `a matching download goes to the android installer`() = runBlocking {
        val sessions = ArrayList<Int>(); installer.registerSessionCallback(object : PackageInstaller.SessionCallback() {
            override fun onCreated(id: Int) { sessions += id }
            override fun onBadgingChanged(id: Int) = Unit
            override fun onActiveChanged(id: Int, active: Boolean) = Unit
            override fun onProgressChanged(id: Int, progress: Float) = Unit
            override fun onFinished(id: Int, success: Boolean) = Unit
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        server.enqueue(MockResponse(body = apk)); updater.install(context, update(hash.uppercase())); org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(updater.state.value.toString(), updater.state.value is UpdateState.Available); assertEquals(1, sessions.size)
        assertTrue("the download is cleaned up", context.cacheDir.listFiles().orEmpty().none { it.name == "update.apk" })
    }
}
