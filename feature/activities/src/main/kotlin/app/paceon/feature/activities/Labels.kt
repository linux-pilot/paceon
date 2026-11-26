package app.paceon.feature.activities

import androidx.annotation.StringRes
import app.paceon.core.model.Visibility
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@StringRes
internal fun Visibility.labelRes(): Int = when (this) {
    Visibility.PUBLIC -> R.string.visibility_public
    Visibility.FOLLOWERS -> R.string.visibility_followers
    Visibility.PRIVATE -> R.string.visibility_private
}

/** Shown in the activity's own time zone, so a run abroad keeps its local start time. */
internal fun formatDateTime(epochMs: Long, zoneId: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.of(zoneId)))

internal fun formatWeight(kg: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(kg)
