package app.paceon.core.common.io

import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.Writer
import java.time.Instant

/**
 * Parses the track points (`trk/trkseg/trkpt`) of a GPX 1.0 or 1.1 file. Each `trkseg` becomes
 * one segment. Points are validated by [TrackBuilder]. Routes and waypoints are ignored.
 */
internal fun parseGpx(input: InputStream, nowMs: Long = System.currentTimeMillis()): ParsedTrack {
    val handler = GpxHandler(nowMs)
    parseXml(input, handler, "GPX")
    if (!handler.sawGpxRoot) throw TrackFileException("Not a GPX file")
    return ParsedTrack(handler.name, activityTypeFromGpx(handler.type), handler.track.build())
}

private class GpxHandler(nowMs: Long) : DefaultHandler() {
    val track = TrackBuilder(nowMs, ::fail)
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
                lat = coordinate(attributes.getValue("lat"), "latitude")
                lon = coordinate(attributes.getValue("lon"), "longitude")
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
            parent == "trkpt" && localName == "time" -> time = parseXmlTime(value) ?: fail("Invalid time \"${value.take(40)}\"")
            parent == "trkpt" && localName == "ele" -> ele = value.toDoubleOrNull()
            parent == "trk" && trackCount == 1 && localName == "name" -> name = value.ifEmpty { null }
            parent == "trk" && trackCount == 1 && localName == "type" -> type = value.ifEmpty { null }
            parent == "metadata" && localName == "name" -> if (name == null) name = value.ifEmpty { null }
            parent == "trkseg" && localName == "trkpt" -> track.add(time, lat, lon, ele, segment)
        }
        text.setLength(0)
    }

    private fun coordinate(raw: String?, label: String): Double =
        raw?.trim()?.toDoubleOrNull() ?: fail("Track point ${track.points.size + 1} has no valid $label")
}

internal const val MAX_TEXT_CHARS = 4096

/** Writes a GPX 1.1 track; each run of points with the same segment becomes one `trkseg`. */
internal fun writeGpx(out: Writer, name: String, type: ActivityType, points: List<TrackPoint>) {
    out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    out.write("<gpx version=\"1.1\" creator=\"Paceon\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
    out.write(" <trk>\n  <name>${escapeXml(name)}</name>\n  <type>${type.name.lowercase()}</type>\n")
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

/** Our own exports use [ActivityType] names; other apps use free text such as "running" or "cycling". */
internal fun activityTypeFromGpx(type: String?): ActivityType {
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
