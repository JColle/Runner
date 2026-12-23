package com.jcolle.runner.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TrackFileParserTest {
    @Test fun `reads gpx with segments and heart rate`() {
        val points = TrackFileParser.parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1" xmlns:g="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
              <trk><trkseg>
                <trkpt lat="51.5" lon="-0.1"><ele>12.5</ele><time>2026-05-01T07:00:00Z</time>
                  <extensions><g:TrackPointExtension><g:hr>140</g:hr></g:TrackPointExtension></extensions></trkpt>
                <trkpt lat="51.501" lon="-0.1"><time>2026-05-01T08:00:30.500+01:00</time></trkpt>
              </trkseg><trkseg>
                <trkpt lat="51.502" lon="-0.1"><time>2026-05-01T07:05:00</time></trkpt>
              </trkseg></trk></gpx>""",
        )
        assertEquals(listOf(0, 0, 1), points.map { it.segment })
        assertEquals(140, points[0].heartRate)
        assertEquals(12.5, points[0].ele)
        assertEquals(30_500, points[1].timeMs - points[0].timeMs)
        assertEquals(300_000, points[2].timeMs - points[0].timeMs)
    }

    @Test fun `reads tcx and skips points without a position`() {
        val points = TrackFileParser.parse(
            """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities>
            <Activity Sport="Running"><Lap StartTime="2026-05-01T07:00:00Z"><Track>
              <Trackpoint><Time>2026-05-01T07:00:00Z</Time><HeartRateBpm><Value>120</Value></HeartRateBpm></Trackpoint>
              <Trackpoint><Time>2026-05-01T07:00:05Z</Time><Position><LatitudeDegrees>51.5</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position>
                <AltitudeMeters>10</AltitudeMeters><HeartRateBpm><Value>125</Value></HeartRateBpm></Trackpoint>
              <Trackpoint><Time>2026-05-01T07:00:10Z</Time><Position><LatitudeDegrees>51.5002</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position></Trackpoint>
            </Track></Lap></Activity></Activities></TrainingCenterDatabase>""",
        )
        assertEquals(2, points.size)
        assertEquals(125, points[0].heartRate)
    }

    @Test fun `explains files it cannot use`() {
        assertFailsWith<TrackFileException> { TrackFileParser.parse("not xml") }
        assertFailsWith<TrackFileException> { TrackFileParser.parse("<kml/>") }
        assertFailsWith<TrackFileException> { TrackFileParser.parse("<gpx><trk><trkseg/></trk></gpx>") }
        assertFailsWith<TrackFileException> {
            TrackFileParser.parse("""<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx>&x;</gpx>""")
        }
    }
}
