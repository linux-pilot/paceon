package app.paceon.feature.activities

import app.paceon.core.data.zoneOf
import java.text.NumberFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Shown in the activity's own time zone, so a run abroad keeps its local start time. */
internal fun formatDateTime(epochMs: Long, zoneId: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(epochMs).atZone(zoneOf(zoneId)))

internal fun formatWeight(kg: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(kg)
