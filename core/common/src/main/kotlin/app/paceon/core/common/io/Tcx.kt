package app.paceon.core.common.io

import app.paceon.core.common.computeStats
import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.Writer
import java.time.Instant

/**
 * Parses a Garmin TrainingCenterDatabase v2 file. Only the first `Activity` is read: Paceon
 * imports one activity per file. Laps are continuous; a second `Track` within one lap starts a new segment. `Trackpoint`s without a
 * `Position` (indoor or heart-rate-only samples) are skipped. Points are validated by [TrackBuilder].
 */
internal fun parseTcx(input: InputStream, nowMs: Long = System.currentTimeMillis()): ParsedTrack {
    val handler = TcxHandler(nowMs)
    parseXml(input, handler, "TCX")
    if (!handler.sawRoot) throw TrackFileException("Not a TCX file")
    return ParsedTrack(handler.name, handler.type, handler.track.build())
}

private class TcxHandler(nowMs: Long) : DefaultHandler() {
    val track = TrackBuilder(nowMs, ::fail)
    var name: String? = null
    var type = ActivityType.CUSTOM
    var sawRoot = false

    private val path = ArrayDeque<String>()
    private val text = StringBuilder()
    private var activityCount = 0
    private var segment = -1
    private var tracksInLap = 0
    private var lat: Double? = null
    private var lon: Double? = null
    private var time: Long? = null
    private var alt: Double? = null

    private fun fail(message: String): Nothing = throw SAXException(message)

    override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
        if (path.isEmpty()) {
            if (localName != "TrainingCenterDatabase") fail("Not a TCX file")
            sawRoot = true
        }
        val parent = path.lastOrNull()
        path.addLast(localName)
        text.setLength(0)
        if (localName == "Activity" && parent == "Activities" && ++activityCount == 1) {
            type = when (attributes.getValue("Sport")) {
                "Running" -> ActivityType.RUN
                "Biking" -> ActivityType.RIDE
                else -> ActivityType.CUSTOM
            }
        }
        if (activityCount != 1) return
        when {
            localName == "Lap" && parent == "Activity" -> tracksInLap = 0
            // Watches write one Track per lap: a new lap continues the segment, so no step between laps is lost.
            // A further Track in the same lap is a pause (as in Paceon's own export): a new segment.
            localName == "Track" && parent == "Lap" -> if (tracksInLap++ > 0 || segment < 0) segment++
            localName == "Trackpoint" && parent == "Track" -> {
                lat = null
                lon = null
                time = null
                alt = null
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
        text.setLength(0)
        if (activityCount != 1) return
        when {
            parent == "Trackpoint" && localName == "Time" -> time = parseXmlTime(value) ?: fail("Invalid time \"${value.take(40)}\"")
            parent == "Trackpoint" && localName == "AltitudeMeters" -> alt = value.toDoubleOrNull()
            parent == "Position" && localName == "LatitudeDegrees" -> lat = coordinate(value, "latitude")
            parent == "Position" && localName == "LongitudeDegrees" -> lon = coordinate(value, "longitude")
            parent == "Activity" && localName == "Notes" -> name = value.ifEmpty { null }
            parent == "Track" && localName == "Trackpoint" -> {
                val la = lat
                val lo = lon
                if (la != null && lo != null) track.add(time, la, lo, alt, segment)
            }
            parent == "Activities" && localName == "Activity" -> activityCount++ // ignore every later activity
        }
    }

    private fun coordinate(raw: String, label: String): Double =
        raw.toDoubleOrNull() ?: fail("Track point ${track.points.size + 1} has no valid $label")
}

/**
 * Writes a TCX v2 file with one activity and one lap holding a `Track` per segment.
 * Requires at least one point: the activity `Id` is the first point's time.
 */
internal fun writeTcx(out: Writer, name: String, type: ActivityType, points: List<TrackPoint>) {
    require(points.isNotEmpty()) { "TCX needs at least one track point" }
    val sport = when (type) {
        ActivityType.RUN, ActivityType.INDOOR_RUN -> "Running"
        ActivityType.RIDE, ActivityType.INDOOR_RIDE -> "Biking"
        else -> "Other"
    }
    val start = Instant.ofEpochMilli(points.first().time)
    out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    out.write("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\">\n")
    out.write(" <Activities>\n  <Activity Sport=\"$sport\">\n   <Id>$start</Id>\n")
    out.write("   <Lap StartTime=\"$start\">\n")
    out.write("    <TotalTimeSeconds>${((points.last().time - points.first().time) / 1000.0).plain()}</TotalTimeSeconds>\n")
    out.write("    <DistanceMeters>${computeStats(points).distanceM.plain()}</DistanceMeters>\n")
    // Calories is mandatory in the schema; Paceon does not estimate it.
    out.write("    <Calories>0</Calories>\n    <Intensity>Active</Intensity>\n    <TriggerMethod>Manual</TriggerMethod>\n")
    points.forEachIndexed { i, p ->
        if (i == 0 || p.segment != points[i - 1].segment) {
            if (i > 0) out.write("    </Track>\n")
            out.write("    <Track>\n")
        }
        out.write("     <Trackpoint><Time>${Instant.ofEpochMilli(p.time)}</Time>")
        out.write("<Position><LatitudeDegrees>${p.lat.plain()}</LatitudeDegrees><LongitudeDegrees>${p.lon.plain()}</LongitudeDegrees></Position>")
        p.alt?.let { out.write("<AltitudeMeters>${it.plain()}</AltitudeMeters>") }
        out.write("</Trackpoint>\n")
    }
    out.write("    </Track>\n   </Lap>\n   <Notes>${escapeXml(name)}</Notes>\n  </Activity>\n </Activities>\n</TrainingCenterDatabase>\n")
    out.flush()
}
