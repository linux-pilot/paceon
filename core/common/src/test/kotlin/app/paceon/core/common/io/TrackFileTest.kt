package app.paceon.core.common.io

import app.paceon.core.model.ActivityType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.StringWriter

class TrackFileTest {
    private val fixture = javaClass.getResourceAsStream("/reference_run.gpx")!!.use { parseGpx(it) }.points
        .mapIndexed { i, p -> p.copy(speed = 2.5f + i % 7 * 0.25f) }

    private val tcxSample = """<?xml version="1.0" encoding="UTF-8"?>
        <TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">
         <Activities>
          <Activity Sport="Biking">
           <Id>2026-05-01T06:00:00Z</Id>
           <Lap StartTime="2026-05-01T06:00:00Z">
            <TotalTimeSeconds>30</TotalTimeSeconds><DistanceMeters>40</DistanceMeters><Calories>0</Calories>
            <Intensity>Active</Intensity><TriggerMethod>Manual</TriggerMethod>
            <Track>
             <Trackpoint><Time>2026-05-01T06:00:00Z</Time><Position><LatitudeDegrees>52.0</LatitudeDegrees><LongitudeDegrees>13.0</LongitudeDegrees></Position><AltitudeMeters>35.5</AltitudeMeters></Trackpoint>
             <Trackpoint><Time>2026-05-01T06:00:05Z</Time><HeartRateBpm><Value>120</Value></HeartRateBpm></Trackpoint>
             <Trackpoint><Time>2026-05-01T06:00:10Z</Time><Position><LatitudeDegrees>52.0001</LatitudeDegrees><LongitudeDegrees>13.0001</LongitudeDegrees></Position></Trackpoint>
            </Track>
            <Track>
             <Trackpoint><Time>2026-05-01T06:00:30Z</Time><Position><LatitudeDegrees>52.0002</LatitudeDegrees><LongitudeDegrees>13.0002</LongitudeDegrees></Position><AltitudeMeters>99999</AltitudeMeters></Trackpoint>
            </Track>
           </Lap>
           <Notes>Morning ride</Notes>
          </Activity>
          <Activity Sport="Running">
           <Id>2026-05-02T06:00:00Z</Id>
           <Lap StartTime="2026-05-02T06:00:00Z"><Track>
            <Trackpoint><Time>2026-05-02T06:00:00Z</Time><Position><LatitudeDegrees>1</LatitudeDegrees><LongitudeDegrees>2</LongitudeDegrees></Position></Trackpoint>
           </Track></Lap>
           <Notes>Second activity</Notes>
          </Activity>
         </Activities>
        </TrainingCenterDatabase>"""

    private fun fit(type: ActivityType = ActivityType.INDOOR_RUN) =
        ByteArrayOutputStream().also { writeTrackFile(TrackFormat.FIT, it, "ignored", type, fixture) }.toByteArray()

    @Test
    fun tcx_parsesFirstActivity() {
        val track = parseTcx(tcxSample.byteInputStream())
        assertEquals("Morning ride", track.name)
        assertEquals(ActivityType.RIDE, track.type)
        assertEquals(listOf(52.0, 52.0001, 52.0002), track.points.map { it.lat })
        assertEquals(listOf(0, 0, 1), track.points.map { it.segment })
        assertEquals(listOf(35.5, null, null), track.points.map { it.alt }) // implausible altitude dropped
        assertEquals(1_777_615_210_000, track.points[1].time)
    }

    @Test
    fun tcx_watchLapsWithOneTrackEach_stayOneSegment() {
        fun lap(minute: Int, lat: String) = """
           <Lap StartTime="2026-05-03T06:0$minute:00Z"><Track>
            <Trackpoint><Time>2026-05-03T06:0$minute:00Z</Time><Position><LatitudeDegrees>$lat</LatitudeDegrees><LongitudeDegrees>13.0</LongitudeDegrees></Position></Trackpoint>
           </Track></Lap>"""
        val tcx = """<?xml version="1.0" encoding="UTF-8"?>
            <TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">
             <Activities><Activity Sport="Running"><Id>2026-05-03T06:00:00Z</Id>
             ${lap(0, "52.0")}${lap(1, "52.002")}${lap(2, "52.004")}
             </Activity></Activities>
            </TrainingCenterDatabase>"""

        val track = parseTcx(tcx.byteInputStream())

        assertEquals("auto-laps are not pauses", listOf(0, 0, 0), track.points.map { it.segment })
    }

    @Test
    fun tcx_exportThenImport_preservesPoints() {
        val out = StringWriter()
        val points = fixture.map { it.copy(speed = null) } // TCX speed lives in extensions Paceon does not write
        writeTcx(out, "Run <&> \"x\"", ActivityType.INDOOR_RUN, points)

        val again = parseTcx(out.toString().byteInputStream())

        assertEquals(points, again.points)
        assertEquals("Run <&> \"x\"", again.name)
        assertEquals(ActivityType.RUN, again.type)
    }

    @Test
    fun fit_exportThenImport_preservesPoints() {
        for (type in listOf(ActivityType.INDOOR_RUN, ActivityType.RIDE, ActivityType.HIKE)) {
            val (format, again) = parseTrackFile(fit(type))
            assertEquals(TrackFormat.FIT, format)
            assertEquals(type, again.type)
            assertNull(again.name)
            assertEquals(fixture.size, again.points.size)
            fixture.zip(again.points).forEach { (a, b) ->
                assertEquals(a.lat, b.lat, 1e-6)
                assertEquals(a.lon, b.lon, 1e-6)
                assertEquals(Math.floorDiv(a.time, 1000L) * 1000, b.time)
                assertEquals(a.alt!!, b.alt!!, 0.2)
                assertEquals(a.speed!!, b.speed!!, 0.001f)
                assertEquals(a.segment, b.segment)
            }
        }
    }

