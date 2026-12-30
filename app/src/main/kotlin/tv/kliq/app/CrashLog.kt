package tv.kliq.app

import tv.kliq.app.ui.util.tr
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import tv.kliq.core.security.Redactor

/**
 * Keeps the last crash on the device, with addresses and logins removed. KLIQ TV has no crash
 * reporting service, so a report leaves the device only when its owner shares it.
 */
object CrashLog {
    const val PAGE = "crash"
    private fun file(context: Context) = File(context.filesDir, "last-crash.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(context).writeText(describe(error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Leaves out exception messages, which can quote an address, and keeps types and code positions. */
    fun describe(error: Throwable): String = buildString {
        appendLine("KLIQ TV ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}), Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
        generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(5).forEach { e -> appendLine(e.javaClass.name); e.stackTrace.take(40).forEach { appendLine("  at $it") } }
    }.let(Redactor::redact)

    fun exists(context: Context) = file(context).exists()
    fun read(context: Context) = runCatching { file(context).readText() }.getOrDefault("")

    fun share(context: Context): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, read(context))
        if (send.resolveActivity(context.packageManager) == null) return false
        context.startActivity(Intent.createChooser(send, tr("Report the last crash"))); true
    }.getOrDefault(false)
}
