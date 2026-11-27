package app.paceon.core.common.io

import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import javax.xml.parsers.SAXParserFactory

/** The file is not an activity Paceon can import; [message] says why. */
class TrackFileException(message: String) : Exception(message)

data class ParsedTrack(val name: String?, val type: ActivityType, val points: List<TrackPoint>)

enum class TrackFormat(val extension: String, val mimeType: String) {
    GPX("gpx", "application/gpx+xml"),
    TCX("tcx", "application/vnd.garmin.tcx+xml"),
    FIT("fit", "application/vnd.ant.fit"),
}

/**
 * Bounds memory use and keeps uploads under the server's 50 MB body limit (~150 bytes of JSON per
 * point); a 1 Hz recording reaches this after ~3.5 days. Must match the backend's MAX_POINTS.
 */
const val MAX_TRACK_POINTS = 300_000

/** Clock skew tolerated before a timestamp counts as being in the future. */
private const val FUTURE_TOLERANCE_MS = 24 * 3600 * 1000L

private const val SNIFF_BYTES = 4096

/** Recognises a file by content, not by name: FIT by its header, GPX and TCX by their XML root element. */
fun detectFormat(bytes: ByteArray): TrackFormat? {
    if (bytes.size >= 12 && (bytes[0].toInt() == 12 || bytes[0].toInt() == 14) &&
        String(bytes, 8, 4, Charsets.US_ASCII) == ".FIT"
    ) {
        return TrackFormat.FIT
    }
    // shortcut: assumes UTF-8 (or ASCII-compatible) XML; UTF-16 files are reported as unsupported.
    val text = String(bytes, 0, minOf(bytes.size, SNIFF_BYTES), Charsets.UTF_8).removePrefix("\uFEFF")
    var i = 0
    while (true) {
        while (i < text.length && text[i].isWhitespace()) i++
        i = when {
            text.startsWith("<?", i) -> text.indexOf("?>", i).takeIf { it >= 0 }?.plus(2) ?: return null
            text.startsWith("<!--", i) -> text.indexOf("-->", i).takeIf { it >= 0 }?.plus(3) ?: return null
            else -> break
        }
    }
    if (!text.startsWith("<", i)) return null
    var end = i + 1
    while (end < text.length && !text[end].isWhitespace() && text[end] != '>' && text[end] != '/') end++
    return when (text.substring(i + 1, end).substringAfter(':')) {
        "gpx" -> TrackFormat.GPX
        "TrainingCenterDatabase" -> TrackFormat.TCX
        else -> null
    }
}

/** Parses a GPX, TCX or FIT activity, detected by content. Throws [TrackFileException] when it is none of these or invalid. */
fun parseTrackFile(bytes: ByteArray, nowMs: Long = System.currentTimeMillis()): Pair<TrackFormat, ParsedTrack> {
    val format = detectFormat(bytes) ?: throw TrackFileException("Unsupported file: expected GPX, TCX or FIT")
    return format to when (format) {
        TrackFormat.GPX -> parseGpx(bytes.inputStream(), nowMs)
        TrackFormat.TCX -> parseTcx(bytes.inputStream(), nowMs)
        TrackFormat.FIT -> parseFit(bytes, nowMs)
    }
}

/**
 * Writes [points] in [format]; text formats as UTF-8. TCX and FIT need at least one point (their
 * activity id is its time); GPX accepts an empty track. FIT has no name field, so [name] is dropped there.
 * The stream is flushed, not closed.
 */
fun writeTrackFile(format: TrackFormat, out: OutputStream, name: String, type: ActivityType, points: List<TrackPoint>) {
    when (format) {
        TrackFormat.GPX -> writeGpx(out.writer(), name, type, points)
        TrackFormat.TCX -> writeTcx(out.writer(), name, type, points)
        TrackFormat.FIT -> writeFit(out, type, points)
    }
}

/**
 * The validation every importer applies to each point. [fail] lets SAX handlers report through
 * SAXException so the parser stops at once.
 */
internal class TrackBuilder(nowMs: Long, private val fail: (String) -> Nothing = { throw TrackFileException(it) }) {
    private val latestAllowedTime = nowMs + FUTURE_TOLERANCE_MS
    val points = ArrayList<TrackPoint>()

    fun add(time: Long?, lat: Double, lon: Double, alt: Double?, segment: Int, speed: Float? = null) {
        val n = points.size + 1
        if (points.size >= MAX_TRACK_POINTS) fail("Too many track points (limit $MAX_TRACK_POINTS)")
        if (lat !in -90.0..90.0) fail("Track point $n has an out-of-range latitude")
        if (lon !in -180.0..180.0) fail("Track point $n has an out-of-range longitude")
        val t = time ?: fail("Track point $n has no time")
        if (t > latestAllowedTime) fail("Track point $n has a time in the future")
        if (points.isNotEmpty() && t < points.last().time) fail("Track point times go backwards at point $n")
        // Implausible altitude is dropped, not fatal: position and time are still usable.
        val plausibleAlt = alt?.takeIf { it in -1_000.0..10_000.0 }
        points += TrackPoint(time = t, lat = lat, lon = lon, alt = plausibleAlt, speed = speed, segment = segment)
    }

    fun build(): List<TrackPoint> = points.ifEmpty { throw TrackFileException("The file contains no track points") }
}

/**
 * Runs SAX from `javax.xml`, which exists on Android and the JVM alike. DOCTYPEs are rejected,
 * which blocks external entities (XXE) and entity expansion bombs whatever parser implementation
 * the platform provides.
 */
internal fun parseXml(input: InputStream, handler: DefaultHandler, label: String) {
    val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    reader.contentHandler = handler
    reader.setProperty(
        "http://xml.org/sax/properties/lexical-handler",
        object : DefaultHandler2() {
            override fun startDTD(name: String?, publicId: String?, systemId: String?) {
                throw SAXException("DOCTYPE is not allowed in $label")
            }
        },
    )
    reader.entityResolver = EntityResolver { _, _ -> throw SAXException("External entities are not allowed") }
    try {
        reader.parse(InputSource(input))
    } catch (e: SAXParseException) {
        throw TrackFileException(e.message?.let { "Invalid $label (line ${e.lineNumber}): $it" } ?: "Invalid $label")
    } catch (e: SAXException) {
        throw TrackFileException(e.message ?: "Invalid $label")
    }
}

/** ISO 8601 time to epoch millis, or null. Times without an offset are UTC, as GPX and TCX define them. */
internal fun parseXmlTime(raw: String): Long? = try {
    OffsetDateTime.parse(raw).toInstant().toEpochMilli()
} catch (_: DateTimeParseException) {
    try {
        LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

/** XML decimals have no exponent notation; toString's shortest form round-trips. */
internal fun Double.plain(): String = toBigDecimal().toPlainString()

internal fun escapeXml(value: String): String = buildString {
    for (c in value) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\t', '\n', '\r' -> append(c)
            else -> if (c >= ' ') append(c) // other control characters are illegal in XML 1.0
        }
    }
}