    @Test
    fun fit_rejectsDamagedFiles() {
        val bytes = fit()
        val flipped = bytes.copyOf().also { it[100] = (it[100].toInt() xor 0x01).toByte() }
        assertThrows(TrackFileException::class.java) { parseFit(flipped) }
        assertThrows(TrackFileException::class.java) { parseFit(bytes.copyOf(bytes.size - 10)) }
        assertThrows(TrackFileException::class.java) { parseFit(bytes.copyOf(13)) }
    }

    @Test
    fun fit_truncatedRecordsWithValidCrc_rejected() {
        // Declare a data size that ends mid-message and re-sign the file, so only the bounds checks catch it.
        val bytes = fit()
        val dataSize = 50
        val cut = bytes.copyOf(14 + dataSize + 2)
        for (i in 0 until 4) cut[4 + i] = (dataSize shr (8 * i)).toByte()
        val headerCrc = fitCrc(cut, 0, 12)
        cut[12] = headerCrc.toByte()
        cut[13] = (headerCrc shr 8).toByte()
        val crc = fitCrc(cut, 0, 14 + dataSize)
        cut[14 + dataSize] = crc.toByte()
        cut[15 + dataSize] = (crc shr 8).toByte()
        assertThrows(TrackFileException::class.java) { parseFit(cut) }
    }

    @Test
    fun fitCrc_matchesCrc16Arc() {
        assertEquals(0xBB3D, fitCrc("123456789".toByteArray(), 0, 9))
        val bytes = fit()
        assertEquals(0, fitCrc(bytes, 0, bytes.size)) // a valid file's CRC over everything is 0
    }

    @Test
    fun fit_compressedTimestampHeaders_addOffsetWithRollover() {
        val data = ByteArrayOutputStream()
        fun u32(v: Long) = repeat(4) { data.write((v shr (8 * it)).toInt()) }
        val base = 1_000_000_010L // FIT seconds; low 5 bits = 10
        // Local 0: record with timestamp(253); local 1: record without it, for compressed-timestamp headers.
        data.write(byteArrayOf(0x40, 0, 0, 20, 0, 3, 253.toByte(), 4, 0x86.toByte(), 0, 4, 0x85.toByte(), 1, 4, 0x85.toByte()))
        data.write(0x00); u32(base); u32(600_000_000); u32(100_000_000)
        data.write(byteArrayOf(0x41, 0, 0, 20, 0, 2, 0, 4, 0x85.toByte(), 1, 4, 0x85.toByte()))
        data.write(0x80 or (1 shl 5) or 15); u32(600_000_100); u32(100_000_000) // 15 >= 10: same 32 s window
        data.write(0x80 or (1 shl 5) or 3); u32(600_000_200); u32(100_000_000) // 3 < 15: rolls over, +32 s
        val body = data.toByteArray()
        val file = ByteArrayOutputStream().apply {
            write(byteArrayOf(12, 0x20, 0x54, 0x08))
            repeat(4) { write(body.size shr (8 * it)) }
            write(".FIT".toByteArray())
            write(body)
        }.toByteArray()
        val crc = fitCrc(file, 0, file.size)

        val track = parseFit(file + byteArrayOf(crc.toByte(), (crc shr 8).toByte()))

        val expected = listOf(base, 1_000_000_015L, 1_000_000_035L).map { (it + 631_065_600L) * 1000 }
        assertEquals(expected, track.points.map { it.time })
    }

    @Test
    fun detectsFormatByContent() {
        val gpx = "\uFEFF<?xml version=\"1.0\"?>\n<!-- exported -->\n<gpx version=\"1.1\"><trk/></gpx>"
        val tcx = """<?xml version="1.0"?><tcx:TrainingCenterDatabase xmlns:tcx="x"/>"""
        assertEquals(TrackFormat.GPX, detectFormat(gpx.toByteArray()))
        assertEquals(TrackFormat.TCX, detectFormat(tcx.toByteArray()))
        assertEquals(TrackFormat.TCX, detectFormat(tcxSample.toByteArray()))
        assertEquals(TrackFormat.FIT, detectFormat(fit()))
        for (other in listOf("<kml/>", "hello", "", "<!-- unterminated", "<gpxx/>")) {
            assertNull(other, detectFormat(other.toByteArray()))
        }
        assertNull(detectFormat(ByteArray(64) { 14 }))
    }

    @Test
    fun parseTrackFile_dispatchesAndRejectsUnknown() {
        assertEquals(TrackFormat.TCX, parseTrackFile(tcxSample.toByteArray()).first)
        val e = assertThrows(TrackFileException::class.java) { parseTrackFile("<kml/>".toByteArray()) }
        assertEquals("Unsupported file: expected GPX, TCX or FIT", e.message)
    }

    @Test
    fun writeTrackFile_textFormatsRoundTrip() {
        val points = fixture.map { it.copy(speed = null) }
        for (format in listOf(TrackFormat.GPX, TrackFormat.TCX)) {
            val bytes = ByteArrayOutputStream().also { writeTrackFile(format, it, "Ünïcode", ActivityType.RIDE, points) }.toByteArray()
            val (detected, track) = parseTrackFile(bytes)
            assertEquals(format, detected)
            assertEquals("Ünïcode", track.name)
            assertEquals(ActivityType.RIDE, track.type)
            assertArrayEquals(points.toTypedArray(), track.points.toTypedArray())
        }
    }
}
