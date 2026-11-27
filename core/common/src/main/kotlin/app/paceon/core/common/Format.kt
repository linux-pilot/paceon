package app.paceon.core.common

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

// shortcut: metric units only; add imperial variants when Settings gets a units preference.

fun formatDistance(meters: Double): String = String.format(Locale.getDefault(), "%.2f km", meters / 1000)

fun formatSpeed(metersPerSecond: Double): String =
    String.format(Locale.getDefault(), "%.1f km/h", metersPerSecond * 3.6)

fun formatElevation(meters: Double): String = String.format(Locale.getDefault(), "%.0f m", meters)

/** h:mm:ss, or m:ss below one hour. */
fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Time per [perMeters] (1000 → "/km", 100 → "/100 m"); null when not moving. */
fun formatPace(metersPerSecond: Double, perMeters: Int): String? {
    if (metersPerSecond <= 0 || !metersPerSecond.isFinite()) return null
    // Round total seconds first so 5:59.6 becomes 6:00, not 5:60.
    val total = (perMeters / metersPerSecond).roundToLong()
    val unit = if (perMeters == 1000) "/km" else "/$perMeters m"
    return "%d:%02d %s".format(total / 60, total % 60, unit)
}

fun formatWeight(kg: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(kg)
