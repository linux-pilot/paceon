package app.paceon.core.common.io

import app.paceon.core.model.ActivityType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class GpxTest {
    private fun fixture() = javaClass.getResourceAsStream("/reference_run.gpx")!!.use { parseGpx(it) }

    private fun parse(xml: String) = parseGpx(xml.byteInputStream())

    private fun gpx(trkpts: String) =
        """<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>$trkpts</trkseg></trk></gpx>"""

    @Test
    fun parsesFixture() {
        val track = fixture()
        assertEquals("Reference run", track.name)
        assertEquals(ActivityType.RUN, activityTypeFromGpx(track.type))
        assertEquals(194, track.points.size)
        assertEquals(listOf(0, 1), track.points.map { it.segment }.distinct())
        assertEquals(1_777_615_200_000, track.points.first().time) // 2026-05-01T06:00:00Z
    }

    @Test
    fun exportThenImport_preservesPoints() {
        val track = fixture()
        val out = StringWriter()
        writeGpx(out, "Run <with> \"chars\" & \u0001", ActivityType.INDOOR_RUN.name.lowercase(), track.points)

        val again = parse(out.toString())

        assertEquals(track.points, again.points)
        assertEquals("Run <with> \"chars\" &", again.name) // control char dropped, whitespace trimmed
        assertEquals(ActivityType.INDOOR_RUN, activityTypeFromGpx(again.type))
    }

    @Test
    fun acceptsGpx10WithoutNamespaceAndTimesWithoutOffset() {
        val track = parse(
            """<gpx version="1.0"><trk><trkseg>
                <trkpt lat="1.5" lon="-2"><time>2026-01-01T10:00:00.500</time></trkpt>
            </trkseg></trk></gpx>""",
        )
        assertEquals(1_767_261_600_500, track.points.single().time)
    }

    @Test
    fun rejectsInvalidFiles() {
        val ok = """<trkpt lat="1" lon="2"><time>2026-01-01T00:00:00Z</time></trkpt>"""
        val cases = mapOf(
            "not gpx" to """<kml><trk/></kml>""",
            "malformed" to """<gpx><trk><trkseg>""",
            "no points" to """<gpx><wpt lat="1" lon="2"/></gpx>""",
            "missing time" to gpx("""<trkpt lat="1" lon="2"/>"""),
            "latitude range" to gpx("""<trkpt lat="91" lon="2"><time>2026-01-01T00:00:00Z</time></trkpt>"""),
            "longitude missing" to gpx("""<trkpt lat="1"><time>2026-01-01T00:00:00Z</time></trkpt>"""),
            "bad time" to gpx("""<trkpt lat="1" lon="2"><time>yesterday</time></trkpt>"""),
            "future" to gpx("""<trkpt lat="1" lon="2"><time>2999-01-01T00:00:00Z</time></trkpt>"""),
            "backwards" to gpx(ok + """<trkpt lat="1" lon="2"><time>2025-12-31T23:59:59Z</time></trkpt>"""),
            "entity expansion" to """<?xml version="1.0"?>
                <!DOCTYPE gpx [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">]>
                ${gpx(ok).replace("<trk>", "<trk><name>&b;</name>")}""",
            "external entity" to """<?xml version="1.0"?>
                <!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                ${gpx(ok).replace("<trk>", "<trk><name>&x;</name>")}""",
        )
        for ((label, xml) in cases) {
            val e = assertThrows(label, GpxException::class.java) { parse(xml) }
            assertTrue(label, !e.message.isNullOrBlank())
        }
    }

    @Test
    fun activityTypeGuess() {
        assertEquals(ActivityType.RIDE, activityTypeFromGpx("cycling"))
        assertEquals(ActivityType.RIDE, activityTypeFromGpx("Mountain Biking"))
        assertEquals(ActivityType.HIKE, activityTypeFromGpx("hiking"))
        assertEquals(ActivityType.CUSTOM, activityTypeFromGpx("9"))
        assertEquals(ActivityType.CUSTOM, activityTypeFromGpx(null))
    }
}
