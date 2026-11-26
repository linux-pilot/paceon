package app.paceon.core.common.io

import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2
import java.io.InputStream
import java.io.Writer
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import javax.xml.parsers.SAXParserFactory

/** The file is not a GPX activity Paceon can import; [message] says why. */
class GpxException(message: String) : Exception(message)

data class GpxTrack(val name: String?, val type: String?, val points: List<TrackPoint>)

/** Bounds memory use; a 1 Hz recording reaches this after ~5.8 days. */
const val GPX_MAX_POINTS = 500_000

/** Clock skew tolerated before a timestamp counts as being in the future. */
private const val FUTURE_TOLERANCE_MS = 24 * 3600 * 1000L

/**
 * Parses the track points (`trk/trkseg/trkpt`) of a GPX 1.0 or 1.1 file. Each `trkseg` becomes
 * one segment. Every point needs valid coordinates and a timestamp, and timestamps may not go
 * backwards or lie in the future. Routes and waypoints are ignored.
 *
 * Uses SAX from `javax.xml` because it exists on Android and the JVM alike, so this is unit
 * tested without a device. DOCTYPEs are rejected, which blocks external entities (XXE) and entity
 * expansion bombs whatever parser implementation the platform provides.
 */
fun parseGpx(input: InputStream, nowMs: Long = System.currentTimeMillis()): GpxTrack {
    val handler = GpxHandler(nowMs + FUTURE_TOLERANCE_MS)
    val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    reader.contentHandler = handler
    reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
    reader.entityResolver = EntityResolver { _, _ -> throw SAXException("External entities are not allowed") }
    try {
        reader.parse(InputSource(input))
    } catch (e: SAXParseException) {
        throw GpxException(e.message?.let { "Invalid GPX (line ${e.lineNumber}): $it" } ?: "Invalid GPX")
    } catch (e: SAXException) {
        throw GpxException(e.message ?: "Invalid GPX")
    }
    if (!handler.sawGpxRoot) throw GpxException("Not a GPX file")
    if (handler.points.isEmpty()) throw GpxException("The file contains no track points")
    return GpxTrack(handler.name, handler.type, handler.points)
}

private class GpxHandler(private val latestAllowedTime: Long) : DefaultHandler2() {
    val points = ArrayList<TrackPoint>()
    var name: String? = null
    var type: String? = null
    var sawGpxRoot = false

    private val path = ArrayDeque<String>()
    private val text = StringBuilder()
    private var trackCount = 0
    private var segment = -1
    private var lat = 0.0
    private var lon = 0.0
    private var time: Long? = null
    private var ele: Double? = null

    private fun fail(message: String): Nothing = throw SAXException(message)

    override fun startDTD(name: String?, publicId: String?, systemId: String?) {
        fail("DOCTYPE is not allowed in GPX")
    }

    override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
        if (path.isEmpty()) {
            if (localName != "gpx") fail("Not a GPX file")
            sawGpxRoot = true
        }
        val parent = path.lastOrNull()
        path.addLast(localName)
        text.setLength(0)
        when {
            localName == "trk" && parent == "gpx" -> trackCount++
            localName == "trkseg" && parent == "trk" -> segment++
            localName == "trkpt" && parent == "trkseg" -> {
                if (points.size >= GPX_MAX_POINTS) fail("Too many track points (limit $GPX_MAX_POINTS)")
                lat = coordinate(attributes.getValue("lat"), 90.0, "latitude")
                lon = coordinate(attributes.getValue("lon"), 180.0, "longitude")
                time = null
                ele = null
            }
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (text.length < MAX_TEXT_CHARS) text.appendRange(ch, start, start + length)
    }

    override fun endElement(uri: String?, localName: String, qName: String?) {
        path.removeLast()
        val parent = path.lastOrNull()
        val value = text.toString().trim()
        when {
            parent == "trkpt" && localName == "time" -> time = parseTime(value)
            // Implausible altitude is dropped, not fatal: position and time are still usable.
            parent == "trkpt" && localName == "ele" -> ele = value.toDoubleOrNull()?.takeIf { it in -1_000.0..10_000.0 }
            parent == "trk" && trackCount == 1 && localName == "name" -> name = value.ifEmpty { null }
            parent == "trk" && trackCount == 1 && localName == "type" -> type = value.ifEmpty { null }
            parent == "metadata" && localName == "name" -> if (name == null) name = value.ifEmpty { null }
            parent == "trkseg" && localName == "trkpt" -> {
                val t = time ?: fail("Track point ${points.size + 1} has no time")
                if (t > latestAllowedTime) fail("Track point ${points.size + 1} has a time in the future")
                if (points.isNotEmpty() && t < points.last().time) fail("Track point times go backwards at point ${points.size + 1}")
                points += TrackPoint(time = t, lat = lat, lon = lon, alt = ele, segment = segment)
            }
        }
        text.setLength(0)
    }

    private fun coordinate(raw: String?, limit: Double, label: String): Double {
        val value = raw?.trim()?.toDoubleOrNull() ?: fail("Track point ${points.size + 1} has no valid $label")
        if (value !in -limit..limit) fail("Track point ${points.size + 1} has an out-of-range $label")
        return value
    }

    private fun parseTime(raw: String): Long = try {
        OffsetDateTime.parse(raw).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        // Some exporters omit the offset; GPX times are defined as UTC.
        try {
            LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (_: DateTimeParseException) {
            fail("Invalid time \"${raw.take(40)}\"")
        }
    }

    private companion object {
        const val MAX_TEXT_CHARS = 4096
    }
}

/** Writes a GPX 1.1 track; each run of points with the same segment becomes one `trkseg`. */
fun writeGpx(out: Writer, name: String, type: String, points: List<TrackPoint>) {
    out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    out.write("<gpx version=\"1.1\" creator=\"Paceon\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
    out.write(" <trk>\n  <name>${escapeXml(name)}</name>\n  <type>${escapeXml(type)}</type>\n")
    points.forEachIndexed { i, p ->
        if (i == 0 || p.segment != points[i - 1].segment) {
            if (i > 0) out.write("  </trkseg>\n")
            out.write("  <trkseg>\n")
        }
        out.write("   <trkpt lat=\"${p.lat.plain()}\" lon=\"${p.lon.plain()}\">")
        p.alt?.let { out.write("<ele>${it.plain()}</ele>") }
        out.write("<time>${Instant.ofEpochMilli(p.time)}</time></trkpt>\n")
    }
    if (points.isNotEmpty()) out.write("  </trkseg>\n")
    out.write(" </trk>\n</gpx>\n")
    out.flush()
}

/** GPX coordinates are xsd:decimal: no exponent notation; toString's shortest form round-trips. */
private fun Double.plain(): String = toBigDecimal().toPlainString()

private fun escapeXml(value: String): String = buildString {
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

/** Our own exports use [ActivityType] names; other apps use free text such as "running" or "cycling". */
fun activityTypeFromGpx(type: String?): ActivityType {
    val value = type?.trim()?.lowercase() ?: return ActivityType.CUSTOM
    ActivityType.entries.firstOrNull { it.name.lowercase() == value }?.let { return it }
    return when {
        "run" in value -> ActivityType.RUN
        "cycl" in value || "bik" in value || "rid" in value -> ActivityType.RIDE
        "walk" in value -> ActivityType.WALK
        "hik" in value -> ActivityType.HIKE
        "swim" in value -> ActivityType.SWIM
        else -> ActivityType.CUSTOM
    }
}
