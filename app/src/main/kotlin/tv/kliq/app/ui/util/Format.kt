package tv.kliq.app.ui.util

import android.text.format.DateFormat
import java.util.Calendar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/** Times in the device's zone and 12- or 24-hour preference. The zone's own rules handle daylight saving. */
@Composable
fun rememberClockFormat(): (Long) -> String {
    val context = LocalContext.current; val configuration = LocalConfiguration.current
    val zone = TimeZone.getDefault()
    val locale = Strings.locale
    return remember(configuration, zone, locale) {
        val format = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", locale).apply { timeZone = zone }
        val f: (Long) -> String = { format.format(Date(it)) }
        f
    }
}

@Composable
fun rememberDayFormat(): (Long) -> String {
    val configuration = LocalConfiguration.current
    val locale = Strings.locale
    return remember(configuration, locale) {
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
        val f: (Long) -> String = { if (sameDay(it, System.currentTimeMillis())) tr("Today") else format.format(Date(it)) }
        f
    }
}

private fun sameDay(a: Long, b: Long): Boolean { val x = Calendar.getInstance().apply { timeInMillis = a }; val y = Calendar.getInstance().apply { timeInMillis = b }; return x[Calendar.YEAR] == y[Calendar.YEAR] && x[Calendar.DAY_OF_YEAR] == y[Calendar.DAY_OF_YEAR] }

fun ago(at: Long?, now: Long = System.currentTimeMillis()): String = when {
    at == null -> tr("Never")
    now - at < 60_000 -> tr("Just now")
    now - at < 3_600_000 -> tr("{0} min ago", (now - at) / 60_000)
    now - at < 86_400_000 -> tr("{0} h ago", (now - at) / 3_600_000)
    else -> SimpleDateFormat(DateFormat.getBestDateTimePattern(Strings.locale, "dMMM"), Strings.locale).format(Date(at))
}

fun minutesLeft(end: Long, now: Long): String { val m = ((end - now + 59_999) / 60_000).coerceAtLeast(0); return if (m >= 60 && m % 60 == 0L) tr("{0} h left", m / 60) else if (m >= 60) tr("{0} h {1} min left", m / 60, m % 60) else tr("{0} min left", m) }
fun count(n: Int, one: String, many: String = one + "s"): String = "%,d %s".format(Strings.locale, n, tr(if (n == 1) one else many))

/** Waits for the next Compose frame, by which time newly shown content has been laid out. */
suspend fun awaitFrame() { androidx.compose.runtime.withFrameNanos { } }
