package tv.kliq.app.ui.util

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Times in the device's zone and 12- or 24-hour preference. The zone's own rules handle daylight saving. */
@Composable
fun rememberClockFormat(): (Long) -> String {
    val context = LocalContext.current; val configuration = LocalConfiguration.current
    val zone = TimeZone.getDefault()
    return remember(configuration, zone) {
        val format = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.getDefault()).apply { timeZone = zone }
        val f: (Long) -> String = { format.format(Date(it)) }
        f
    }
}

@Composable
fun rememberDayFormat(): (Long) -> String {
    val configuration = LocalConfiguration.current
    return remember(configuration) {
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), Locale.getDefault())
        val f: (Long) -> String = { if (DateUtils.isToday(it)) "Today" else format.format(Date(it)) }
        f
    }
}

fun ago(at: Long?, now: Long = System.currentTimeMillis()): String = when {
    at == null -> "Never"
    now - at < 60_000 -> "Just now"
    else -> DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

fun minutesLeft(end: Long, now: Long): String { val m = ((end - now + 59_999) / 60_000).coerceAtLeast(0); return if (m >= 60 && m % 60 == 0L) "${m / 60} h left" else if (m >= 60) "${m / 60} h ${m % 60} min left" else "$m min left" }
fun count(n: Int, one: String, many: String = one + "s"): String = "%,d %s".format(n, if (n == 1) one else many)

/** Waits for the next Compose frame, by which time newly shown content has been laid out. */
suspend fun awaitFrame() { androidx.compose.runtime.withFrameNanos { } }
